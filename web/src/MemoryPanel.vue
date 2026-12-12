<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, errorText, json } from './api'
import PartnerFeedback from './PartnerFeedback.vue'
import type { Message } from './api'
import type { Agreement } from './followup'
import { categories, memoryStatus } from './memory'
import type { Memory, MemoryCategory, MemorySettings } from './memory'

const props = defineProps<{ source?: Message }>()
const emit = defineEmits<{ source: [conversation: string, message: string] }>()
const saved = ref<Memory[]>([])
const agreements = ref<Agreement[]>([])
const settings = ref<MemorySettings>()
const applied = ref<MemorySettings>()
const draft = ref(props.source?.text.slice(0, 300) ?? '')
const sourceId = ref(props.source?.id)
const category = ref<MemoryCategory>('other')
const agreementId = ref<string | null>(null)
const busy = ref(false)
const error = ref('')
const notice = ref('')

async function work(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try { await action() }
  catch (cause) { error.value = errorText(cause) }
  finally { busy.value = false }
}

function applySettings(value: MemorySettings) {
  applied.value = value
  settings.value = { ...value, pausedCategories: [...value.pausedCategories] }
}

function load() {
  return work(async () => {
    const [items, policy, links] = await Promise.all([
      api<Memory[]>('/api/memories'), api<MemorySettings>('/api/memory-settings'), api<Agreement[]>('/api/agreements'),
    ])
    saved.value = items
    agreements.value = links
    applySettings(policy)
  })
}

function saveSettings() {
  const value = settings.value
  if (!value) return
  return work(async () => {
    applySettings(await api<MemorySettings>('/api/memory-settings', json('PUT', value)))
    notice.value = '已保存记忆设置。'
  })
}

function create() {
  if (!draft.value.trim() || !applied.value?.enabled) return
  return work(async () => {
    const item = await api<Memory>('/api/memories', json('POST', {
      text: draft.value.trim(), category: category.value, sourceMessageId: sourceId.value,
      agreementId: agreementId.value, confirmed: true,
    }))
    saved.value.unshift(item)
    draft.value = ''
    sourceId.value = undefined
    category.value = 'other'
    agreementId.value = null
    notice.value = '已保存这条记忆。'
  })
}

function update(item: Memory, enabled = item.enabled) {
  if (!item.text.trim()) return
  return work(async () => {
    const result = await api<Memory>('/api/memories/' + item.id, json('PUT', {
      text: item.text, enabled, category: item.category, agreementId: item.agreementId,
    }))
    Object.assign(item, result)
  })
}

function remove(item: Memory) {
  if (!window.confirm('删除这条记忆？')) return
  return work(async () => {
    await api('/api/memories/' + item.id, { method: 'DELETE' })
    saved.value = saved.value.filter(value => value.id !== item.id)
    notice.value = '已删除这条记忆。'
  })
}

onMounted(load)
</script>

<template>
  <PartnerFeedback :loading="busy && !applied" :error="error" :retry="!applied" @retry="load" />
  <form v-if="settings" class="memory-card" aria-label="长期记忆设置" @submit.prevent="saveSettings">
    <h2>长期记忆设置</h2>
    <label class="check"><input v-model="settings.enabled" type="checkbox" :disabled="busy" />启用长期记忆</label>
    <fieldset :disabled="busy">
      <legend>暂停参与聊天的记忆类别</legend>
      <label v-for="(label, key) in categories" :key="key" class="check">
        <input v-model="settings.pausedCategories" type="checkbox" :value="key" />暂停{{ label }}
      </label>
    </fieldset>
    <button class="primary" :disabled="busy">保存记忆设置</button>
  </form>
  <p v-if="notice" role="status">{{ notice }}</p>
  <form v-if="applied?.enabled" class="memory-card" @submit.prevent="create">
    <label>{{ sourceId ? '确认要从这条消息记住什么' : '添加一条记忆' }}
      <textarea v-model="draft" required maxlength="300" rows="3" placeholder="比如：我希望你先听我说完。" :disabled="busy" />
    </label>
    <div class="choices">
      <label>记忆类别<select v-model="category" :disabled="busy">
        <option v-for="(label, key) in categories" :key="key" :value="key">{{ label }}</option>
      </select></label>
      <label>关联约定<select v-model="agreementId" :disabled="busy">
        <option :value="null">无关联</option>
        <option v-for="link in agreements" :key="link.id" :value="link.id">{{ link.content }}</option>
      </select></label>
    </div>
    <button class="primary" :disabled="busy || !draft.trim()">保存记忆</button>
  </form>
  <p v-else-if="applied">长期记忆已关闭。你仍可查看、修改或删除已有记录。</p>
  <PartnerFeedback v-if="applied && !saved.length" empty="这里还没有你确认过的长期记忆。" />
  <article v-for="item in saved" :key="item.id" class="memory-card">
    <textarea v-model="item.text" aria-label="编辑记忆" maxlength="300" rows="2" :disabled="busy" />
    <div class="choices">
      <label>记忆类别<select v-model="item.category" :disabled="busy">
        <option v-for="(label, key) in categories" :key="key" :value="key">{{ label }}</option>
      </select></label>
      <label>关联约定<select v-model="item.agreementId" :disabled="busy">
        <option :value="null">无关联</option>
        <option v-for="link in agreements" :key="link.id" :value="link.id">{{ link.content }}</option>
      </select></label>
    </div>
    <div class="memory-actions">
      <small>{{ memoryStatus(item, applied) }}</small>
      <button v-if="item.sourceConversationId && item.sourceMessageId" class="plain"
        @click="emit('source', item.sourceConversationId, item.sourceMessageId)">查看聊天来源</button>
      <small v-else class="manual">手动添加</small>
      <button class="plain" :disabled="busy || !item.text.trim()" @click="update(item)">保存修改</button>
      <button class="plain" :disabled="busy || !item.text.trim()" @click="update(item, !item.enabled)">{{ item.enabled ? '停用' : '启用' }}</button>
      <button class="plain danger" :disabled="busy" @click="remove(item)">删除</button>
    </div>
  </article>
</template>

<style scoped>
h2 { font-size: 1.08rem; }
fieldset { border: 0; margin: 0; min-width: 0; padding: 0; display: flex; gap: .7rem; flex-wrap: wrap; }
legend { padding: 0 0 .45rem; color: var(--muted); font-size: .92rem; }
.check { display: flex; gap: .35rem; align-items: center; }
.check input { width: auto; }
.choices { display: flex; gap: .65rem; flex-wrap: wrap; }
.choices label { min-width: 0; max-width: 19rem; }
select { width: 100%; font: inherit; color: var(--ink); background: var(--paper); padding: .45rem; border: 1px solid var(--line); border-radius: .5rem; }
.manual { margin-right: 0; }
</style>
