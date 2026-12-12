export interface Profile { id: string; username: string }
export interface Conversation { id: string; title: string; updatedAt: string }
export interface Source { ref: string; title: string; url: string }
export interface Message {
  id: string
  turnId: string
  role: 'user' | 'assistant'
  text: string
  sourcesJson: string
  status: 'generating' | 'completed' | 'failed'
  createdAt: string
}

interface Csrf { headerName: string; token: string }
let csrf: Csrf | undefined

export class ApiError extends Error {
  constructor(readonly status: number, readonly code: string, readonly retryAfter = 0, readonly turnId?: string) {
    super(code)
  }
}

export function resetCsrf() {
  csrf = undefined
}

async function fetchRequest(path: string, options: RequestInit = {}) {
  const method = options.method ?? 'GET'
  const headers = new Headers(options.headers)
  if (method !== 'GET' && method !== 'HEAD') {
    csrf ??= await api<Csrf>('/api/auth/csrf')
    headers.set(csrf.headerName, csrf.token)
  }
  const response = await fetch(path, { ...options, headers, credentials: 'same-origin' })
  if (!response.ok) {
    const body: { code?: string; turnId?: string } = await response.json().catch(() => ({}))
    if (response.status === 401 || response.status === 403) resetCsrf()
    if (response.status === 401 && body.code === 'unauthorized') window.dispatchEvent(new Event('companion:expired'))
    const retry = response.headers.get('Retry-After')
    const seconds = retry && /^\d+$/.test(retry) ? Number(retry)
      : Math.ceil((Date.parse(retry ?? '') - Date.now()) / 1000)
    const delay = Number.isFinite(seconds) && seconds > 0 ? Math.min(seconds, 2147483) : 0
    throw new ApiError(response.status, body.code ?? 'request_failed', delay, body.turnId)
  }
  return response
}

export async function api<T>(path: string, options?: RequestInit): Promise<T> {
  const response = await fetchRequest(path, options)
  if (response.status === 204) return undefined as T
  return response.json()
}

export function json(method: string, data: object): RequestInit {
  return { method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) }
}

export async function signIn(username: string, password: string, registration?: { confirmPassword: string; captchaAnswer: string }) {
  if (registration) await api('/api/auth/register', json('POST', { username, password, ...registration }))
  await api('/api/auth/login', { method: 'POST', body: new URLSearchParams({ username, password }) })
  resetCsrf()
  return api<Profile>('/api/auth/me')
}

export async function streamTurn(
  conversationId: string,
  text: string,
  clientMessageId: string,
  onDelta: (part: string) => void,
  signal: AbortSignal,
) {
  const response = await fetchRequest('/api/conversations/' + conversationId + '/turns', {
    ...json('POST', { text, clientMessageId }),
    headers: { 'Content-Type': 'application/json', Accept: 'text/event-stream, application/json' },
    signal,
  })
  if (!response.body) throw new ApiError(502, 'stream_failed')

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  let turnId: string | undefined
  let receivedText = false
  try {
    while (true) {
      const chunk = await reader.read()
      if (chunk.done) break
      buffer += decoder.decode(chunk.value, { stream: true })
      let boundary: RegExpMatchArray | null
      while ((boundary = buffer.match(/\r?\n\r?\n/)) !== null) {
        const offset = boundary.index ?? 0
        const payload = buffer.slice(0, offset)
        buffer = buffer.slice(offset + boundary[0].length)
        const lines = payload.split(/\r?\n/)
        const event = lines.find(line => line.startsWith('event:'))?.slice(6).trim()
        const data = lines.filter(line => line.startsWith('data:')).map(line => line.slice(5).trimStart()).join('\n')
        if (!data) continue
        const value: { turnId?: string; text?: string; code?: string } | null = JSON.parse(data)
        if (!value) throw new ApiError(502, 'stream_failed')
        if (event === 'accepted') {
          if (turnId || typeof value.turnId !== 'string' || !value.turnId) throw new ApiError(502, 'stream_failed')
          turnId = value.turnId
        } else if (event === 'delta') {
          if (!turnId || typeof value.text !== 'string') throw new ApiError(502, 'stream_failed')
          receivedText ||= value.text.length > 0
          onDelta(value.text)
        } else if (event === 'error') {
          throw new ApiError(502, value.code ?? 'stream_failed')
        } else if (event === 'done') {
          if (!receivedText || value.turnId !== turnId) throw new ApiError(502, 'stream_failed')
          return turnId
        }
      }
    }
    throw new ApiError(502, 'agent_disconnected')
  } catch (cause) {
    if (cause instanceof DOMException && cause.name === 'AbortError') throw cause
    if (cause instanceof ApiError) throw new ApiError(cause.status, cause.code, cause.retryAfter, turnId)
    throw new ApiError(502, cause instanceof SyntaxError ? 'stream_failed' : 'agent_disconnected', 0, turnId)
  } finally {
    await reader.cancel().catch(() => {})
    reader.releaseLock()
  }
}

export function sources(message: Message): Source[] {
  try {
    const items: Source[] = JSON.parse(message.sourcesJson)
    return items.filter(item => item.url.startsWith('https://'))
  } catch {
    return []
  }
}

const descriptions: Record<string, string> = {
  captcha_invalid: '验证码不正确或已过期，请回答新题。',
  password_mismatch: '两次输入的密码不一致。',
  account_password_incorrect: '当前密码不正确。',
  account_confirmation_required: '请输入「注销账号」确认操作。',
  bad_credentials: '用户名或密码不正确。',
  username_taken: '这个用户名已被使用。',
  unauthorized: '请重新登录。',
  invalid_request: '请检查输入格式和长度。',
  forbidden: '会话验证已失效，请重试。',
  not_found: '这项内容已删除或无法访问。',
  message_id_conflict: '此消息编号已用于另一条内容，请重新提交。',
  memory_limit: '已保存 100 条记忆，请先整理后再添加。',
  style_consent_required: '请确认素材使用权，并复核脱敏内容后授权分析。',
  style_confirmation_required: '请先确认这张风格卡。',
  style_import_missing: '导入材料已删除、用过或过期，请重新提供。',
  style_import_too_long: '脱敏后的片段过长，请缩短后重试。',
  style_limit: '已保存 30 张风格卡，请先整理。',
  memory_confirmation_required: '请先确认保存这条记忆。',
  memory_disabled: '长期记忆已关闭，可在「我的记忆」重新开启。',
  followup_disabled: '主动回访已关闭，请先在我们的约定里启用。',
  followup_zone_changed: '回访时区已变更，请重新读取约定卡片。',
  followup_confirmation_required: '请先勾选允许这次主动回访。',
  agreement_proposal_expired: '约定卡片已过期，请重新读取后确认。',
  future_followup_time_required: '请选择未来的回访时间。',
  ambiguous_followup_time: '该当地时刻受夏令时切换影响，请选择其他时刻。',
  invalid_followup_zone: '请输入有效的 IANA 时区，例如 Asia/Shanghai。',
  invalid_quiet_hours: '免打扰需要填写两个不同的时刻。',
  agreement_limit: '已有 200 条约定，请先整理后再添加。',
  agreement_state_conflict: '这条约定的状态已变化，请重新查看。',
  duplicate_turn: '这条消息已提交，已刷新会话记录。',
  generation_in_progress: '上一条消息仍在生成。',
  rate_limited: '发送过于频繁，请稍后重试。',
  agent_busy: '陪伴服务正忙，请稍后重试。',
  agent_failed: '模型服务调用失败，请检查服务端密钥、额度或稍后重试。',
  agent_timeout: '陪伴服务响应超时，请稍后重试。',
  turn_expired: '这次生成已超时，请稍后重试。',
  agent_unavailable: '暂时无法连接陪伴服务。',
  agent_disconnected: '回复连接已中断。',
  rate_limit_unavailable: '会话服务暂时不可用。',
  session_service_unavailable: '会话服务暂时不可用，请稍后重试。',
}

export function errorText(error: unknown) {
  if (error instanceof DOMException && error.name === 'AbortError') return '已停止接收，稍后可从历史记录查看本轮状态。'
  return error instanceof ApiError
    ? descriptions[error.code] ?? '这次请求没有完成，请稍后重试。'
    : '连接遇到问题，请稍后重试。'
}
