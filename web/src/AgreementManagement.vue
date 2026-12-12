
<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { api, errorText, json } from './api'
import PartnerFeedback from './PartnerFeedback.vue'
import { localDateTime } from './followup'
import type { Agreement, FollowupSettings } from './followup'

const props = defineProps<{ page: 'agreements' | 'followup'; latestDelivery?: string }>()
const emit = defineEmits<{ settingsSaved: [] }>()
const items = ref<Agreement[]>([])
const loaded = ref(false)
const settings = ref<FollowupSettings>()
const quiet = ref(false)
const filter = ref<'all' | 'pending' | 'completed'>('all')
const edit = ref<{ id: string; content: string; localTime: string }>()
const busy = ref(false)
const error = ref('')
const notice = ref('')
let queryNumber = 0
const labels: Record<Agreement['status'], string> = {
  pending: '待回访', paused: '已暂停', completed: '已回访', canceled: '已取消', failed: '回访未完成',
}

async function loadList() {
  const number = ++queryNumber
  const rows = await api<Agreement[]>('/api/agreements?filter=' + filter.value)
  if (number === queryNumber) {
    items.value = rows
    loaded.value = true
  }
}

function showSettings(current: FollowupSettings) {
  settings.value = {
    ...current, quietStart: current.quietStart?.slice(0, 5) ?? null, quietEnd: current.quietEnd?.slice(0, 5) ?? null,
  }
  quiet.value = current.quietStart !== null
}

async function work(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try { await action() }
  catch (cause) { error.value = errorText(cause) }
  finally { busy.value = false }
}

function load() {
  return work(async () => {
    if (props.page === 'agreements') await loadList()
    else {
      showSettings(await api<FollowupSettings>('/api/followup/settings'))
      loaded.value = true
    }
  })
}

function saveSettings() {
  if (!settings.value) return
  const current = settings.value
  return work(async () => {
    const saved = await api<FollowupSettings>('/api/followup/settings', json('PUT', {
      ...current, quietStart: quiet.value ? current.quietStart : null, quietEnd: quiet.value ? current.quietEnd : null,
    }))
    showSettings(saved)
    notice.value = '已保存主动回访设置。'
    emit('settingsSaved')
  })
}

function deviceZone() {
  if (settings.value) settings.value.zoneId = Intl.DateTimeFormat().resolvedOptions().timeZone
}

function editItem(item: Agreement) {
  edit.value = { id: item.id, content: item.content, localTime: localDateTime(item.plannedAt, item.zoneId) }
}

function saveEdit() {
  if (!edit.value) return
  const { id, content, localTime } = edit.value
  return work(async () => {
    await api('/api/agreements/' + id, json('PUT', { content, localTime }))
    edit.value = undefined
    await loadList()
    notice.value = '已更新约定。'
  })
}

function action(item: Agreement, command: 'pause' | 'resume' | 'cancel' | 'delete') {
  if (command === 'delete' && !window.confirm('删除这条约定？已经回访的消息会保留在聊天中。')) return
  return work(async () => {
    const path = '/api/agreements/' + item.id
    if (command === 'delete') await api(path, { method: 'DELETE' })
    else await api(path + '/actions', json('POST', { action: command }))
    edit.value = undefined
    await loadList()
  })
}

watch([filter, () => props.latestDelivery], ([selected], [previous]) => {
  if (props.page !== 'agreements') return
  if (selected !== previous) {
    edit.value = undefined
    loaded.value = false
    void load()
  } else if (loaded.value && !busy.value) {
    void loadList().catch(cause => { error.value = errorText(cause) })
  }
})
onMounted(load)
</script>

<template>
  <PartnerFeedback :loading="busy && !loaded" :error="error" :retry="!loaded" @retry="load" />
  <p v-if="notice" role="status">{{ notice }}</p>
  <template v-if="page === 'followup'">
    <form v-if="settings" class="memory-card" aria-label="主动回访设置" @submit.prevent="saveSettings">
      <label class="check"><input v-model="settings.enabled" type="checkbox" :disabled="busy" />允许伙伴主动回访</label>
      <div class="options">
        <label>回访时区<input v-model.trim="settings.zoneId" required maxlength="64" :disabled="busy" /></label>
        <button class="plain" type="button" :disabled="busy" @click="deviceZone">使用设备时区</button>
        <label>每日最多回访<select v-model.number="settings.dailyLimit" :disabled="busy">
          <option :value="1">1 条</option><option :value="2">2 条</option><option :value="3">3 条</option>
        </select></label>
      </div>
      <label class="check"><input v-model="quiet" type="checkbox" :disabled="busy" />启用免打扰时段</label>
      <div v-if="quiet" class="options">
        <label>免打扰开始<input v-model="settings.quietStart" type="time" required :disabled="busy" /></label>
        <label>免打扰结束<input v-model="settings.quietEnd" type="time" required :disabled="busy" /></label>
      </div>
      <small>设置时区用于新约定、免打扰和每日上限。当前约定保留确认时的时区。</small>
      <button class="primary" :disabled="busy">保存回访设置</button>
    </form>
  </template>
  <template v-else>
    <label class="filter">查看约定<select v-model="filter" :disabled="busy">
      <option value="all">全部约定</option><option value="pending">待回访</option><option value="completed">已完成</option>
    </select></label>
    <PartnerFeedback v-if="loaded && !items.length && !error" :empty="filter === 'all' ? '这里还没有约定。你可以在聊天里和伙伴约个时间。' : '这个分类里还没有约定。'" />
    <article v-for="item in loaded ? items : []" :key="item.id" class="memory-card">
      <form v-if="edit?.id === item.id" aria-label="编辑约定" @submit.prevent="saveEdit">
        <label>约定内容<textarea v-model="edit.content" rows="2" required maxlength="300" :disabled="busy" /></label>
        <label>回访日期和时间<input v-model="edit.localTime" type="datetime-local" required :disabled="busy" /></label>
        <small>{{ item.zoneId }}</small>
        <div class="memory-actions">
          <button class="primary" :disabled="busy">保存约定</button>
          <button class="plain" type="button" :disabled="busy" @click="edit = undefined">返回</button>
        </div>
      </form>
      <template v-else>
        <small>{{ labels[item.status] }} · {{ localDateTime(item.plannedAt, item.zoneId).replace('T', ' ') }} {{ item.zoneId }}</small>
        <p class="agreement-content">{{ item.content }}</p>
        <div class="memory-actions">
          <button v-if="['pending', 'paused', 'failed'].includes(item.status)" class="plain" :disabled="busy" @click="editItem(item)">修改</button>
          <button v-if="item.status === 'pending'" class="plain" :disabled="busy" @click="action(item, 'pause')">暂停</button>
          <button v-if="item.status === 'paused'" class="plain" :disabled="busy" @click="action(item, 'resume')">恢复</button>
          <button v-if="['pending', 'paused', 'failed'].includes(item.status)" class="plain" :disabled="busy" @click="action(item, 'cancel')">取消约定</button>
          <button class="plain danger" :disabled="busy" @click="action(item, 'delete')">删除</button>
        </div>
      </template>
    </article>
  </template>
</template>

<style scoped>
.agreement-content { white-space: pre-wrap; overflow-wrap: anywhere; }
.options { display: flex; gap: .75rem; align-items: end; flex-wrap: wrap; }
.check { display: flex; gap: .55rem; align-items: center; }
.check input { width: auto; }
select { font: inherit; padding: .45rem; border: 1px solid var(--line); border-radius: .5rem; }
.filter { width: fit-content; }
.memory-card form { display: grid; gap: .7rem; }
.memory-actions { flex-wrap: wrap; }
</style>
