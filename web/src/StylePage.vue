
<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { api, errorText, json } from './api'
import { expressions, sources, traits, variantNames } from './styles'
import type { Comparison, Features, ImportPreview, Selection, StyleCard, StyleLibrary, StyleSource } from './styles'

import PartnerFeedback from './PartnerFeedback.vue'
const cards = ref<StyleCard[]>([])
const selection = ref<Selection>({ styleId: null, paused: false })
const selected = computed(() => cards.value.find(card => card.id === selection.value.styleId))
const busy = ref(false)
const loaded = ref(false)
const error = ref('')
const status = ref('')
const open = ref(false)
const importing = ref(false)
const editId = ref<string>()
const name = ref('')
const description = ref('')
const origin = ref<StyleSource>('description')
const features = ref<Features>()
const saveConfirmed = ref(false)
const raw = ref('')
const fileInput = ref<HTMLInputElement>()
const upload = ref<ImportPreview>()
const permission = ref<'own' | 'authorized' | ''>('')
const analysisConfirmed = ref(false)
const previewFeatures = ref<Features>()
const sample = ref('')
const previewConfirmed = ref(false)
const result = ref<Comparison>()
let mounted = true

async function work(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  status.value = ''
  try { await action() }
  catch (cause) { error.value = errorText(cause) }
  finally { busy.value = false }
}

function clearRaw() {
  raw.value = ''
  if (fileInput.value) fileInput.value.value = ''
}

async function discard() {
  clearRaw()
  const draft = upload.value
  if (draft) await api('/api/styles/imports/' + draft.id, { method: 'DELETE' })
  upload.value = undefined
  permission.value = ''
  analysisConfirmed.value = false
}

function edit(card?: StyleCard, reanalyze = false) {
  return work(async () => {
    await discard()
    open.value = true
    importing.value = !card || reanalyze
    editId.value = card?.id
    name.value = card?.name ?? ''
    description.value = card?.description ?? ''
    origin.value = card?.source ?? 'description'
    features.value = card ? { ...card.features, expressions: [...card.features.expressions] } : undefined
    saveConfirmed.value = false
    previewFeatures.value = undefined
    result.value = undefined
  })
}

function readFile(event: Event) {
  const file = (event.target as HTMLInputElement).files?.[0]
  if (!file) return
  return work(async () => {
    raw.value = ''
    if (!file.name.toLowerCase().endsWith('.txt') || file.size > 48_000) {
      clearRaw()
      error.value = '请选择不超过 48 KB 的 TXT 文件。'
      return
    }
    try {
      const content = new TextDecoder('utf-8', { fatal: true }).decode(await file.arrayBuffer())
      if (content.length > 12_000) {
        clearRaw()
        error.value = '请截取不超过 12000 字符的片段。'
        return
      }
      raw.value = content
    } catch {
      clearRaw()
      error.value = '请选择以 UTF-8 保存的 TXT 文件。'
    }
  })
}

function prepare() {
  return work(async () => {
    const draft = await api<ImportPreview>('/api/styles/imports', json('POST', { source: origin.value, text: raw.value }))
    if (!mounted) {
      await api('/api/styles/imports/' + draft.id, { method: 'DELETE' })
      return
    }
    upload.value = draft
    clearRaw()
  })
}

function analyze() {
  const draft = upload.value
  if (!draft || !permission.value || !analysisConfirmed.value) return
  return work(async () => {
    try {
      features.value = await api<Features>('/api/styles/imports/' + draft.id + '/analysis',
        json('POST', { permission: permission.value, confirmed: true }))
      origin.value = draft.source
      importing.value = false
      status.value = '已生成风格草稿。'
    } catch (cause) {
      error.value = errorText(cause) + '请重新提供素材并复核后再试。'
    } finally {
      upload.value = undefined
      permission.value = ''
      analysisConfirmed.value = false
    }
  })
}

function save() {
  if (!features.value || !saveConfirmed.value) return
  return work(async () => {
    const path = '/api/styles' + (editId.value ? '/' + editId.value : '')
    const card = await api<StyleCard>(path, json(editId.value ? 'PUT' : 'POST', {
      name: name.value.trim(), description: description.value.trim(), features: features.value,
      source: origin.value, confirmed: true,
    }))
    cards.value = [card, ...cards.value.filter(item => item.id !== card.id)]
    open.value = false
    status.value = '已保存交流风格。'
  })
}

function choose(styleId: string | null, paused = false) {
  return work(async () => {
    selection.value = await api<Selection>('/api/styles/selection', json('PUT', { styleId, paused }))
    status.value = styleId === null ? '已恢复默认风格。' : paused ? '已暂停该风格。' : '已应用到当前伙伴。'
  })
}

function remove(card: StyleCard) {
  if (!window.confirm('删除这张风格卡？')) return
  return work(async () => {
    await api('/api/styles/' + card.id, { method: 'DELETE' })
    cards.value = cards.value.filter(item => item.id !== card.id)
    if (selection.value.styleId === card.id) selection.value = { styleId: null, paused: false }
    if (editId.value === card.id) open.value = false
    status.value = '已删除风格卡。'
  })
}

function showPreview(value: Features) {
  previewFeatures.value = { ...value, expressions: [...value.expressions] }
  sample.value = ''
  previewConfirmed.value = false
  result.value = undefined
}

function compare() {
  const value = previewFeatures.value
  if (!value || !sample.value.trim() || !previewConfirmed.value) return
  return work(async () => {
    result.value = undefined
    result.value = await api<Comparison>('/api/styles/preview', json('POST', { text: sample.value, features: value, confirmed: true }))
  })
}

function load() {
  return work(async () => {
    const library = await api<StyleLibrary>('/api/styles')
    cards.value = library.cards
    selection.value = library.selection
    loaded.value = true
  })
}
onMounted(load)

onUnmounted(() => {
  mounted = false
  clearRaw()
  if (upload.value) void api('/api/styles/imports/' + upload.value.id, { method: 'DELETE' }).catch(() => {})
})
</script>

<template>
  <PartnerFeedback :loading="busy && !loaded" :error="error" :retry="!loaded" @retry="load" />
  <template v-if="loaded">
    <div class="style-current memory-card">
      <div>
        <h2>{{ selected?.name || '默认伙伴风格' }}</h2>
        <p>{{ selected ? (selection.paused ? '此风格已暂停' : '当前使用的风格') : '使用伙伴原有的语气和陪伴方式' }}</p>
      </div>
      <button v-if="selected" class="plain" :disabled="busy" @click="choose(null)">恢复默认风格</button>
    </div>

    <button class="primary create-style" :disabled="busy" @click="edit()">创建风格卡</button>
    <p v-if="status" role="status">{{ status }}</p>

    <section v-if="open && importing" class="memory-card" aria-label="导入交流风格">
      <h2>{{ editId ? '重新分析风格' : '提供风格素材' }}</h2>
      <template v-if="!upload">
        <label>素材来源<select v-model="origin" :disabled="busy" @change="clearRaw">
          <option v-for="(label, key) in sources" :key="key" :value="key">{{ label }}</option>
        </select></label>
        <label v-if="origin === 'txt'">选择 TXT<input ref="fileInput" type="file" accept=".txt,text/plain" :disabled="busy" @change="readFile" /></label>
        <label>{{ origin === 'txt' ? '文件原文预览' : '风格素材' }}
          <textarea v-model="raw" rows="5" maxlength="12000" :disabled="busy"
            placeholder="例如，平时轻松些，难过时安静听我说，少问问题。" />
        </label>
        <div class="memory-actions">
          <button class="plain" :disabled="busy || !raw" @click="clearRaw">清除原始导入</button>
          <button class="primary" :disabled="busy || !raw.trim()" @click="prepare">生成脱敏预览</button>
        </div>
      </template>
      <template v-else>
        <label>脱敏文本预览<textarea :value="upload.text" rows="5" readonly /></label>
        <p>原始导入已从页面清除。请核对这份脱敏文本，发现遗漏可删除后重新提供。</p>
        <label>素材使用权<select v-model="permission" :disabled="busy">
          <option value="">请选择</option>
          <option value="own">本人创作或本人偏好描述</option>
          <option value="authorized">已取得第三方内容的明确使用授权</option>
        </select></label>
        <label class="check"><input v-model="analysisConfirmed" type="checkbox" :disabled="busy" />我已复核脱敏文本，同意发送给 DeepSeek 分析</label>
        <div class="memory-actions">
          <button class="plain" :disabled="busy" @click="work(discard)">删除待分析文本</button>
          <button class="primary" :disabled="busy || !permission || !analysisConfirmed" @click="analyze">确认并分析</button>
        </div>
      </template>
      <button class="plain" :disabled="busy" @click="work(async () => { await discard(); open = false })">取消</button>
    </section>

    <form v-if="open && !importing && features" class="memory-card" aria-label="编辑风格卡" @submit.prevent="save">
      <h2>确认你的风格卡</h2>
      <label>风格名称<input v-model="name" required maxlength="32" :disabled="busy" /></label>
      <label>风格说明<textarea v-model="description" maxlength="240" rows="2" :disabled="busy" /></label>
      <p v-if="features.averageSentenceChars !== null">片段平均每句 {{ features.averageSentenceChars }} 字</p>
      <div class="traits">
        <label v-for="trait in traits" :key="trait.key">{{ trait.label }}
          <select v-model="features[trait.key]" :disabled="busy">
            <option v-for="[value, label] in trait.choices" :key="value" :value="value">{{ label }}</option>
          </select>
        </label>
      </div>
      <fieldset class="expressions">
        <legend>常用表达特征</legend>
        <label v-for="(label, key) in expressions" :key="key" class="check">
          <input v-model="features.expressions" type="checkbox" :value="key" :disabled="busy" />{{ label }}
        </label>
      </fieldset>
      <label class="check"><input v-model="saveConfirmed" type="checkbox" :disabled="busy" required />我确认保存这些交流特征</label>
      <div class="memory-actions">
        <button type="button" class="plain" :disabled="busy" @click="showPreview(features)">预览草稿</button>
        <button type="button" class="plain" :disabled="busy" @click="open = false">取消</button>
        <button class="primary" :disabled="busy || !saveConfirmed || !name.trim()">保存风格卡</button>
      </div>
    </form>

    <form v-if="previewFeatures" class="memory-card" aria-label="真实风格预览" @submit.prevent="compare">
      <h2>用同一条消息试试</h2>
      <label>测试消息<textarea v-model="sample" required maxlength="1000" rows="2" :disabled="busy" @input="previewConfirmed = false" /></label>
      <label class="check"><input v-model="previewConfirmed" type="checkbox" required :disabled="busy" />同意将脱敏后的测试消息发送给 DeepSeek</label>
      <div class="memory-actions">
        <button type="button" class="plain" :disabled="busy" @click="previewFeatures = undefined">关闭预览</button>
        <button class="primary" :disabled="busy || !sample.trim() || !previewConfirmed">生成五种预览</button>
      </div>
      <div v-if="result" class="variants">
        <article v-for="variant in result.variants" :key="variant.variant">
          <h3>{{ variantNames[variant.variant] }}</h3>
          <p>{{ variant.reply.text }}</p>
        </article>
      </div>
    </form>

    <PartnerFeedback v-if="!cards.length && !open" empty="你还没有保存风格卡。" />
    <article v-for="card in cards" :key="card.id" class="memory-card">
      <h2>{{ card.name }}</h2>
      <small>{{ sources[card.source] }}{{ selection.styleId === card.id ? (selection.paused ? ' · 已暂停' : ' · 使用中') : '' }}</small>
      <p v-if="card.description">{{ card.description }}</p>
      <div class="memory-actions">
        <button class="plain" :disabled="busy" @click="showPreview(card.features)">预览</button>
        <button class="plain" :disabled="busy" @click="edit(card)">修改</button>
        <button class="plain" :disabled="busy" @click="edit(card, true)">重新分析</button>
        <button v-if="selection.styleId !== card.id" class="plain" :disabled="busy" @click="choose(card.id)">应用到伙伴</button>
        <button v-else class="plain" :disabled="busy" @click="choose(card.id, !selection.paused)">{{ selection.paused ? '继续使用' : '暂停使用' }}</button>
        <button class="plain danger" :disabled="busy" @click="remove(card)">删除</button>
      </div>
    </article>
  </template>
</template>

<style scoped>
h2 { font-size: 1.1rem; }
h3 { margin: 0 0 .45rem; font-size: .95rem; }
.style-current { grid-template-columns: 1fr auto; align-items: center; border-color: #adc9b6; }
.style-current p { color: var(--muted); margin-top: .25rem; }
.create-style { justify-self: start; }
.traits { display: grid; grid-template-columns: repeat(auto-fit,minmax(8rem,1fr)); gap: .65rem; }
.check { display: flex; align-items: center; gap: .45rem; }
.check input { width: auto; }
.expressions { display: flex; gap: .65rem; flex-wrap: wrap; padding: .5rem; border: 1px solid var(--line); border-radius: .5rem; }
select { font: inherit; padding: .45rem; border: 1px solid var(--line); border-radius: .45rem; background: var(--paper); min-width: 0; }
.variants { display: grid; gap: .55rem; }
.variants article { border-radius: .6rem; padding: .65rem; background: #edf4ee; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
