export const traits = [
  { key: 'length', label: '回复长短', choices: [['shortReply', '简短'], ['balanced', '适中'], ['detailed', '细致']] },
  { key: 'tone', label: '语气', choices: [['soft', '柔和'], ['lively', '轻快'], ['calm', '沉静']] },
  { key: 'humor', label: '幽默', choices: [['none', '不用玩笑'], ['light', '点到为止'], ['playful', '俏皮']] },
  { key: 'emotion', label: '情绪表达', choices: [['understated', '克制'], ['reflective', '回应感受'], ['expressive', '有感染力']] },
  { key: 'comfort', label: '安慰方式', choices: [['listen', '先听'], ['validate', '承认感受'], ['ground', '陪着稳下来'], ['giveSpace', '给一点空间']] },
  { key: 'advice', label: '建议方式', choices: [['onlyAsked', '求助时再提'], ['options', '提供选项'], ['smallStep', '一个小步骤']] },
  { key: 'questions', label: '追问频率', choices: [['rare', '尽量少问'], ['occasional', '必要时问'], ['frequent', '适合时留一个问题']] },
  { key: 'cadence', label: '表达节奏', choices: [['even', '平稳'], ['brisk', '明快'], ['spacious', '留些停顿']] },
  { key: 'warmth', label: '亲切程度', choices: [['reserved', '有分寸'], ['balanced', '自然'], ['warm', '亲切']] },
  { key: 'happy', label: '开心时', choices: [['acknowledge', '回应喜悦'], ['celebrate', '一起庆祝'], ['explore', '邀请分享细节']] },
  { key: 'sad', label: '难过时', choices: [['soften', '放柔语气'], ['listen', '先听'], ['giveSpace', '留些空间']] },
] as const

export const expressions = { acknowledge: '简短肯定', mirror: '复述重点', invite: '邀请分享', summarize: '简短小结' }
export const sources = { description: '自然语言描述', excerpt: '粘贴聊天片段', txt: 'TXT 文件' }
export const variantNames = { base: '默认伙伴风格', gentle: '温柔细腻', bright: '活泼开朗', steady: '沉静直接', custom: '自定义风格' }

export type Features = Record<(typeof traits)[number]['key'], string> & {
  averageSentenceChars: number | null
  expressions: (keyof typeof expressions)[]
}
export type StyleSource = keyof typeof sources
export interface StyleCard {
  id: string
  name: string
  description: string
  features: Features
  source: StyleSource
  confirmed: boolean
}
export interface Selection { styleId: string | null; paused: boolean }
export interface StyleLibrary { cards: StyleCard[]; selection: Selection }
export interface ImportPreview { id: string; source: StyleSource; text: string }
export interface Comparison { variants: { variant: keyof typeof variantNames; reply: { text: string } }[] }
