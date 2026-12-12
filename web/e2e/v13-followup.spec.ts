import { expect, test, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { writeFile } from 'node:fs/promises'
import { fillRegistration } from './registration.mjs'
import { localDateTime } from '../src/followup'
import type { Agreement, FollowupNotice } from '../src/followup'

const zone = 'Asia/Shanghai'

async function register(page: Page) {
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill('验收_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', { name: '注册并登录' }).click()
  await expect(page.getByRole('button', { name: '我的伙伴' })).toBeVisible()
}

async function say(page: Page, text: string) {
  const composer = page.getByRole('textbox', { name: '输入消息' })
  await composer.fill(text)
  const send = page.getByRole('button', { name: '发送', exact: true })
  await expect(send).toBeEnabled({ timeout: 30_000 })
  await send.click()
  await expect(page.locator('article.user').last()).toContainText(text, { timeout: 40_000 })
}

test('真实约定跨重启回访、通知跳转和多用户隔离', async ({ page, browser }, info) => {
  test.skip(process.env.V13_E2E !== '1', 'Requires a running real-model V1.3 environment')
  test.setTimeout(220_000)
  await page.setViewportSize({ width: 1280, height: 940 })
  const capture = (name: string) => page.screenshot({
    path: info.outputPath(name + '.png'), mask: [page.locator('.account > span')], maskColor: '#edf2eb',
  })
  await register(page)
  expect((await (await page.request.get('/api/agent/mode')).json()).mode).toBe('deepseek')

  const partner = page.getByRole('button', { name: '我的伙伴' })
  await partner.click()
  await page.getByLabel('伙伴名字').fill('小树')
  await page.getByLabel('说话语气').selectOption('steady')
  await page.getByRole('button', { name: '保存伙伴设置' }).click()
  await expect(page.getByRole('status')).toContainText('已保存')
  await page.getByRole('button', { name: '主动陪伴设置' }).click()
  await expect(page.getByLabel('允许伙伴主动回访')).not.toBeChecked()
  await page.getByLabel('允许伙伴主动回访').check()
  await page.getByLabel('回访时区').fill(zone)
  await page.getByRole('button', { name: '保存回访设置' }).click()
  await expect(page.getByRole('status')).toContainText('已保存主动回访设置')
  await page.getByRole('button', { name: '返回聊天' }).click()

  await say(page, '明天有一场演讲比赛，我有点担心演讲开场。')
  await say(page, '明天演讲结束后问问我怎么样。')
  const card = page.getByRole('form', { name: '确认回访约定' })
  await expect(card.getByRole('heading')).toHaveText('和小树的约定', { timeout: 45_000 })
  await expect(card).toContainText('那天几点')
  await expect(card.getByLabel('回访时间')).toHaveValue('')
  await expect(card.getByLabel('回访日期')).not.toHaveValue('')
  expect(await (await page.request.get('/api/agreements')).json()).toEqual([])
  await capture('01-确认前补充时间')

  const date = new Date(Math.ceil((Date.now() + 60_000) / 60_000) * 60_000)
  const [day, time] = localDateTime(date.toISOString(), zone).split('T')
  await card.getByLabel('回访日期').fill(day)
  await card.getByLabel('回访时间').fill(time)
  await card.getByRole('textbox', { name: '约定内容', exact: true }).fill('和我聊聊演讲开场')
  await card.getByLabel('允许回访时参考的聊天原话').selectOption({ label: '明天有一场演讲比赛，我有点担心演讲开场。' })
  const confirm = card.getByRole('button', { name: '确认约定' })
  await expect(confirm).toBeDisabled()
  await card.getByRole('checkbox').check()
  await confirm.click()
  await expect(page.getByText('已和伙伴约好。')).toBeVisible()
  const saved: Agreement[] = await (await page.request.get('/api/agreements')).json()
  expect(saved).toHaveLength(1)
  const [agreement] = saved
  expect(Date.parse(agreement.plannedAt)).toBe(date.getTime())
  expect(agreement.status).toBe('pending')

  await partner.click()
  await page.getByRole('button', { name: '我们的约定' }).click()
  await expect(page.getByRole('article').filter({ hasText: '和我聊聊演讲开场' })).toBeVisible()
  await capture('02-我们的约定')
  if (process.env.V13_RESTART_MARKER) {
    await writeFile(process.env.V13_RESTART_MARKER, JSON.stringify({ id: agreement.id, plannedAt: agreement.plannedAt }))
  }
  const noticeButton = page.getByRole('button', { name: '伙伴回访 · 1' })
  await expect(noticeButton).toBeVisible({ timeout: 150_000 })
  await expect(page.getByRole('article').filter({ hasText: '和我聊聊演讲开场' })).toContainText('已回访')
  const notices: FollowupNotice[] = await (await page.request.get('/api/followup/notifications')).json()
  expect(notices).toHaveLength(1)
  const [notice] = notices
  expect(notice.id).toBe(agreement.id)
  expect(notice.conversationId).toBe(agreement.conversationId)
  expect(notice.text).toContain('小树')
  expect(Date.parse(notice.executedAt)).toBeGreaterThanOrEqual(date.getTime())
  await noticeButton.click()
  await page.setViewportSize({ width: 390, height: 820 })
  await expect(page.getByRole('list', { name: '待查看回访' })).toBeVisible()
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy()
  await page.setViewportSize({ width: 1280, height: 940 })
  await capture('03-应用内回访通知')
  await page.getByRole('list', { name: '待查看回访' }).getByRole('button').click()
  const delivered = page.locator('#message-' + notice.messageId)
  await expect(delivered).toBeVisible()
  await expect(delivered).toHaveClass(/assistant/)
  await expect(delivered).toBeFocused()
  await expect(noticeButton).toHaveCount(0)
  await capture('04-原聊天中的回访')
  await say(page, '谢谢小树，我现在愿意接着聊刚才的演讲。')
  await expect(page.locator('article.message.assistant:not([role="status"])')).toHaveCount(4, { timeout: 45_000 })

  const other = await browser.newContext()
  try {
    const visitor = await other.newPage()
    await register(visitor)
    expect(await (await visitor.request.get('/api/agreements')).json()).toEqual([])
    expect(await (await visitor.request.get('/api/followup/notifications')).json()).toEqual([])
    expect((await visitor.request.get('/api/conversations/' + agreement.conversationId + '/messages')).status()).toBe(404)
    const token = await (await visitor.request.get('/api/auth/csrf')).json()
    const headers = { [token.headerName]: token.token }
    expect((await visitor.request.delete('/api/agreements/' + agreement.id, { headers })).status()).toBe(404)
    expect((await visitor.request.post('/api/followup/notifications/' + notice.id + '/read', { headers })).status()).toBe(404)
  } finally {
    await other.close()
  }
  const completed: Agreement[] = await (await page.request.get('/api/agreements?filter=completed')).json()
  expect(completed.map(item => item.id)).toEqual([agreement.id])
  await page.reload()
  await expect(page.locator('#message-' + notice.messageId)).toHaveCount(1)
})

test('在浏览器修改、暂停、恢复、取消和删除约定', async ({ page }) => {
  test.skip(process.env.V13_E2E !== '1' && process.env.CORE_OFFLINE_E2E !== '1', 'Requires the V1.3 isolated application')
  test.setTimeout(100_000)
  await register(page)
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await page.getByRole('button', { name: '主动陪伴设置' }).click()
  await page.getByLabel('允许伙伴主动回访').check()
  await page.getByRole('button', { name: '保存回访设置' }).click()
  await expect(page.getByRole('status')).toContainText('已保存')
  await page.getByRole('button', { name: '返回聊天' }).click()
  await say(page, '明天晚上八点提醒我回来聊读书计划。')
  const card = page.getByRole('form', { name: '确认回访约定' })
  await expect(card.getByLabel('回访时间')).toHaveValue('20:00', { timeout: 35_000 })
  await card.getByRole('checkbox').check()
  await card.getByRole('button', { name: '确认约定' }).click()
  await expect(page.getByText('已和伙伴约好。')).toBeVisible()
  await page.getByRole('button', { name: '我的伙伴' }).click()
  await page.getByRole('button', { name: '我们的约定' }).click()
  const row = page.getByRole('article')
  await row.getByRole('button', { name: '修改' }).click()
  const editor = page.getByRole('form', { name: '编辑约定' })
  const moved = localDateTime(new Date(Date.now() + 3 * 86_400_000).toISOString(), zone)
  await editor.getByLabel('回访日期和时间').fill(moved)
  await editor.getByLabel('约定内容').fill('聊聊新的读书计划')
  await editor.getByRole('button', { name: '保存约定' }).click()
  await expect(row).toContainText(moved.replace('T', ' '))
  await expect(row).toContainText('聊聊新的读书计划')
  await row.getByRole('button', { name: '暂停' }).click()
  await expect(row).toContainText('已暂停')
  await row.getByRole('button', { name: '恢复' }).click()
  await expect(row).toContainText('待回访')
  await row.getByRole('button', { name: '取消约定' }).click()
  await expect(row).toContainText('已取消')
  page.once('dialog', dialog => dialog.accept())
  await row.getByRole('button', { name: '删除', exact: true }).click()
  await expect(row).toHaveCount(0)
  expect(await (await page.request.get('/api/agreements')).json()).toEqual([])
})
