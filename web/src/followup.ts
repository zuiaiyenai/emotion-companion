export interface FollowupSettings {
  enabled: boolean
  zoneId: string
  quietStart: string | null
  quietEnd: string | null
  dailyLimit: number
}

export interface Proposal {
  sourceMessageId: string
  proof: string
  content: string
  date: string | null
  time: string | null
  zoneId: string
  companionName: string
  enabled: boolean
}

export interface Agreement {
  id: string
  conversationId: string
  content: string
  plannedAt: string
  zoneId: string
  status: 'pending' | 'paused' | 'completed' | 'canceled' | 'failed'
}

export interface FollowupNotice {
  id: string
  conversationId: string
  messageId: string
  text: string
  executedAt: string
}

export function localDateTime(instant: string, timeZone: string) {
  const parts = new Intl.DateTimeFormat('en-CA', {
    timeZone, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', hourCycle: 'h23',
  }).formatToParts(new Date(instant))
  const values = Object.fromEntries(parts.map(part => [part.type, part.value]))
  return `${values.year}-${values.month}-${values.day}T${values.hour}:${values.minute}`
}
