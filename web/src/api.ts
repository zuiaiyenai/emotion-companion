export interface Profile { id: string; username: string }
export interface Conversation { id: string; title: string; updatedAt: string }
export interface Memory { id: string; text: string; enabled: boolean; sourceMessageId: string | null }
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

export async function signIn(username: string, password: string, register: boolean) {
  if (register) await api('/api/auth/register', json('POST', { username, password }))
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
          return
        }
      }
    }
    throw new ApiError(502, 'agent_disconnected')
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
  bad_credentials: '用户名或密码不正确。',
  username_taken: '这个用户名已被使用。',
  unauthorized: '请重新登录。',
  invalid_request: '请检查输入格式和长度。',
  forbidden: '会话验证已失效，请重试。',
  not_found: '这项内容已删除或无法访问。',
  message_id_conflict: '此消息编号已用于另一条内容，请重新提交。',
  memory_limit: '已保存 100 条记忆，请先整理后再添加。',
  duplicate_turn: '这条消息已提交，已刷新会话记录。',
  generation_in_progress: '上一条消息仍在生成。',
  rate_limited: '发送过于频繁，请稍后重试。',
  agent_busy: '陪伴服务正忙，请稍后重试。',
  agent_timeout: '陪伴服务响应超时，请稍后重试。',
  turn_expired: '这次生成已超时，请稍后重试。',
  agent_unavailable: '暂时无法连接陪伴服务。',
  agent_disconnected: '回复连接已中断。',
  rate_limit_unavailable: '会话服务暂时不可用。',
}

export function errorText(error: unknown) {
  if (error instanceof DOMException && error.name === 'AbortError') return '已停止接收，稍后可从历史记录查看本轮状态。'
  return error instanceof ApiError
    ? descriptions[error.code] ?? '这次请求没有完成，请稍后重试。'
    : '连接遇到问题，请稍后重试。'
}
