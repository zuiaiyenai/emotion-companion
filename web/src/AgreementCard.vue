
<script setup lang="ts">
import { computed, ref } from 'vue'
import { api, errorText, json } from './api'
import type { Message } from './api'
import type { Agreement, Proposal } from './followup'

const props = defineProps<{ proposal: Proposal; conversation: string; messages: Message[] }>()
const emit = defineEmits<{ close: []; saved: []; settings: []; refresh: [] }>()
const content = ref(props.proposal.content)
const day = ref(props.proposal.date ?? '')
const time = ref(props.proposal.time?.slice(0, 5) ?? '')
const contextMessageId = ref('')
const allowFollowup = ref(false)
const busy = ref(false)
const error = ref('')
const history = computed(() => props.messages.filter(message => message.role === 'user').slice().reverse())
const original = computed(() => history.value.find(message => message.id === props.proposal.sourceMessageId))

async function confirm() {
  if (busy.value || !allowFollowup.value || !props.proposal.enabled || !day.value || !time.value) return
  busy.value = true
  error.value = ''
  try {
    await api<Agreement>('/api/conversations/' + props.conversation + '/agreements', json('POST', {
      sourceMessageId: props.proposal.sourceMessageId,
      proof: props.proposal.proof,
      content: content.value.trim(),
      localTime: day.value + 'T' + time.value,
      zoneId: props.proposal.zoneId,
      contextMessageId: contextMessageId.value || null,
      allowFollowup: allowFollowup.value,
    }))
    emit('saved')
  } catch (cause) {
    error.value = errorText(cause)
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <form class="agreement-card memory-card" aria-label="确认回访约定" @submit.prevent="confirm">
    <header>
      <h2>和{{ proposal.companionName }}的约定</h2>
      <button class="plain" type="button" :disabled="busy" @click="emit('close')">先不约</button>
    </header>
    <p v-if="!proposal.date && !proposal.time">你希望{{ proposal.companionName }}在哪一天、几点来问候你？</p>
    <p v-else-if="!proposal.date">你希望{{ proposal.companionName }}在哪一天来问候你？</p>
    <p v-else-if="!proposal.time">你希望{{ proposal.companionName }}那天几点来问候你？</p>
    <label>约定内容<textarea v-model="content" rows="2" maxlength="300" required :disabled="busy" /></label>
    <div class="timing">
      <label>回访日期<input v-model="day" type="date" required :disabled="busy" /></label>
      <label>回访时间<input v-model="time" type="time" required :disabled="busy" /></label>
    </div>
    <small>时区 {{ proposal.zoneId }}</small>
    <blockquote v-if="original">{{ original.text }}</blockquote>
    <label>允许回访时参考的聊天原话
      <select v-model="contextMessageId" :disabled="busy">
        <option value="">仅使用约定内容</option>
        <option v-for="message in history" :key="message.id" :value="message.id">{{ message.text.slice(0, 72) }}</option>
      </select>
    </label>
    <p v-if="contextMessageId" class="context-preview">{{ history.find(message => message.id === contextMessageId)?.text }}</p>
    <small>回访时会把约定、伙伴设定和你选中的聊天原话发送给当前模型服务。</small>
    <label class="allow"><input v-model="allowFollowup" type="checkbox" required :disabled="busy || !proposal.enabled" />
      允许{{ proposal.companionName }}为这条约定主动回访
    </label>
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
    <button v-if="error" class="plain" type="button" :disabled="busy" @click="emit('refresh')">重新读取约定卡片</button>
    <button v-if="!proposal.enabled" class="plain" type="button" @click="emit('settings')">打开主动回访设置</button>
    <button v-else class="primary" :disabled="busy || !allowFollowup || !day || !time || !content.trim()">确认约定</button>
  </form>
</template>

<style scoped>
.agreement-card { width: min(100%, 34rem); margin: .4rem 0 1rem; border-color: var(--accent); }
header, .timing { display: flex; align-items: center; justify-content: space-between; gap: .75rem; flex-wrap: wrap; }
h2, p { margin: 0; }
h2 { font-size: 1.05rem; }
.timing label { flex: 1; min-width: 8rem; }
blockquote, .context-preview { margin: 0; padding: .55rem .75rem; border-left: 2px solid var(--line); overflow-wrap: anywhere; }
select { font: inherit; max-width: 100%; min-width: 0; padding: .45rem; border: 1px solid var(--line); border-radius: .5rem; }
.allow { display: flex; align-items: center; gap: .5rem; }
.allow input { width: auto; }
</style>
