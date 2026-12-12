<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { api, ApiError, errorText, json, resetCsrf, signIn, sources, streamTurn } from './api'
import PartnerHome from './PartnerHome.vue'
import AccountDeletion from './AccountDeletion.vue'
import AgreementCard from './AgreementCard.vue'
import MemorySuggestionCard from './MemorySuggestionCard.vue'
import type { MemorySuggestion } from './memory'
import type { FollowupNotice, Proposal } from './followup'
import type { Conversation, Message, Profile } from './api'

const user = ref<Profile>()
const starting = ref(true)
const modelMode = ref('unknown')
const needsDeepSeekKey = computed(() => modelMode.value === 'deepseek_unconfigured')
const modeLabels: Record<string, string> = {
  mock: '模拟模型（Mock）',
  qwen: '百炼真实模型 · 对话上下文会发送给模型服务',
  deepseek: 'DeepSeek API · 对话上下文会发送给 DeepSeek',
  deepseek_unconfigured: 'DeepSeek API · 请先在服务端配置密钥并重启 Agent',
}
async function refreshMode() {
  try {
    modelMode.value = (await api<{mode: string}>('/api/agent/mode')).mode
  } catch {
    modelMode.value = 'unknown'
  }
}
const username = ref('')
const password = ref('')
const signingUp = ref(false)
const confirmPassword = ref('')
const captchaQuestion = ref('')
const captchaAnswer = ref('')
const captchaLoading = ref(false)
const authBusy = ref(false)
const error = ref('')
type PartnerSection = 'companion' | 'agreements' | 'memories' | 'styles' | 'followup'
const panel = ref<'chat' | 'privacy' | PartnerSection>('chat')
const partnerSection = computed(() => panel.value === 'chat' || panel.value === 'privacy' ? undefined : panel.value)
const proposal = ref<{ conversation: string; value: Proposal }>()
const agreementNotice = ref('')
const unread = ref<FollowupNotice[]>([])
const showingFollowups = ref(false)
const openingFollowup = ref(false)
let pollingFollowups: ReturnType<typeof setInterval> | undefined
let loadingNotices = false
const conversations = ref<Conversation[]>([])
const active = ref<string>()
const messages = ref<Message[]>([])
const memorySource = ref<Message>()
const memorySuggestion = ref<{ conversation: string; source: Message; value: MemorySuggestion }>()
const memoryNotice = ref('')
const input = ref('')
const sending = ref(false)
const coolingDown = ref(false)
let retryTimer: ReturnType<typeof setTimeout> | undefined
let retryDraft: { conversation: string; text: string; clientId: string } | undefined
const pendingUser = ref('')
const partial = ref('')
const hasOlder = ref(false)
const loadingOlder = ref(false)
const thread = ref<HTMLElement>()
const running = computed(() => messages.value.at(-1)?.status === 'generating')
const title = computed(() => conversations.value.find(item => item.id === active.value)?.title ?? '新对话')
let streamController: AbortController | undefined
let interval: ReturnType<typeof setInterval> | undefined
let requestNumber = 0

async function loadConversations(signal?: AbortSignal) {
  const owner = user.value
  const rows = await api<Conversation[]>('/api/conversations', { signal })
  if (owner && owner === user.value) conversations.value = rows
}

async function refreshMessages(id: string, replacePending = false, signal?: AbortSignal) {
  const number = ++requestNumber
  const result = await api<Message[]>('/api/conversations/' + id + '/messages?limit=40', { signal })
  if (active.value === id && number === requestNumber) {
    if (replacePending) {
      pendingUser.value = ''
      partial.value = ''
    }
    hasOlder.value = result.length === 40
    messages.value = result
    await scrollToEnd()
  }
}

async function lookForProposal(conversation: string, messageId: string) {
  const owner = user.value
  if (!owner) return
  const value = await api<Proposal | undefined>('/api/conversations/' + conversation + '/agreement-proposal',
    json('POST', { sourceMessageId: messageId }))
  if (owner !== user.value || !value) return
  proposal.value = { conversation, value }
  agreementNotice.value = ''
  if (active.value === conversation && panel.value === 'chat') await scrollToEnd()
}

async function lookForMemory(conversation: string, source: Message) {
  const owner = user.value
  if (!owner) return
  const value = await api<MemorySuggestion | undefined>('/api/conversations/' + conversation + '/memory-suggestion',
    json('POST', { sourceMessageId: source.id }))
  if (owner === user.value && value) memorySuggestion.value = { conversation, source, value }
}

function refreshProposal() {
  if (!proposal.value) return
  void lookForProposal(proposal.value.conversation, proposal.value.value.sourceMessageId)
    .catch(cause => { error.value = errorText(cause) })
}

async function loadFollowups() {
  const owner = user.value
  if (!owner || loadingNotices || document.hidden) return
  loadingNotices = true
  try {
    const rows = await api<FollowupNotice[]>('/api/followup/notifications')
    if (owner === user.value) unread.value = rows
  } catch {
    // Keep the last successful notification view. The next poll can recover independently of chat.
  } finally { loadingNotices = false }
}

async function openFollowup(item: FollowupNotice) {
  const owner = user.value
  if (!owner || sending.value || openingFollowup.value) return
  openingFollowup.value = true
  try {
    if (!(await jumpToMessage(item.conversationId, item.messageId))) return
    await api('/api/followup/notifications/' + item.id + '/read', { method: 'POST' })
    if (owner !== user.value) return
    unread.value = unread.value.filter(notice => notice.id !== item.id)
    showingFollowups.value = false
  } catch (cause) {
    if (owner === user.value) error.value = errorText(cause)
  } finally { openingFollowup.value = false }
}

async function jumpToMessage(conversation: string, messageId: string) {
  const owner = user.value
  await loadConversations()
  if (!owner || owner !== user.value) return false
  await pick(conversation)
  while (owner === user.value && active.value === conversation && hasOlder.value
         && !messages.value.some(message => message.id === messageId)) {
    const count = messages.value.length
    await olderMessages()
    if (messages.value.length === count) break
  }
  if (owner !== user.value || active.value !== conversation) return false
  const target = document.getElementById('message-' + messageId)
  if (!target) return false
  target.scrollIntoView({ block: 'center' })
  target.focus({ preventScroll: true })
  return true
}

function openMemorySource(conversation: string, messageId: string) {
  void jumpToMessage(conversation, messageId).catch(cause => { error.value = errorText(cause) })
}

async function olderMessages() {
  const id = active.value
  if (!id || loadingOlder.value) return
  loadingOlder.value = true
  try {
    const rows = await api<Message[]>('/api/conversations/' + id + '/messages?limit=40&offset=' + messages.value.length)
    if (active.value !== id) return
    const seen = new Set(messages.value.map(row => row.id))
    messages.value.unshift(...rows.filter(row => !seen.has(row.id)))
    hasOlder.value = rows.length === 40
  } catch (cause) { error.value = errorText(cause) }
  finally { loadingOlder.value = false }
}

async function renameConversation() {
  const id = active.value
  if (!id) return
  const name = window.prompt('新的会话名称', title.value)?.trim()
  if (!name) return
  try {
    await api('/api/conversations/' + id, json('PUT', { title: name }))
    await loadConversations()
  } catch (cause) { error.value = errorText(cause) }
}

async function pick(id: string) {
  agreementNotice.value = ''
  memoryNotice.value = ''
  error.value = ''
  panel.value = 'chat'
  active.value = id
  hasOlder.value = false
  messages.value = []
  try {
    await refreshMessages(id)
  } catch (cause) {
    if (active.value === id) error.value = errorText(cause)
  }
}

function newConversation() {
  agreementNotice.value = ''
  memoryNotice.value = ''
  memorySuggestion.value = undefined
  panel.value = 'chat'
  active.value = undefined
  hasOlder.value = false
  messages.value = []
  input.value = ''
  error.value = ''
}

async function scrollToEnd() {
  await nextTick()
  if (thread.value) thread.value.scrollTop = thread.value.scrollHeight
}

async function send() {
  const owner = user.value
  const text = input.value.trim()
  if (needsDeepSeekKey.value || !owner || !text || sending.value || coolingDown.value || running.value) return
  error.value = ''
  sending.value = true
  memorySuggestion.value = undefined
  memoryNotice.value = ''
  pendingUser.value = text
  partial.value = ''
  input.value = ''
  streamController = new AbortController()
  let id = active.value
  let completedTurn: string | undefined
  let rejectedBeforePersist = false
  const clientId = retryDraft && retryDraft.conversation === id && retryDraft.text === text
    ? retryDraft.clientId : crypto.randomUUID()
  retryDraft = undefined
  try {
    if (!id) {
      const conversation = await api<Conversation>('/api/conversations', json('POST', {
        title: [...text].slice(0, 22).join(''),
      }))
      if (owner !== user.value) return
      id = conversation.id
      active.value = id
      conversations.value.unshift(conversation)
    }
    completedTurn = await streamTurn(id, text, clientId, part => {
      if (owner !== user.value) return
      partial.value += part
      void scrollToEnd()
    }, streamController.signal)
  } catch (cause) {
    if (owner !== user.value) return
    error.value = errorText(cause)
    if (id && cause instanceof ApiError && cause.status === 503 && cause.code === 'agent_busy' && !cause.turnId) {
      rejectedBeforePersist = true
      const seconds = cause.retryAfter || 2
      retryDraft = { conversation: id, text, clientId }
      input.value = text
      coolingDown.value = true
      error.value = `服务繁忙，本条消息尚未受理。请等待 ${seconds} 秒后点击发送重试。`
      retryTimer = setTimeout(() => { coolingDown.value = false }, seconds * 1000)
    } else if (id && (cause instanceof TypeError || (cause instanceof ApiError && !cause.turnId
      && ['agent_disconnected', 'stream_failed'].includes(cause.code)))) {
      retryDraft = { conversation: id, text, clientId }
      input.value = text
      error.value = '暂未收到发送确认。草稿已恢复，重试会沿用本条消息编号。'
    } else if (!id || (cause instanceof ApiError && [400, 401, 403, 429].includes(cause.status))) {
      input.value = text
    }
  } finally {
    if (id && owner === user.value && !rejectedBeforePersist) {
      try {
        // A disconnected stream can leave the history request pending. Keep the draft retryable.
        const syncSignal = AbortSignal.timeout(5000)
        await Promise.all([refreshMessages(id, true, syncSignal), loadConversations(syncSignal)])
        const source = messages.value.find(message => message.role === 'user' && message.turnId === completedTurn)
        if (source && active.value === id) await Promise.all([lookForProposal(id, source.id), lookForMemory(id, source)])
      } catch (cause) {
        error.value ||= errorText(cause)
      }
    }
    if (owner === user.value) {
      pendingUser.value = ''
      partial.value = ''
      sending.value = false
      if (active.value === id) void scrollToEnd()
    }
  }
}

function onComposerKey(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

async function refreshCaptcha() {
  captchaLoading.value = true
  captchaQuestion.value = ''
  captchaAnswer.value = ''
  try {
    const challenge = await api<{question: string}>('/api/auth/captcha', { method: 'POST' })
    captchaQuestion.value = challenge.question
  } catch (cause) {
    error.value = errorText(cause)
  } finally {
    captchaLoading.value = false
  }
}

function toggleRegistration() {
  signingUp.value = !signingUp.value
  password.value = ''
  confirmPassword.value = ''
  captchaAnswer.value = ''
  error.value = ''
  if (signingUp.value) void refreshCaptcha()
}

async function authenticate() {
  error.value = ''
  if (signingUp.value && password.value !== confirmPassword.value) {
    error.value = '两次输入的密码不一致。'
    return
  }
  authBusy.value = true
  try {
    const registration = signingUp.value
      ? { confirmPassword: confirmPassword.value, captchaAnswer: captchaAnswer.value } : undefined
    user.value = await signIn(username.value.trim(), password.value, registration)
    confirmPassword.value = ''
    captchaAnswer.value = ''
    password.value = ''
    void refreshMode()
    void loadFollowups()
    await loadConversations()
    if (conversations.value[0]) await pick(conversations.value[0].id)
  } catch (cause) {
    error.value = errorText(cause)
    if (signingUp.value) await refreshCaptcha()
  } finally {
    authBusy.value = false
  }
}

async function signOut() {
  error.value = ''
  try {
    await api('/api/auth/logout', { method: 'POST' })
    resetCsrf()
    expired()
  } catch (cause) {
    error.value = errorText(cause)
  }
}

async function removeConversation() {
  const id = active.value
  if (!id || !window.confirm('删除本次对话和从中保存的记忆？')) return
  error.value = ''
  try {
    await api('/api/conversations/' + id, { method: 'DELETE' })
    newConversation()
    await loadConversations()
  } catch (cause) {
    error.value = errorText(cause)
  }
}

function openMemories(message?: Message) {
  error.value = ''
  memorySource.value = message
  panel.value = 'memories'
}

function expired() {
  clearTimeout(retryTimer)
  coolingDown.value = false
  retryDraft = undefined
  signingUp.value = false
  streamController?.abort()
  sending.value = false
  pendingUser.value = ''
  partial.value = ''
  password.value = ''
  user.value = undefined
  conversations.value = []
  memorySuggestion.value = undefined
  unread.value = []
  showingFollowups.value = false
  proposal.value = undefined
  agreementNotice.value = ''
  memorySource.value = undefined
  newConversation()
}

onMounted(async () => {
  window.addEventListener('companion:expired', expired)
  document.addEventListener('visibilitychange', loadFollowups)
  pollingFollowups = setInterval(() => void loadFollowups(), 4000)
  try {
    user.value = await api<Profile>('/api/auth/me')
    void refreshMode()
    void loadFollowups()
    await loadConversations()
    if (conversations.value[0]) await pick(conversations.value[0].id)
  } catch (cause) {
    if (!(cause instanceof ApiError && cause.status === 401)) error.value = errorText(cause)
  } finally {
    starting.value = false
  }
  interval = setInterval(() => {
    if (active.value && running.value && !sending.value && panel.value === 'chat') {
      void refreshMessages(active.value).catch(cause => { error.value = errorText(cause) })
    }
  }, 2000)
})

onUnmounted(() => {
  clearTimeout(retryTimer)
  window.removeEventListener('companion:expired', expired)
  document.removeEventListener('visibilitychange', loadFollowups)
  clearInterval(pollingFollowups)
  clearInterval(interval)
  streamController?.abort()
})
</script>

<template>
  <div v-if="starting" class="centered">正在连接伴语…</div>
  <main v-else-if="!user" class="login">
    <form class="login-card" @submit.prevent="authenticate">
      <span class="brand"><span class="brand-symbol">伴</span>伴语</span>
      <h1>{{ signingUp ? '创建账号' : '登录' }}</h1>
      <label>用户名<input v-model="username" autocomplete="username" required pattern="[\p{Script=Han}A-Za-z0-9_\-]{3,40}" placeholder="3–40 位汉字、字母、数字、下划线或短横线" /></label>
      <label>密码<input v-model="password" :autocomplete="signingUp ? 'new-password' : 'current-password'" type="password" required
        :pattern="signingUp ? '(?=.*[A-Za-z])(?=.*[0-9])[A-Za-z0-9]{7,72}' : undefined"
        :title="signingUp ? '7–72 位，须同时含英文字母和数字' : undefined" :placeholder="signingUp ? '7–72 位英文字母和数字，两者均需包含' : '请输入密码'" /></label>
      <template v-if="signingUp">
        <label>确认密码<input v-model="confirmPassword" type="password" required autocomplete="new-password" placeholder="请再输入一次密码" /></label>
        <label>验证码<input v-model.trim="captchaAnswer" required inputmode="numeric" pattern="[0-9]{1,2}" autocomplete="off" aria-describedby="captcha-question" placeholder="请输入计算结果" /></label>
        <div class="captcha-row">
          <span id="captcha-question" aria-live="polite">{{ captchaQuestion ? captchaQuestion + ' = ?' : (captchaLoading ? '正在获取题目…' : '请重新获取题目') }}</span>
          <button type="button" class="plain" :disabled="authBusy || captchaLoading" @click="refreshCaptcha">换一题</button>
        </div>
      </template>
      <p v-if="error" role="alert" class="notice">{{ error }}</p>
      <button class="primary" :disabled="authBusy || (signingUp && !captchaQuestion)">{{ signingUp ? '注册并登录' : '登录' }}</button>
      <button type="button" class="plain" :disabled="authBusy || captchaLoading" @click="toggleRegistration">
        {{ signingUp ? '已有账号，返回登录' : '没有账号，注册' }}
      </button>
    </form>
  </main>

  <main v-else class="layout">
    <aside class="sidebar" aria-label="会话导航">
      <span class="brand"><span class="brand-symbol">伴</span>伴语</span>
      <button class="primary new" :disabled="sending" @click="newConversation">＋ 新对话</button>
      <nav class="recent" aria-label="历史对话">
        <button v-for="item in conversations" :key="item.id" :class="{ selected: panel === 'chat' && item.id === active }"
          :disabled="sending" :title="item.title" @click="pick(item.id)">{{ item.title }}</button>
      </nav>
      <div class="sidebar-bottom">
        <button v-if="unread.length" :aria-expanded="showingFollowups" :disabled="sending" @click="showingFollowups = !showingFollowups">
          伙伴回访 · {{ unread.length }}
        </button>
        <ul v-if="showingFollowups && unread.length" class="followup-notices" aria-label="待查看回访">
          <li v-for="item in unread" :key="item.id">
            <button :disabled="sending || openingFollowup" @click="openFollowup(item)">{{ item.text }}</button>
          </li>
        </ul>
        <button :class="{ selected: partnerSection }" :disabled="sending" @click="panel = 'companion'">我的伙伴</button>
        <button v-if="!partnerSection" :disabled="sending" @click="openMemories()">我的记忆</button>
        <button :disabled="sending" @click="panel = 'privacy'">隐私说明</button>
        <div class="account"><span>{{ user.username }}</span><button class="plain" :disabled="sending" @click="signOut">退出</button></div>
      </div>
    </aside>

    <section v-if="panel === 'chat'" class="content">
      <header class="topbar">
        <h1>{{ title }}</h1>
        <button v-if="active" class="plain" :disabled="sending" @click="renameConversation">重命名</button>
        <button v-if="active" class="plain danger" :disabled="sending" @click="removeConversation">删除对话</button>
      </header>
      <div ref="thread" class="thread" aria-label="聊天记录">
        <button v-if="hasOlder" class="plain" :disabled="loadingOlder || sending || running" @click="olderMessages">查看更早消息</button>
        <div v-if="!messages.length && !pendingUser" class="welcome">
          <span class="brand-symbol large">伴</span>
          <h2>今天想聊些什么？</h2>
          <button class="suggestion" @click="input = '明天有个答辩，我有点紧张。'">明天有个答辩，我有点紧张。</button>
        </div>
        <div v-else class="message-list">
          <article v-for="message in messages" :id="'message-' + message.id" :key="message.id"
            class="message" :class="message.role" tabindex="-1">
            <p>{{ message.text }}</p>
            <ul v-if="sources(message).length" class="sources" aria-label="参考资料">
              <li v-for="source in sources(message)" :key="source.ref">
                <a :href="source.url" target="_blank" rel="noopener noreferrer">[{{ source.ref }}] {{ source.title }}</a>
              </li>
            </ul>
            <div v-if="message.role === 'user'" class="message-actions">
              <small v-if="message.status === 'failed'">回复中断</small>
              <small v-if="message.status === 'generating'">等待回复</small>
              <button class="plain" :disabled="sending" @click="openMemories(message)">记住这条</button>
            </div>
          </article>
          <AgreementCard v-if="proposal && active && proposal.conversation === active && !sending"
            :key="proposal.value.proof" :proposal="proposal.value" :conversation="active" :messages="messages"
            @close="proposal = undefined" @saved="proposal = undefined; agreementNotice = '已和伙伴约好。'"
            @settings="panel = 'followup'" @refresh="refreshProposal" />
          <p v-if="agreementNotice && !sending" role="status" class="agreement-status">{{ agreementNotice }}</p>
          <MemorySuggestionCard v-if="memorySuggestion?.conversation === active && memorySuggestion && !sending"
            :key="memorySuggestion.source.id" :message-id="memorySuggestion.source.id"
            :source-text="memorySuggestion.source.text" :value="memorySuggestion.value"
            @close="memorySuggestion = undefined" @saved="memorySuggestion = undefined; memoryNotice = '已保存这条记忆。'" />
          <p v-if="memoryNotice && !sending" role="status">{{ memoryNotice }}</p>
          <article v-if="pendingUser" class="message user"><p>{{ pendingUser }}</p></article>
          <article v-if="pendingUser" class="message assistant" role="status"><p>{{ partial || '正在整理回复…' }}</p></article>
        </div>
      </div>
      <div class="composer">
        <p v-if="error" role="alert" class="notice">{{ error }}</p>
        <button v-if="sending" class="plain" @click="streamController?.abort()">停止接收回复</button>
        <form @submit.prevent="send">
          <textarea v-model="input" aria-label="输入消息" placeholder="说说此刻的感受…" rows="2" maxlength="2000"
            @keydown="onComposerKey" />
          <button class="primary" :disabled="needsDeepSeekKey || sending || coolingDown || running || !input.trim()">发送</button>
        </form>
        <small>{{ modeLabels[modelMode] ?? '模型模式待确认' }} · AI 文字陪伴，不提供诊断或治疗。</small>
      </div>
    </section>

    <PartnerHome v-else-if="partnerSection" :page="partnerSection" :memory-source="memorySource" :latest-delivery="unread[0]?.id"
      @navigate="page => page === 'memories' ? openMemories() : panel = page"
      @chat="panel = 'chat'" @source="openMemorySource" @settings-saved="refreshProposal" />
    <section v-else-if="panel === 'privacy'" class="content">
      <header class="topbar"><h1>隐私说明</h1><button class="plain" @click="panel = 'chat'">返回聊天</button></header>
      <div class="memory-page">
        <p>文字消息保存在本项目的数据库。只有你确认保存的内容才进入长期记忆。可在「我的记忆」管理总开关、类别、单条记忆和聊天来源。</p>
        <p>启用 DeepSeek 或百炼后，当前消息、近期对话、伙伴设置、至多一条与你当前消息相关的已授权记忆和采用的公共资料可能发送给模型服务。模拟模式在本机生成回复。</p>
        <p>删除对话会一并删除从中保存的记忆。停用或删除记忆从下一轮生效；历史回复和已发送给模型服务的数据有各自的保留周期。</p>
        <p>主动回访只使用你确认的约定、伙伴设置和你明确选择的一条聊天原话。你可以在「主动陪伴设置」里随时关闭回访。</p>
        <p>伴语提供日常文字支持。遇到紧迫危险，请联系当地紧急帮助或身边可信任的人。</p>
        <AccountDeletion :disabled="sending" @deleted="expired" />
      </div>
    </section>
  </main>
</template>

<style scoped>
.followup-notices { list-style: none; margin: 0; padding: 0; max-height: 17rem; overflow: auto; }
.followup-notices button { width: 100%; padding: .55rem; border: 1px solid var(--line); background: var(--paper); color: var(--ink); font-size: .86rem; white-space: normal; text-align: left; }
.followup-notices li + li { margin-top: .35rem; }
@media (max-width: 670px) {
  .sidebar-bottom { flex-wrap: wrap; }
  .followup-notices { flex: 1 0 100%; max-height: 9rem; }
}
.agreement-status { margin: 0; color: var(--ink); }
.captcha-row { display: flex; align-items: center; justify-content: space-between; gap: 1rem; }
</style>
