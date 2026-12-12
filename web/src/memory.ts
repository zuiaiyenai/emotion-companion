export const categories = {
  interest: '兴趣', preference: '陪伴偏好', goal: '个人目标', other: '其他',
}

export type MemoryCategory = keyof typeof categories
export interface MemorySettings { enabled: boolean; pausedCategories: MemoryCategory[] }
export interface MemorySuggestion { text: string; category: MemoryCategory }
export interface Memory extends MemorySuggestion {
  id: string
  enabled: boolean
  sourceMessageId: string | null
  sourceConversationId: string | null
  agreementId: string | null
  updatedAt: string
}

export function memoryStatus(item: Memory, settings: MemorySettings | undefined) {
  if (!item.enabled) return '已停用'
  if (settings && !settings.enabled) return '长期记忆已关闭'
  if (settings?.pausedCategories.includes(item.category)) return '此类记忆已暂停'
  return '已启用'
}
