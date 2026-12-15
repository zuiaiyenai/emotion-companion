<script setup lang="ts">
import { ref } from 'vue'
import { api, errorText, json } from './api'
import { categories } from './memory'
import type { MemorySuggestion } from './memory'

const props = defineProps<{ value: MemorySuggestion; messageId: string; sourceText: string }>()
const emit = defineEmits<{ close: []; saved: [] }>()
const draft = ref({ ...props.value })
const busy = ref(false)
const error = ref('')

async function save() {
  if (busy.value || !draft.value.text.trim()) return
  busy.value = true
  error.value = ''
  try {
    await api('/api/memories', json('POST', {
      ...draft.value, sourceMessageId: props.messageId, confirmed: true,
    }))
    emit('saved')
  } catch (cause) { error.value = errorText(cause) }
  finally { busy.value = false }
}
</script>

<template>
  <form class="memory-card suggestion-card" aria-label="确认长期记忆" @submit.prevent="save">
    <h2>要把这条留在记忆里吗？</h2>
    <label>建议记住的内容<textarea v-model="draft.text" maxlength="300" rows="2" required :disabled="busy" /></label>
    <label>记忆类别<select v-model="draft.category" :disabled="busy">
      <option v-for="(label, category) in categories" :key="category" :value="category">{{ label }}</option>
    </select></label>
    <details><summary>查看这条建议的来源</summary><p>{{ sourceText }}</p></details>
    <p v-if="error" class="notice" role="alert">{{ error }}</p>
    <div class="memory-actions">
      <button class="plain" type="button" :disabled="busy" @click="emit('close')">先不记</button>
      <button class="primary" :disabled="busy || !draft.text.trim()">确认记住</button>
    </div>
  </form>
</template>

<style scoped>
.suggestion-card { width: min(100%, 32rem); border-color: var(--accent); }
h2 { font-size: 1.06rem; }
details { font-size: .9rem; color: var(--muted); overflow-wrap: anywhere; }
details p { margin-top: .45rem; white-space: pre-wrap; }
select { font: inherit; color: var(--ink); background: var(--paper); padding: .5rem; border: 1px solid var(--line); border-radius: .5rem; }
</style>
