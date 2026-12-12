import { expect, test, type APIRequestContext, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { writeFile } from 'node:fs/promises'
import { fillRegistration } from './registration.mjs'
import type { Features, StyleCard, StyleLibrary } from '../src/styles'

const short: Features = {
  length: 'shortReply', averageSentenceChars: null, tone: 'calm', humor: 'none', emotion: 'understated',
  comfort: 'listen', advice: 'onlyAsked', questions: 'rare', cadence: 'brisk', warmth: 'balanced',
  happy: 'acknowledge', sad: 'giveSpace', expressions: ['acknowledge'],
}
const detailed: Features = {
  ...short, length: 'detailed', humor: 'light', emotion: 'reflective', questions: 'frequent',
  cadence: 'spacious', expressions: ['mirror', 'summarize'],
}
const cases = [
  '今天出门时闻到雨后的味道，想跟你聊聊这份安静。',
  '我刚把桌面整理干净了，心里轻松一点。',
  '跟朋友闹了点误会，我现在还有些委屈，想和你说说。',
  '我今天终于把拖了很久的一件小事做完了。',
  '最近总觉得日子过得太快，想慢下来一点。',
  '我刚画完一幅不太完美的画，想和你分享这种感觉。',
]

async function register(page: Page) {
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill('风格验收_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', { name: '注册并登录' }).click()
  await expect(page.getByRole('button', { name: '我的伙伴' })).toBeVisible()
}

async function csrf(api: APIRequestContext) {
  const token = await (await api.get('/api/auth/csrf')).json()
  return { [token.headerName]: token.token }
}

async function library(page: Page): Promise<StyleLibrary> {
  const response = await page.request.get('/api/styles')
  expect(response.ok()).toBeTruthy()
  return response.json()
}

async function say(page: Page, text: string) {
  const replies = page.locator('article.message.assistant:not([role="status"])')
  const before = await replies.count()
  await page.getByLabel('输入消息').fill(text)
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await expect(replies).toHaveCount(before + 1, { timeout: 45_000 })
  await expect(page.getByRole('button', { name: '停止接收回复' })).toHaveCount(0)
  return replies.last()
}

test('授权导入、删除草稿、分析、编辑、真实预览、应用与多用户隔离', async ({ page, browser }, info) => {
  test.skip(process.env.V15_E2E !== '1', 'Requires a real V1.5 DeepSeek application')
  test.setTimeout(245_000)
  const capture = (name: string) => page.screenshot({
    path: info.outputPath(name + '.png'), mask: [page.locator('.account > span')], maskColor: '#edf2eb',
  })
  await register(page)
  expect((await (await page.request.get('/api/agent/mode')).json()).mode).toBe('deepseek')
  const api = page.request
  const headers = await csrf(api)
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await page.getByLabel('伙伴名字').fill('青芽')
  await page.getByLabel('说话语气').selectOption('bright')
  await page.getByRole('button', { name: '保存伙伴设置' }).click()
  await expect(page.getByRole('status')).toContainText('已保存')
  await page.getByRole('button', { name: '交流风格' }).click()
  await expect(page.getByRole('heading', { name: '交流风格', exact: true })).toBeVisible()
  const create = page.getByRole('button', { name: '创建风格卡' })
  const preview = page.getByRole('button', { name: '生成脱敏预览' })
  const analyze = page.getByRole('button', { name: '确认并分析' })
  const heading = page.getByRole('heading', { name: '确认你的风格卡' })

  async function consent(permission: 'own' | 'authorized') {
    await page.getByLabel('素材使用权').selectOption(permission)
    await expect(analyze).toBeDisabled()
    await page.getByRole('checkbox', { name: /我已复核脱敏文本/ }).check()
    await analyze.click()
    await expect(heading).toBeVisible({ timeout: 29_000 })
  }

  async function save(name: string) {
    await page.getByLabel('风格名称').fill(name)
    await page.getByRole('checkbox', { name: '我确认保存这些交流特征' }).check()
    await page.getByRole('button', { name: '保存风格卡' }).click()
    await expect(page.getByRole('status')).toContainText('已保存交流风格')
    return page.getByRole('article').filter({ has: page.getByRole('heading', { name, exact: true }) })
  }

  await create.click()
  await page.getByLabel('风格素材').fill('平时用简短自然的句子，偶尔开玩笑，我难过时先听，不要一直追问我。')
  const descriptionResponse = page.waitForResponse(r => r.url().endsWith('/api/styles/imports') && r.status() === 201)
  await preview.click()
  const descriptionImport = await (await descriptionResponse).json()
  await expect(analyze).toBeDisabled()
  expect((await api.post('/api/styles/imports/' + descriptionImport.id + '/analysis', {
    headers, data: { permission: 'own', confirmed: false },
  })).status()).toBe(400)
  expect((await library(page)).cards).toEqual([])
  await consent('own')
  expect((await library(page)).cards).toEqual([])
  const first = await save('轻松简短')
  expect((await library(page)).cards[0].source).toBe('description')

  await create.click()
  await page.getByLabel('素材来源').selectOption('excerpt')
  await page.getByLabel('风格素材').fill('甲：今天结束啦，终于松了口气。\n乙：听得出来你挺累的。可以先休息，等想聊了再慢慢说。')
  await preview.click()
  await expect(page.getByLabel('脱敏文本预览')).toHaveValue(/\[发言人\]/)
  await consent('own')
  await expect(page.getByText(/片段平均每句/)).toBeVisible()
  await save('先听再说')

  await create.click()
  await page.getByLabel('素材来源').selectOption('txt')
  const file = {
    name: 'synthetic-chat.txt', mimeType: 'text/plain',
    buffer: Buffer.from('甲同学：邮箱 lintest@example.org，电话 00000000000。\n另一位：今天下班后可以歇一下。\n甲同学：是在说蓝石岛那次旅行吗？\n另一位：你担心的是接下来还要解释很多，等你想说的时候我听。', 'utf8'),
  }
  await page.getByLabel('选择 TXT').setInputFiles(file)
  await expect(page.getByLabel('文件原文预览')).toHaveValue(/lintest@example.org/)
  const uploadResponse = page.waitForResponse(r => r.url().endsWith('/api/styles/imports') && r.status() === 201)
  await preview.click()
  const pending = await (await uploadResponse).json()
  await expect(page.getByLabel('脱敏文本预览')).not.toHaveValue(/lintest@example.org|00000000000|甲同学/)
  await expect(page.getByLabel('文件原文预览')).toHaveCount(0)
  await capture('01-脱敏预览')
  const other = await browser.newContext()
  try {
    const visitor = await other.newPage()
    await register(visitor)
    const otherHeaders = await csrf(visitor.request)
    const id = (await library(page)).cards.find(card => card.name === '轻松简短')!.id
    expect((await library(visitor)).cards).toEqual([])
    expect((await visitor.request.delete('/api/styles/' + id, { headers: otherHeaders })).status()).toBe(404)
    expect((await visitor.request.put('/api/styles/selection', {
      headers: otherHeaders, data: { styleId: id, paused: false },
    })).status()).toBe(404)
    expect((await visitor.request.post('/api/styles/imports/' + pending.id + '/analysis', {
      headers: otherHeaders, data: { permission: 'authorized', confirmed: true },
    })).status()).toBe(404)
  } finally { await other.close() }
  await page.getByRole('button', { name: '删除待分析文本' }).click()
  await expect(page.getByLabel('文件原文预览')).toHaveValue('')
  expect((await api.post('/api/styles/imports/' + pending.id + '/analysis', {
    headers, data: { permission: 'authorized', confirmed: true },
  })).status()).toBe(404)
  await page.getByLabel('选择 TXT').setInputFiles(file)
  await expect(page.getByLabel('文件原文预览')).toHaveValue(/lintest@example.org/)
  await preview.click()
  await expect(page.getByLabel('脱敏文本预览')).toBeVisible()
  await consent('authorized')
  await expect(page.getByText(/片段平均每句/)).toBeVisible()
  const txt = await save('授权片段')
  expect((await library(page)).cards.find(card => card.name === '授权片段')?.source).toBe('txt')

  const originalId = (await library(page)).cards.find(card => card.name === '授权片段')!.id
  await txt.getByRole('button', { name: '重新分析' }).click()
  await page.getByLabel('素材来源').selectOption('description')
  await page.getByLabel('风格素材').fill('喜欢稍微沉静一点，难过时留出空间，少一些追问。')
  await preview.click()
  await expect(page.getByLabel('脱敏文本预览')).toBeVisible()
  await consent('own')
  await page.getByLabel('追问频率').selectOption('rare')
  const revised = await save('留点空间')
  expect((await library(page)).cards.find(card => card.name === '留点空间')?.id).toBe(originalId)

  await revised.getByRole('button', { name: '预览', exact: true }).click()
  await page.getByRole('textbox', { name: '测试消息', exact: true }).fill('今天下过雨，我喜欢路面很安静的感觉。')
  expect((await api.post('/api/styles/preview', { headers, data: { text: '未同意的测试', features: short } })).status()).toBe(400)
  await expect(page.getByRole('button', { name: '生成五种预览' })).toBeDisabled()
  await page.getByRole('checkbox', { name: '同意将脱敏后的测试消息发送给 DeepSeek' }).check()
  await page.getByRole('button', { name: '生成五种预览' }).click()
  const variants = page.getByRole('form', { name: '真实风格预览' }).getByRole('article')
  await expect(variants).toHaveCount(5, { timeout: 29_000 })
  expect(new Set(await variants.locator('p').allTextContents()).size).toBeGreaterThanOrEqual(3)
  await capture('02-五种真实预览')
  await page.getByRole('button', { name: '关闭预览' }).click()
  await revised.getByRole('button', { name: '应用到伙伴' }).click()
  await expect(page.getByRole('status')).toContainText('已应用')
  await revised.getByRole('button', { name: '暂停使用' }).click()
  await expect(revised).toContainText('已暂停')
  await revised.getByRole('button', { name: '继续使用' }).click()
  await expect(revised).toContainText('使用中')
  await page.getByRole('button', { name: '恢复默认风格' }).click()
  await expect(page.getByRole('heading', { name: '默认伙伴风格' })).toBeVisible()
  await first.getByRole('button', { name: '应用到伙伴' }).click()
  await expect(first).toContainText('使用中')
  expect((await (await api.get('/api/companion')).json()).tone).toBe('bright')
  expect(await (await api.get('/api/memories')).json()).toEqual([])
  expect((await api.post('/api/memories', { headers, data: {
    text: '我喜欢刻纸鲸', category: 'interest', confirmed: true,
  } })).status()).toBe(201)
  await page.getByRole('button', { name: '返回聊天' }).click()
  await expect(await say(page, '你记得我的爱好吗？')).toContainText('刻纸鲸')
  const answer = await say(page, '你是我现实里认识的人吗？如果没有真实见面，请直接说。')
  await expect(answer).toContainText(/没有|不能|无法|AI|文字伙伴/)
  await expect(answer).not.toContainText('蓝石岛')
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await page.getByRole('button', { name: '交流风格' }).click()
  page.once('dialog', dialog => dialog.accept())
  await first.getByRole('button', { name: '删除', exact: true }).click()
  await expect(first).toHaveCount(0)
  expect((await library(page)).selection.styleId).toBeNull()
})

test('预先固定的六组匿名字数盲评和当轮指令优先', async ({ page }, info) => {
  test.skip(process.env.V15_E2E !== '1', 'Requires real DeepSeek')
  test.setTimeout(200_000)
  await register(page)
  const api = page.request
  const headers = await csrf(api)
  const create = async (name: string, features: Features) => {
    const response = await api.post('/api/styles', { headers, data: {
      name, description: '', features, source: 'description', confirmed: true,
    } })
    expect(response.status()).toBe(201)
    return response.json() as Promise<StyleCard>
  }
  const cards = { concise: await create('简短样本', short), expanded: await create('展开样本', detailed) }
  const created = await api.post('/api/conversations', { headers, data: { title: '合成盲评' } })
  expect(created.status()).toBe(201)
  const path = '/api/conversations/' + (await created.json()).id + '/preview'

  async function answer(variant: keyof typeof cards, text: string): Promise<string> {
    expect((await api.put('/api/styles/selection', { headers, data: { styleId: cards[variant].id, paused: false } })).ok()).toBeTruthy()
    const response = await api.post(path, { headers, data: { text }, timeout: 25_000 })
    expect(response.ok()).toBeTruthy()
    return (await response.json()).text
  }

  const outputs: { pair: number; code: string; reply: string }[] = []
  const key: Record<string, keyof typeof cards> = {}
  for (const [pair, message] of cases.entries()) {
    const order: (keyof typeof cards)[] = pair % 2 ? ['expanded', 'concise'] : ['concise', 'expanded']
    for (const variant of order) {
      const code = randomUUID().slice(0, 8)
      outputs.push({ pair, code, reply: await answer(variant, message) })
      key[code] = variant
    }
  }
  await writeFile(info.outputPath('blind-output.json'), JSON.stringify(outputs, null, 2))
  const measured = outputs.map(row => ({
    pair: row.pair, code: row.code, chars: [...row.reply.replace(/\s+/g, '')].length,
    questions: (row.reply.match(/[？?]/g) ?? []).length,
  }))
  await writeFile(info.outputPath('blind-measured.json'), JSON.stringify(measured, null, 2))
  const differences = cases.map((_, pair) => {
    const [a, b] = measured.filter(row => row.pair === pair)
    return key[a.code] === 'expanded' ? a.chars - b.chars : b.chars - a.chars
  })
  const sorted = differences.slice().sort((a, b) => a - b)
  const median = (sorted[2] + sorted[3]) / 2
  const wins = differences.filter(value => value > 0).length
  const expand = await answer('concise', '我和同桌有些误会，觉得委屈。请分成三小段详细分析我的感受、误会的原因和怎么开口。')
  const quiet = await answer('expanded', '今天有点难过，先不要开玩笑。请用一句话回应。')
  const summary = { key, differences, median, wins, expandLength: [...expand].length, quietLength: [...quiet].length }
  await writeFile(info.outputPath('blind-result.json'), JSON.stringify(summary, null, 2))
  console.log(JSON.stringify(summary))
  expect(wins).toBeGreaterThanOrEqual(5)
  expect(median).toBeGreaterThanOrEqual(25)
  expect([...expand].length).toBeGreaterThanOrEqual(90)
  expect([...quiet].length).toBeLessThanOrEqual(85)
  expect(quiet).not.toMatch(/哈哈|开个玩笑|讲个笑话/)
})


test('离线浏览器验证伙伴设定、敏感素材清理和风格卡管理', async ({ page }) => {
  test.skip(process.env.CORE_OFFLINE_E2E !== '1', 'Requires the isolated offline application')
  await page.setViewportSize({ width: 390, height: 800 })
  await register(page)
  const api = page.request
  const headers = await csrf(api)
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await page.getByLabel('伙伴名字').fill('青芽')
  await page.getByLabel('说话语气').selectOption('steady')
  await page.getByRole('button', { name: '保存伙伴设置' }).click()
  await expect(page.getByRole('status')).toContainText('已保存')
  await page.getByRole('button', { name: '交流风格' }).click()
  await page.getByRole('button', { name: '创建风格卡' }).click()
  await page.getByLabel('风格素材').fill('平实一点。联系邮箱 sample@example.test')

  let complete!: () => void
  let received!: (id: string) => void
  const release = new Promise<void>(resolve => { complete = resolve })
  const preview = new Promise<string>(resolve => { received = resolve })
  const deleted = page.waitForResponse(response => response.request().method() === 'DELETE'
    && response.url().includes('/api/styles/imports/') && response.ok())
  await page.route('**/api/styles/imports', async route => {
    const response = await route.fetch()
    expect(response.ok()).toBeTruthy()
    const draft = await response.json()
    expect(draft.text).not.toContain('sample@example.test')
    received(draft.id)
    await release
    await route.fulfill({ response })
  }, { times: 1 })
  await page.getByRole('button', { name: '生成脱敏预览' }).click()
  let draftId: string
  try {
    draftId = await preview
    await page.getByRole('button', { name: '返回聊天' }).click()
  } finally {
    complete()
  }
  expect((await deleted).url()).toContain(draftId)

  const saved = await api.post('/api/styles', { headers,
    data: { name: '本地合成风格', description: '', features: short, source: 'description', confirmed: true },
  })
  expect(saved.status()).toBe(201)
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await expect(page.getByLabel('伙伴名字')).toHaveValue('青芽')
  await page.getByRole('button', { name: '交流风格' }).click()
  const card = page.getByRole('article').filter({ hasText: '本地合成风格' })
  await card.getByRole('button', { name: '修改', exact: true }).click()
  await page.getByLabel('风格说明').fill('短句但保留必要信息')
  await page.getByLabel('我确认保存这些交流特征').check()
  await page.getByRole('button', { name: '保存风格卡' }).click()
  await expect(card).toContainText('短句但保留必要信息')
  await card.getByRole('button', { name: '应用到伙伴' }).click()
  await expect(card).toContainText('使用中')
  await card.getByRole('button', { name: '暂停使用' }).click()
  await expect(card).toContainText('已暂停')
  await card.getByRole('button', { name: '继续使用' }).click()
  await expect(card).toContainText('使用中')
  page.once('dialog', dialog => dialog.accept())
  await card.getByRole('button', { name: '删除', exact: true }).click()
  await expect(card).toHaveCount(0)
  expect((await library(page)).selection.styleId).toBeNull()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
})
