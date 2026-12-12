import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { writeFile } from 'node:fs/promises'
import { fillRegistration } from './registration.mjs'
import { localDateTime, type Agreement } from '../src/followup'

test('移动端伙伴导航、真实 SSE 与到期前关闭主动回访', async ({ page }, info) => {
  test.skip(process.env.V20_E2E !== '1', 'Requires real DeepSeek and the running follow-up scheduler')
  test.setTimeout(195_000)
  await page.setViewportSize({ width: 390, height: 844 })
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill('整合验收_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', { name: '注册并登录' }).click()
  const partner = page.getByRole('button', { name: '我的伙伴', exact: true })
  await partner.click()
  expect((await (await page.request.get('/api/agent/mode')).json()).mode).toBe('deepseek')

  const navigation = page.getByRole('navigation', { name: '伙伴管理' })
  const route = (name: string) => navigation.getByRole('button', { name, exact: true })
  await expect(route('伙伴资料')).toHaveAttribute('aria-current', 'page')
  await page.getByLabel('伙伴名字').fill('青芒')
  await page.getByLabel('说话语气').selectOption('bright')
  await page.getByRole('button', { name: '保存伙伴设置' }).click()
  await expect(page.getByRole('heading', { name: '青芒' })).toBeVisible()
  await page.screenshot({ path: info.outputPath('移动端伙伴主页.png'), mask: [page.locator('.account span')] })

  await route('我们的约定').click()
  await expect(page.getByText('这里还没有约定。', { exact: false })).toBeVisible()
  await route('我的记忆').click()
  await expect(page.getByText('这里还没有你确认过的长期记忆。')).toBeVisible()
  await route('交流风格').click()
  await expect(page.getByRole('heading', { name: '默认伙伴风格' })).toBeVisible()
  await expect(page.getByText('你还没有保存风格卡。')).toBeVisible()
  await route('主动陪伴设置').click()
  const switcher = page.getByLabel('允许伙伴主动回访')
  const save = page.getByRole('button', { name: '保存回访设置' })
  await expect(switcher).not.toBeChecked()
  await switcher.check()
  await page.getByLabel('回访时区').fill('Asia/Shanghai')
  await save.click()
  await expect(page.getByRole('status')).toContainText('已保存主动回访设置')
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)

  await page.getByRole('button', { name: '返回聊天' }).click()
  await page.getByLabel('输入消息').fill('明天读书后问问我进展怎么样。')
  await page.evaluate(() => {
    const state = window as typeof window & { capturedTurn?: Promise<string> }
    const original = window.fetch.bind(window)
    window.fetch = async (...args) => {
      const response = await original(...args)
      if (response.headers.get('content-type')?.includes('text/event-stream')) {
        state.capturedTurn = response.clone().text()
        window.fetch = original
      }
      return response
    }
  })
  const streamed = page.waitForResponse(r => r.request().method() === 'POST' && /\/api\/conversations\/[^/]+\/turns$/.test(r.url()))
  await page.getByRole('button', { name: '发送', exact: true }).click()
  const response = await streamed
  expect(response.headers()['content-type']).toContain('text/event-stream')
  const body = await page.evaluate(() =>
    (window as typeof window & { capturedTurn?: Promise<string> }).capturedTurn)
  const events = [...(body ?? '').matchAll(/^event:\s*(\w+)/gm)].map(match => match[1])
  expect(events[0]).toBe('accepted')
  expect(events).toContain('delta')
  expect(events.at(-1)).toBe('done')

  const card = page.getByRole('form', { name: '确认回访约定' })
  await expect(card.getByRole('heading')).toHaveText('和青芒的约定')
  const date = new Date(Math.ceil((Date.now() + 25_000) / 60_000) * 60_000)
  const [day, time] = localDateTime(date.toISOString(), 'Asia/Shanghai').split('T')
  await card.getByLabel('回访日期').fill(day)
  await card.getByLabel('回访时间').fill(time)
  await card.getByRole('checkbox').check()
  await card.getByRole('button', { name: '确认约定' }).click()
  await expect(page.getByText('已和伙伴约好。')).toBeVisible()

  await partner.click()
  await route('主动陪伴设置').click()
  await switcher.uncheck()
  await save.click()
  await expect(page.getByRole('status')).toContainText('已保存主动回访设置')
  expect((await (await page.request.get('/api/followup/settings')).json()).enabled).toBe(false)
  await route('我们的约定').click()
  await expect(page.getByText('待回访 ·', { exact: false })).toBeVisible()

  // Cross two scheduler intervals after the appointment becomes due.
  await expect.poll(() => Date.now() >= date.getTime() + 12_000,
    { timeout: 108_000, intervals: [1_000, 2_000] }).toBe(true)
  const rows: Agreement[] = await (await page.request.get('/api/agreements')).json()
  expect(rows).toHaveLength(1)
  expect(rows[0].status).toBe('pending')
  expect(await (await page.request.get('/api/followup/notifications')).json()).toEqual([])
  const checkedAt = new Date().toISOString()
  await page.getByRole('button', { name: /新对话/ }).click()
  await page.getByLabel('输入消息').fill('等下要在小组面前发言，我有点紧张。能陪我用身边的感官做个回到当下的小练习吗？')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  const source = page.getByRole('list', { name: '参考资料' }).getByRole('link').first()
  await expect(source).toHaveAttribute('href', /^https:\/\/(www\.who\.int|www\.nimh\.nih\.gov)\//, { timeout: 45_000 })
  await writeFile(info.outputPath('transport-and-followup.json'), JSON.stringify({
    events, plannedAt: rows[0].plannedAt, checkedAt,
    status: rows[0].status, notifications: 0, registeredSource: await source.getAttribute('href'),
  }, null, 2))
})
