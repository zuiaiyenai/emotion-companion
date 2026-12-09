<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, ref } from 'vue'
import { api, ApiError, errorText, json, resetCsrf, signIn, sources, streamTurn } from './api'
import type { Conversation, Memory, Message, Profile } from './api'

const user = ref<Profile>()
const starting = ref(true)
const modelMode = ref('unknown')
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
const authBusy = ref(false)
const error = ref('')
const panel = ref<'chat' | 'memories' | 'privacy'>('chat')
const conversations = ref<Conversation[]>([])
const active = ref<string>()
const messages = ref<Message[]>([])
const memories = ref<Memory[]>([])
const input = ref('')
const sending = ref(false)
const coolingDown = ref(false)
let retryTimer: ReturnType<typeof setTimeout> | undefined
let retryDraft: { conversation: string; text: string; clientId: string } | undefined
const pendingUser = ref('')
const partial = ref('')
const memoryDraft = ref('')
const memorySource = ref<string>()
const hasOlder = ref(false)
const loadingOlder = ref(false)
const thread = ref<HTMLElement>()
const running = computed(() => messages.value.at(-1)?.status === 'generating')
const title = computed(() => conversations.value.find(item => item.id === active.value)?.title ?? '新对话')
let streamController: AbortController | undefined
let interval: ReturnType<typeof setInterval> | undefined
let requestNumber = 0

async function loadConversations() {
  const owner = user.value
  const rows = await api<Conversation[]>('/api/conversations')
  if (owner && owner === user.value) conversations.value = rows
}

async function refreshMessages(id: string) {
  const number = ++requestNumber
  const result = await api<Message[]>('/api/conversations/' + id + '/messages?limit=40')
  if (active.value === id && number === requestNumber) {
    hasOlder.value = result.length === 40
    messages.value = result
    await scrollToEnd()
  }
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
  if (!owner || !text || sending.value || coolingDown.value || running.value) return
  error.value = ''
  sending.value = true
  pendingUser.value = text
  partial.value = ''
  input.value = ''
  streamController = new AbortController()
  let id = active.value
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
    await streamTurn(id, text, clientId, part => {
      if (owner !== user.value) return
      partial.value += part
      void scrollToEnd()
    }, streamController.signal)
  } catch (cause) {
    if (owner !== user.value) return
    error.value = errorText(cause)
    if (id && cause instanceof ApiError && cause.status === 503 && cause.code === 'agent_busy' && !cause.turnId) {
      const seconds = cause.retryAfter || 2
      retryDraft = { conversation: id, text, clientId }
      input.value = text
      coolingDown.value = true
      error.value = `服务繁忙，本条消息尚未受理。请等待 ${seconds} 秒后点击发送重试。`
      retryTimer = setTimeout(() => { coolingDown.value = false }, seconds * 1000)
    } else if (!id || (cause instanceof ApiError && [400, 401, 403, 429].includes(cause.status))) {
      input.value = text
    }
  } finally {
    if (id && owner === user.value) {
      try {
        await Promise.all([refreshMessages(id), loadConversations()])
      } catch (cause) {
        error.value ||= errorText(cause)
      }
    }
    if (owner === user.value) {
      pendingUser.value = ''
      partial.value = ''
      sending.value = false
    }
  }
}

function onComposerKey(event: KeyboardEvent) {
  if (event.key === 'Enter' && !event.shiftKey && !event.isComposing) {
    event.preventDefault()
    void send()
  }
}

async function authenticate() {
  error.value = ''
  authBusy.value = true
  try {
    user.value = await signIn(username.value.trim(), password.value, signingUp.value)
    password.value = ''
    void refreshMode()
    await loadConversations()
    if (conversations.value[0]) await pick(conversations.value[0].id)
  } catch (cause) {
    error.value = errorText(cause)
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

async function openMemories(message?: Message) {
  error.value = ''
  panel.value = 'memories'
  memoryDraft.value = message ? [...message.text].slice(0, 300).join('') : ''
  memorySource.value = message?.id
  try {
    const owner = user.value
    const rows = await api<Memory[]>('/api/memories')
    if (owner && owner === user.value) memories.value = rows
  } catch (cause) {
    error.value = errorText(cause)
  }
}

async function saveMemory() {
  const owner = user.value
  if (!owner || !memoryDraft.value.trim()) return
  error.value = ''
  try {
    const item = await api<Memory>('/api/memories', json('POST', {
      text: memoryDraft.value.trim(), sourceMessageId: memorySource.value,
    }))
    if (owner !== user.value) return
    memories.value.unshift(item)
    memoryDraft.value = ''
    memorySource.value = undefined
  } catch (cause) {
    error.value = errorText(cause)
  }
}

async function updateMemory(item: Memory, enabled = item.enabled) {
  error.value = ''
  try {
    const result = await api<Memory>('/api/memories/' + item.id, json('PUT', { text: item.text, enabled }))
    Object.assign(item, result)
  } catch (cause) {
    error.value = errorText(cause)
  }
}

async function removeMemory(item: Memory) {
  if (!window.confirm('删除这条记忆？')) return
  error.value = ''
  try {
    await api('/api/memories/' + item.id, { method: 'DELETE' })
    memories.value = memories.value.filter(memory => memory.id !== item.id)
  } catch (cause) {
    error.value = errorText(cause)
  }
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
  memories.value = []
  memoryDraft.value = ''
  memorySource.value = undefined
  newConversation()
}

onMounted(async () => {
  window.addEventListener('companion:expired', expired)
  try {
    user.value = await api<Profile>('/api/auth/me')
    void refreshMode()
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
      <label>用户名<input v-model="username" autocomplete="username" required pattern="[A-Za-z0-9_\-]{3,40}" placeholder="3–40 位字母、数字、下划线或短横线" /></label>
      <label>密码<input v-model="password" :autocomplete="signingUp ? 'new-password' : 'current-password'" type="password" required :minlength="signingUp ? 8 : undefined" maxlength="72" placeholder="8–72 位英文字符" /></label>
      <p v-if="error" role="alert" class="notice">{{ error }}</p>
      <button class="primary" :disabled="authBusy">{{ signingUp ? '注册并登录' : '登录' }}</button>
      <button type="button" class="plain" :disabled="authBusy" @click="signingUp = !signingUp; error = ''">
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
        <button :class="{ selected: panel === 'memories' }" :disabled="sending" @click="openMemories()">我的记忆</button>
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
          <article v-for="message in messages" :key="message.id" class="message" :class="message.role">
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
          <button class="primary" :disabled="sending || coolingDown || running || !input.trim()">发送</button>
        </form>
        <small>{{ modelMode === 'mock' ? '模拟模型（Mock）' : modelMode === 'qwen' ? '百炼真实模型 · 对话上下文会发送给模型服务' : '模型模式待确认' }} · AI 文字陪伴，不提供诊断或治疗。</small>
      </div>
    </section>

    <section v-else-if="panel === 'privacy'" class="content">
      <header class="topbar"><h1>隐私说明</h1><button class="plain" @click="panel = 'chat'">返回聊天</button></header>
      <div class="memory-page">
        <p>文字消息保存在本项目的数据库。只有你确认保存并启用的偏好才进入跨会话记忆。</p>
        <p>启用百炼后，当前消息、近期对话、已启用的记忆和采用的公共资料可能发送给模型服务。模拟模式在本机生成回复。</p>
        <p>删除对话会一并删除从中保存的记忆。停用或删除记忆从下一轮生效；历史回复和已发送给模型服务的数据有各自的保留周期。</p>
        <p>伴语提供日常文字支持。遇到紧迫危险，请联系当地紧急帮助或身边可信任的人。</p>
      </div>
    </section>
    <section v-else class="content">
      <header class="topbar"><h1>我的记忆</h1><button class="plain" @click="panel = 'chat'; error = ''">返回聊天</button></header>
      <div class="memory-page">
        <p>你确认保存并启用的内容，可以在新对话中被使用。</p>
        <p v-if="error" role="alert" class="notice">{{ error }}</p>
        <form class="memory-card" @submit.prevent="saveMemory">
          <label>{{ memorySource ? '确认要从这条消息记住什么' : '添加一条记忆' }}
            <textarea v-model="memoryDraft" required maxlength="300" rows="3" placeholder="比如：我希望你先听我说完。" />
          </label>
          <button class="primary" :disabled="!memoryDraft.trim()">保存记忆</button>
        </form>
        <div v-for="item in memories" :key="item.id" class="memory-card">
          <textarea v-model="item.text" aria-label="编辑记忆" maxlength="300" rows="2" />
          <div class="memory-actions">
            <small>{{ item.enabled ? '已启用' : '已停用' }}</small>
            <button class="plain" :disabled="!item.text.trim()" @click="updateMemory(item)">保存修改</button>
            <button class="plain" :disabled="!item.text.trim()" @click="updateMemory(item, !item.enabled)">{{ item.enabled ? '停用' : '启用' }}</button>
            <button class="plain danger" @click="removeMemory(item)">删除</button>
          </div>
        </div>
      </div>
    </section>
  </main>
</template>
