<script setup lang="ts">
defineProps<{ loading?: boolean; error?: string; retry?: boolean; empty?: string }>()
defineEmits<{ retry: [] }>()
</script>

<template>
  <p v-if="loading" class="panel-feedback" role="status">正在读取…</p>
  <div v-else-if="error" class="panel-feedback">
    <p class="notice" role="alert">{{ error }}</p>
    <button v-if="retry" class="plain" @click="$emit('retry')">重试</button>
  </div>
  <p v-else-if="empty" class="panel-feedback">{{ empty }}</p>
</template>

<style scoped>
.panel-feedback { color: var(--muted); }
</style>
