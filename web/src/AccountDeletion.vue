<script setup lang="ts">
import { ref } from 'vue'
import { api, errorText, json, resetCsrf } from './api'

defineProps<{ disabled: boolean }>()
const emit = defineEmits<{ deleted: [] }>()
const phrase = '注销账号'
const confirming = ref(false)
const confirmation = ref('')
const password = ref('')
const busy = ref(false)
const error = ref('')

function close() {
  confirming.value = false
  confirmation.value = ''
  password.value = ''
  error.value = ''
}

async function submit() {
  if (busy.value || confirmation.value !== phrase || !password.value) return
  busy.value = true
  error.value = ''
  try {
    await api('/api/auth/delete-account', json('POST', { password: password.value, confirmation: confirmation.value }))
    resetCsrf()
    close()
    emit('deleted')
  } catch (cause) {
    error.value = errorText(cause)
    password.value = ''
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <section class="account-deletion" aria-labelledby="account-deletion-title">
    <h2 id="account-deletion-title">注销账号</h2>
    <p>注销会移除在线账号、登录会话、伙伴设置、聊天、约定、回访、记忆和风格卡。待发回访会取消。</p>
    <p>注销无法撤销。历史备份按备份周期处理，已发送给模型供应商的数据适用供应商的处理规则。</p>
    <button v-if="!confirming" type="button" class="plain danger" :disabled="disabled" @click="confirming = true">开始注销</button>
    <form v-else aria-label="确认注销账号" @submit.prevent="submit">
      <label>当前密码<input v-model="password" type="password" autocomplete="current-password" required maxlength="72" :disabled="busy" /></label>
      <label>输入「注销账号」确认<input v-model="confirmation" required maxlength="20" :disabled="busy" /></label>
      <p v-if="error" role="alert" class="notice">{{ error }}</p>
      <div>
        <button type="button" class="plain" :disabled="busy" @click="close">返回</button>
        <button class="plain danger" :disabled="disabled || busy || !password || confirmation !== phrase">
          {{ busy ? '正在注销…' : '确认注销账号' }}
        </button>
      </div>
    </form>
  </section>
</template>

<style scoped>
.account-deletion { margin-top: 1.5rem; border-top: 1px solid var(--line, #e5e7eb); padding-top: 1rem; }
form { display: grid; gap: 0.75rem; max-width: 24rem; }
label { display: grid; gap: 0.35rem; }
</style>
