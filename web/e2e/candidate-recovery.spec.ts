import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { fillRegistration } from './registration.mjs'

test('SSE 断开后恢复草稿、同编号重试与已提交消息去重', async ({ page }) => {
  const real = process.env.V20_E2E === '1'
  test.skip(!real && process.env.CORE_OFFLINE_E2E !== '1', 'Requires an isolated Candidate application')
  test.setTimeout(90_000)
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill('恢复验收_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', { name: '注册并登录' }).click()
  await expect(page.getByLabel('输入消息')).toBeVisible()
  expect((await (await page.request.get('/api/agent/mode')).json()).mode).toBe(real ? 'deepseek' : 'mock')

  const draft = '我今天在书店看到一本蓝色封面的书。'
  const input = page.getByLabel('输入消息')
  const send = page.getByRole('button', { name: '发送', exact: true })
  let firstId = ''
  await page.route('**/turns', async route => {
    firstId = route.request().postDataJSON().clientMessageId
    await route.abort('failed')
  }, { times: 1 })

  let releaseHistory!: () => void
  const heldHistory = new Promise<void>(resolve => { releaseHistory = resolve })
  await page.route('**/messages?limit=40', async route => {
    await heldHistory
    await route.fulfill({ json: [] }).catch(() => {})
  }, { times: 1 })
  try {
    await input.fill(draft)
    await send.click()
    await expect(page.getByRole('alert')).toContainText('草稿已恢复')
    await expect(input).toHaveValue(draft)
    await expect(send).toBeEnabled({ timeout: 10_000 })
  } finally {
    releaseHistory()
  }
  expect(firstId).toBeTruthy()

  let retryId = ''
  let turnPath = ''
  let received = ''
  await page.route('**/turns', async route => {
    retryId = route.request().postDataJSON().clientMessageId
    turnPath = new URL(route.request().url()).pathname
    const response = await route.fetch()
    expect(response.ok()).toBeTruthy()
    received = await response.text()
    const done = received.search(/^event:\s*done/m)
    expect(done).toBeGreaterThan(0)
    await route.fulfill({ status: 200, contentType: 'text/event-stream', body: received.slice(0, done) })
  }, { times: 1 })
  await send.click()
  await expect(page.getByRole('alert')).toContainText('回复连接已中断', { timeout: 45_000 })
  expect(retryId).toBe(firstId)
  expect(received).toMatch(/^event:\s*accepted/m)
  expect(received).toMatch(/^event:\s*delta/m)

  await page.reload()
  await expect(page.locator('article.message.user')).toHaveCount(1)
  await expect(page.locator('article.message.assistant')).toHaveCount(1)
  const csrf = await (await page.request.get('/api/auth/csrf')).json()
  const duplicate = await page.request.post(turnPath, {
    headers: { [csrf.headerName]: csrf.token, Accept: 'text/event-stream, application/json' },
    data: { text: draft, clientMessageId: firstId },
  })
  expect(duplicate.status()).toBe(409)
  expect((await duplicate.json()).code).toBe('duplicate_turn')
  await page.reload()
  await expect(page.locator('article.message.user')).toHaveCount(1)
  await expect(page.locator('article.message.assistant')).toHaveCount(1)
})
