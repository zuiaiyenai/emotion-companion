<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { api, errorText, json } from './api'

import PartnerFeedback from './PartnerFeedback.vue'
interface Companion {
  name: string
  tone: 'gentle' | 'bright' | 'steady'
  support: 'listen' | 'untangle' | 'small_step'
}
const draft = ref<Companion>({ name: '伴语', tone: 'gentle', support: 'listen' })
const ready = ref(false)
const savedName = ref('')
const busy = ref(false)
const error = ref('')
const notice = ref('')

async function load() {
  error.value = ''
  busy.value = true
  try {
    const profile = await api<Companion | undefined>('/api/companion')
    if (profile) draft.value = profile
    savedName.value = draft.value.name
    ready.value = true
  } catch (cause) { error.value = errorText(cause) }
  finally { busy.value = false }
}
async function save() {
  if (!ready.value || busy.value) return
  busy.value = true
  error.value = ''
  notice.value = ''
  try {
    draft.value = await api<Companion>('/api/companion', json('PUT', draft.value))
    savedName.value = draft.value.name
    notice.value = '已保存，下次发消息时生效。'
  } catch (cause) { error.value = errorText(cause) }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <PartnerFeedback :loading="busy && !ready" :error="error" :retry="!ready" @retry="load" />
  <div v-if="ready" class="companion-intro">
    <span class="brand-symbol large" aria-hidden="true">{{ savedName.slice(0, 1) }}</span>
    <div>
  <h2>{{ savedName }}</h2>
  <p>设定伙伴的语气和陪伴方式。聊天时也可以直接告诉它你此刻需要什么。</p>
    </div>
  </div>
  <form v-if="ready" class="memory-card" @submit.prevent="save" @input="notice = ''">
    <fieldset :disabled="busy">
      <label>伙伴名字<input v-model.trim="draft.name" required pattern="[\p{Script=Han}A-Za-z0-9·]{1,16}" title="1–16 个汉字、英文字母、数字或间隔号" /></label>
      <label>说话语气<select v-model="draft.tone">
        <option value="gentle">温柔细腻</option><option value="bright">活泼开朗</option><option value="steady">沉静直接</option>
      </select></label>
      <label>平时怎么陪我<select v-model="draft.support">
        <option value="listen">让我慢慢说</option><option value="untangle">陪我理清事情</option><option value="small_step">我求助时，一起想个小步骤</option>
      </select></label>
    </fieldset>
    <button class="primary" :disabled="busy">保存伙伴设置</button>
  </form>
  <p v-if="notice" role="status">{{ notice }}</p>
</template>

<style scoped>
.companion-intro { display: flex; align-items: center; gap: .9rem; padding: 1rem; background: #e7f0e8; border: 1px solid #d0e1d3; border-radius: .85rem; }
.companion-intro > span { flex: 0 0 auto; }
.companion-intro h2 { font-size: 1.35rem; overflow-wrap: anywhere; }
.companion-intro p { color: var(--muted); margin-top: .25rem; }
fieldset { display: grid; gap: 1rem; border: 0; padding: 0; margin: 0; min-width: 0; }
select { font: inherit; padding: .55rem; border: 1px solid var(--line); border-radius: .5rem; background: var(--paper); color: var(--ink); }
</style>
