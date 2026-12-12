<script setup lang="ts">
import { ref, watch } from 'vue'
import CompanionSettings from './CompanionSettings.vue'
import AgreementManagement from './AgreementManagement.vue'
import MemoryPanel from './MemoryPanel.vue'
import StylePage from './StylePage.vue'
import type { Message } from './api'

const sections = {
  companion: { label: '伙伴资料', title: '我的 AI 伙伴' },
  agreements: { label: '我们的约定', title: '我们的约定' },
  memories: { label: '我的记忆', title: '我的记忆' },
  styles: { label: '交流风格', title: '交流风格' },
  followup: { label: '主动陪伴设置', title: '主动陪伴设置' },
} as const

const props = defineProps<{
  page: keyof typeof sections
  memorySource?: Message
  latestDelivery?: string
}>()
const emit = defineEmits<{
  navigate: [page: keyof typeof sections]
  chat: []
  settingsSaved: []
  source: [conversation: string, message: string]
}>()
const scroll = ref<HTMLElement>()
watch(() => props.page, () => { if (scroll.value) scroll.value.scrollTop = 0 })
</script>

<template>
  <section class="content partner-home">
    <header class="topbar">
      <h1>{{ sections[page].title }}</h1>
      <button class="plain" @click="emit('chat')">返回聊天</button>
    </header>
    <nav class="partner-nav" aria-label="伙伴管理">
      <button v-for="(item, key) in sections" :key="key" type="button"
        :aria-current="page === key ? 'page' : undefined" @click="emit('navigate', key)">{{ item.label }}</button>
    </nav>
    <div ref="scroll" class="partner-scroll">
      <div class="memory-page partner-body">
        <CompanionSettings v-if="page === 'companion'" />
        <AgreementManagement v-else-if="page === 'agreements' || page === 'followup'" :key="page"
          :page="page" :latest-delivery="latestDelivery" @settings-saved="emit('settingsSaved')" />
        <MemoryPanel v-else-if="page === 'memories'" :source="memorySource"
          @source="(conversation, message) => emit('source', conversation, message)" />
        <StylePage v-else />
      </div>
    </div>
  </section>
</template>

<style scoped>
.partner-home { background: #f6f8f3; }
.partner-nav {
  display: flex; flex-wrap: wrap; gap: .35rem; align-items: center;
  padding: .6rem clamp(.9rem, 4vw, 2.3rem); background: var(--paper); border-bottom: 1px solid var(--line);
}
.partner-nav button {
  min-height: 2.5rem; padding: .4rem .72rem; border: 1px solid transparent;
  background: transparent; color: var(--muted);
}
.partner-nav button:hover { background: #edf4ee; }
.partner-nav [aria-current="page"] {
  background: #e4f0e8; border-color: #c3dbca; color: #24513f; font-weight: 700;
}
.partner-scroll { flex: 1; min-height: 0; overflow: auto; }
.partner-body { overflow: visible; align-content: start; width: min(100%, 780px); }
@media (max-width: 670px) {
  .partner-nav { gap: .25rem; padding: .45rem .6rem; }
  .partner-nav button { padding-inline: .45rem; font-size: .86rem; min-height: 2.75rem; }
}
</style>
