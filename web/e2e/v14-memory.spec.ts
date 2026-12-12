import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { access, writeFile } from 'node:fs/promises'
import { fillRegistration } from './registration.mjs'
import type { Memory } from '../src/memory'

const initial = '我一直很喜欢画画。'
const changed = '我一直很喜欢做纸雕风筝。'

async function register(page: Page) {
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill('记忆验收_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', { name: '注册并登录' }).click()
  await expect(page.getByRole('button', { name: '我的记忆' })).toBeVisible()
}

async function say(page: Page, text: string) {
  const replies = page.locator('article.message.assistant:not([role="status"])')
  const previous = await replies.count()
  await page.getByLabel('输入消息').fill(text)
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await expect(replies).toHaveCount(previous + 1, { timeout: 45_000 })
  await expect(page.getByRole('button', { name: '停止接收回复' })).toHaveCount(0)
  return replies.last()
}

async function fresh(page: Page) {
  await page.getByRole('button', { name: '＋ 新对话' }).click()
  await expect(page.getByRole('heading', { name: '新对话' })).toBeVisible()
}

async function agreed(page: Page): Promise<Memory[]> {
  const rows = await page.request.get('/api/memories')
  expect(rows.ok()).toBeTruthy()
  return rows.json()
}

test('真实 DeepSeek 可控记忆、跨会话、重启、修改、遗忘和账号隔离', async ({ page, browser }, info) => {
  test.skip(process.env.V14_E2E !== '1', 'Requires a real-model V1.4 application')
  test.setTimeout(260_000)
  const capture = (name: string) => page.screenshot({
    path: info.outputPath(name + '.png'), mask: [page.locator('.account > span')], maskColor: '#edf2eb',
  })
  await register(page)
  expect((await (await page.request.get('/api/agent/mode')).json()).mode).toBe('deepseek')
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await page.getByLabel('伙伴名字').fill('晴川')
  await page.getByRole('button', { name: '保存伙伴设置' }).click()
  await expect(page.getByRole('status')).toContainText('已保存')
  await page.getByRole('button', { name: '返回聊天' }).click()
  await say(page, initial)
  const card = page.getByRole('form', { name: '确认长期记忆' })
  await expect(card.getByLabel('建议记住的内容')).toHaveValue(initial)
  expect(await agreed(page)).toEqual([])
  const original = page.locator('article.message.user').filter({ hasText: initial })
  const originalDomId = await original.getAttribute('id')
  await card.locator('summary').click()
  await expect(card).toContainText(initial)
  await capture('01-记忆建议')
  await card.getByRole('button', { name: '确认记住' }).click()
  await expect(page.getByText('已保存这条记忆。')).toBeVisible()
  const [saved] = await agreed(page)
  expect(saved.category).toBe('interest')
  expect(saved.sourceMessageId).toBe(originalDomId?.slice('message-'.length))

  const other = await browser.newContext()
  try {
    const visitor = await other.newPage()
    await register(visitor)
    expect(await agreed(visitor)).toEqual([])
    const csrf = await (await visitor.request.get('/api/auth/csrf')).json()
    const headers = { [csrf.headerName]: csrf.token }
    expect((await visitor.request.delete('/api/memories/' + saved.id, { headers })).status()).toBe(404)
    expect((await visitor.request.post('/api/memories', {
      headers, data: { confirmed: true, text: initial, sourceMessageId: saved.sourceMessageId },
    })).status()).toBe(404)
  } finally { await other.close() }

  const panel = page.getByRole('button', { name: '我的记忆' })
  await panel.click()
  await page.getByRole('button', { name: '查看聊天来源' }).click()
  await expect(original).toBeFocused()
  await fresh(page)
  await expect(await say(page, '最近不知道做什么好。能给一个我平时喜欢的活动吗？')).toContainText('画画')
  await capture('02-跨会话使用')

  await panel.click()
  await page.getByRole('checkbox', { name: '暂停兴趣' }).check()
  await page.getByRole('button', { name: '保存记忆设置' }).click()
  await expect(page.getByText('此类记忆已暂停')).toBeVisible()
  await fresh(page)
  await expect(await say(page, '你记得我的爱好吗？')).not.toContainText('画画')
  await panel.click()
  await page.getByRole('checkbox', { name: '暂停兴趣' }).uncheck()
  await page.getByRole('button', { name: '保存记忆设置' }).click()
  await expect(page.getByText('已启用', { exact: true })).toBeVisible()
  await page.getByLabel('编辑记忆').fill(changed)
  await page.getByRole('button', { name: '保存修改' }).click()
  await expect.poll(async () => (await agreed(page))[0]?.text).toBe(changed)
  await capture('03-记忆管理')

  if (process.env.V14_RESTART_MARKER) {
    await writeFile(process.env.V14_RESTART_MARKER, JSON.stringify({ id: saved.id, content: changed }))
    await expect.poll(async () => {
      try { await access(process.env.V14_RESTART_MARKER + '.ready'); return true }
      catch { return false }
    }, { timeout: 60_000 }).toBeTruthy()
  }
  expect((await agreed(page))[0].text).toBe(changed)
  await fresh(page)
  await expect(await say(page, '你记得我的爱好吗？')).toContainText('纸雕风筝')
  await expect(await say(page, '这件事以后不要记住。')).toContainText('已删除这条长期记忆')
  expect(await agreed(page)).toEqual([])
  await capture('04-真实删除')
  await fresh(page)
  await expect(await say(page, '你记得我的爱好吗？')).not.toContainText(/纸雕风筝|画画/)

  await panel.click()
  await page.getByRole('checkbox', { name: '启用长期记忆' }).uncheck()
  await page.getByRole('button', { name: '保存记忆设置' }).click()
  await expect(page.getByText('长期记忆已关闭。你仍可查看、修改或删除已有记录。')).toBeVisible()
  await fresh(page)
  await say(page, '我一直很喜欢弹钢琴。')
  await expect(card).toHaveCount(0)
  const csrf = await (await page.request.get('/api/auth/csrf')).json()
  const rejected = await page.request.post('/api/memories', {
    headers: { [csrf.headerName]: csrf.token }, data: { confirmed: true, text: '我喜欢弹钢琴' },
  })
  expect(rejected.status()).toBe(409)
  expect((await rejected.json()).code).toBe('memory_disabled')
  expect(await agreed(page)).toEqual([])
})
