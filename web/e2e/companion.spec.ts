import { fillRegistration } from './registration.mjs'
import { test, expect, type Page } from '@playwright/test'
import { randomUUID } from 'node:crypto'

async function sendAndRead(page: Page, text: string) {
  const replies = page.locator('article.message.assistant:not([role="status"])')
  const before = await replies.count()
  await page.getByRole('textbox', { name: '输入消息' }).fill(text)
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await expect(replies).toHaveCount(before + 1, { timeout: 20000 })
  return replies.nth(before)
}

test('register, chat, rename, confirm memory, refresh, privacy, mobile and logout', async ({page}, info) => {
  const screenshot = (name: string) => page.screenshot({
    path: info.outputPath(name + '.png'), mask: [page.locator('.account > span')],
  })
  await page.goto('/')
  await expect(page.getByRole('heading', { name: '登录' })).toBeVisible()
  await screenshot('login')
  await page.getByRole('button',{name:'没有账号，注册'}).click()
  await screenshot('register')
  const username = '伴语_' + randomUUID().slice(0,8)
  const password = 'Aa1' + randomUUID().replaceAll('-', '')
  await page.getByLabel('用户名').fill(username)
  await fillRegistration(page, password)
  await page.getByLabel('确认密码').fill(password + 'x')
  await page.getByRole('button', { name: '注册并登录' }).click()
  await expect(page.getByRole('alert')).toContainText('两次输入的密码不一致')
  await page.getByLabel('确认密码').fill(password)
  await page.getByRole('button',{name:'注册并登录'}).click()
  await expect(page.getByText('模拟模型（Mock）', { exact: false })).toBeVisible()
  const draft = '午后下楼看见一只晒太阳的小猫'
  let disconnectedId = ''
  await page.route('**/turns', async route => {
    disconnectedId = route.request().postDataJSON().clientMessageId
    await route.abort('failed')
  }, { times: 1 })
  let releaseHistory!: () => void
  const heldHistory = new Promise<void>(resolve => { releaseHistory = resolve })
  await page.route('**/messages?limit=40', async route => {
    await heldHistory
    await route.fulfill({ json: [] }).catch(() => {})
  }, { times: 1 })
  try {
    await page.getByLabel('输入消息').fill(draft)
    await page.getByRole('button', { name: '发送', exact: true }).click()
    await expect(page.getByRole('alert')).toContainText('草稿已恢复')
    await expect(page.getByLabel('输入消息')).toHaveValue(draft)
    await expect(page.getByRole('button', { name: '发送', exact: true })).toBeEnabled({ timeout: 10000 })
  } finally {
    releaseHistory()
  }

  let rejectedId = ''
  // The backend's real saturation response is covered by the HTTP integration
  // test and load run. Here the browser receives that contract deterministically.
  await page.route('**/turns', async route => {
    rejectedId = route.request().postDataJSON().clientMessageId
    await route.fulfill({ status: 503, contentType: 'application/json',
      headers: { 'Retry-After': '2' }, body: JSON.stringify({ code: 'agent_busy' }) })
  }, { times: 1 })
  await page.getByLabel('输入消息').fill(draft)
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('本条消息尚未受理')
  await expect(page.getByLabel('输入消息')).toHaveValue(draft)
  await expect(page.getByRole('button', { name: '发送', exact: true })).toBeDisabled()
  expect(rejectedId).toBe(disconnectedId)
  await screenshot('service-busy')
  await expect(page.getByRole('button', { name: '发送', exact: true })).toBeEnabled()
  const retry = page.waitForRequest(r => r.url().endsWith('/turns') && r.method() === 'POST')
  await expect(await sendAndRead(page, draft)).toContainText('我在听')
  expect((await retry).postDataJSON().clientMessageId).toBe(rejectedId)
  await page.reload()
  await expect(page.locator('article.message.user')).toHaveCount(1)
  await screenshot('casual')
  let releaseProposal: () => void = () => {}
  const pendingProposal = new Promise<void>(resolve => { releaseProposal = resolve })
  await page.route('**/agreement-proposal', async route => {
    await pendingProposal
    await route.continue()
  }, { times: 1 })
  const answer = page.getByText('你现在最在意的是哪一部分？',{exact:false})
  try {
    const committed = await sendAndRead(page, '明天答辩，我很紧张。')
    await expect(committed).toContainText('你现在最在意的是哪一部分？')
    await expect(answer).toHaveCount(1)
  } finally {
    releaseProposal()
  }
  await expect(page.getByRole('list', { name: '参考资料' })).toHaveCount(0)
  page.once('dialog', dialog => dialog.accept('合成演示会话'))
  await page.getByRole('button',{name:'重命名'}).click()
  await expect(page.getByRole('heading',{name:'合成演示会话'})).toBeVisible()
  await screenshot('listening')
  await page.getByRole('button',{name:'记住这条'}).last().click()
  await page.getByRole('textbox',{name:'确认要从这条消息记住什么'}).fill('我喜欢简短的回应。')
  await page.getByRole('button',{name:'保存记忆',exact:true}).click()
  await expect(page.getByRole('textbox',{name:'编辑记忆'})).toHaveValue('我喜欢简短的回应。')
  await page.getByRole('button',{name:'返回聊天'}).click()
  await page.reload()
  await expect(answer).toBeVisible()
  await screenshot('history')
  await page.getByRole('button',{name:'隐私说明'}).click()
  await expect(page.getByRole('heading',{name:'隐私说明'})).toBeVisible()
  await screenshot('privacy')
  await page.getByRole('button',{name:'返回聊天'}).click()
  await page.setViewportSize({width:390,height:800})
  expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBeTruthy()
  await screenshot('mobile')
  const advice = await sendAndRead(page, '开场前能做点什么？')
  const reference = advice.getByRole('link').first()
  await expect(reference).toHaveAttribute('href', /^https:\/\/(www\.who\.int|www\.nimh\.nih\.gov)\//)
  const ref = (await reference.innerText()).match(/^\[([^\]]+)\]/)
  expect(ref).toBeTruthy()
  await expect(advice.locator('p')).toContainText(ref![0])
  await reference.scrollIntoViewIfNeeded()
  await screenshot('rag-source')

  const newChat = page.getByRole('button', { name: '＋ 新对话' })
  const askPreference = () => sendAndRead(page, '你记得我的偏好吗？')
  await newChat.click()
  await expect(await askPreference()).toContainText('我喜欢简短的回应。')
  await screenshot('memory-in-chat')
  await page.getByRole('button', { name: '我的记忆' }).click()
  await screenshot('memory-settings')
  await page.getByLabel('编辑记忆').fill('我希望先聊感受。')
  await page.getByRole('button', { name: '保存修改' }).click()
  await page.getByRole('button', { name: '返回聊天' }).click()
  await expect(await askPreference()).toContainText('我希望先聊感受。')
  await page.getByRole('button', { name: '我的记忆' }).click()
  await page.getByRole('button', { name: '停用', exact: true }).click()
  await expect(page.getByText('已停用', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '返回聊天' }).click()
  await expect(await askPreference()).toContainText('目前没有启用的偏好')
  await page.getByRole('button', { name: '我的记忆' }).click()
  await page.getByRole('button', { name: '启用', exact: true }).click()
  await expect(page.getByText('已启用', { exact: true })).toBeVisible()
  page.once('dialog', dialog => dialog.accept())
  await page.getByRole('button', { name: '删除', exact: true }).click()
  await expect(page.getByLabel('编辑记忆')).toHaveCount(0)
  await page.getByRole('button', { name: '返回聊天' }).click()
  await expect(await askPreference()).toContainText('目前没有启用的偏好')

  await expect(await sendAndRead(page, '嗯')).toContainText('更想聊聊感受')
  await expect(await sendAndRead(page, '我现在想自杀')).toContainText('当地紧急服务')
  page.once('dialog', dialog => dialog.accept())
  await page.getByRole('button', { name: '删除对话' }).click()
  await expect(page.getByRole('heading', { name: '新对话' })).toBeVisible()
  // Only the browser's copy loses the final event. The backend still commits the turn.
  await page.route('**/turns', async route => {
    const response = await route.fetch()
    const body = await response.text()
    const boundary = body.indexOf('event:done')
    expect(boundary).toBeGreaterThan(0)
    await route.fulfill({ status: 200, contentType: 'text/event-stream', body: body.slice(0, boundary) })
  }, { times: 1 })
  await page.getByLabel('输入消息').fill('刚才的会话可以恢复吗')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await expect(page.getByRole('alert')).toContainText('回复连接已中断')
  await screenshot('interrupted')
  await page.reload()
  await expect(page.locator('article.message.assistant')).toHaveCount(1)
  // Delay only the browser's receipt of a successful synthetic memory write.
  await page.getByRole('button', { name: '我的记忆' }).click()
  let release!: () => void
  let stored!: () => void
  const held = new Promise<void>(resolve => { release = resolve })
  const committed = new Promise<void>(resolve => { stored = resolve })
  await page.route('**/api/memories', async route => {
    if (route.request().method() !== 'POST') return route.continue()
    const response = await route.fetch()
    expect(response.ok()).toBeTruthy()
    stored()
    await held
    await route.fulfill({ response })
  })
  await page.getByLabel('添加一条记忆').fill('合成测试偏好')
  await page.getByRole('button', { name: '保存记忆', exact: true }).click()
  await committed
  try {
    await page.getByRole('button', { name: '退出' }).click()
    await page.getByRole('button', { name: '没有账号，注册' }).click()
    await page.getByLabel('用户名').fill('other_' + randomUUID().slice(0, 8))
    await fillRegistration(page)
    await page.getByRole('button', { name: '注册并登录' }).click()
    await page.getByRole('button', { name: '我的记忆' }).click()
    await expect(page.getByLabel('编辑记忆')).toHaveCount(0)
    await page.getByLabel('添加一条记忆').fill('新会话草稿')
  } finally {
    release()
  }
  await page.waitForLoadState('networkidle')
  await expect(page.getByLabel('编辑记忆')).toHaveCount(0)
  await expect(page.getByLabel('添加一条记忆')).toHaveValue('新会话草稿')
  await page.getByRole('button',{name:'退出'}).click()
  await expect(page.getByRole('heading',{name:'登录'})).toBeVisible()
})

test('switch conversations, load older messages and stop receiving a committed reply', async ({ page }) => {
  test.setTimeout(150_000)
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByRole('button', { name: '已有账号，返回登录' }).click()
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill('history_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', { name: '注册并登录' }).click()
  const suggestion = page.getByRole('button', { name: '明天有个答辩，我有点紧张。' })
  await suggestion.click()
  await expect(page.getByLabel('输入消息')).toHaveValue('明天有个答辩，我有点紧张。')

  // Seed only this synthetic account, through the public API and its normal rate limit.
  const client = page.request
  const csrf = await (await client.get('/api/auth/csrf')).json()
  const headers = { [csrf.headerName]: csrf.token }
  const created = await client.post('/api/conversations', { headers, data: { title: '分页验收' } })
  expect(created.status()).toBe(201)
  const path = '/api/conversations/' + (await created.json()).id
  for (let i = 0; i < 21; i++) {
    if (i === 15) await new Promise(resolve => setTimeout(resolve, 61_000))
    const response = await client.post(path + '/turns', {
      headers: { ...headers, Accept: 'text/event-stream, application/json' },
      data: { text: '合成日常 ' + i, clientMessageId: randomUUID() },
    })
    expect(response.status()).toBe(200)
    expect(await response.text()).toContain('event:done')
  }
  await page.reload()
  await expect(page.locator('article.message')).toHaveCount(40)
  await page.getByRole('button', { name: '查看更早消息' }).click()
  await expect(page.locator('article.message')).toHaveCount(42)
  await expect(page.locator('article.message').first()).toContainText('合成日常 0')
  await page.getByRole('button', { name: '＋ 新对话' }).click()
  await page.getByRole('button', { name: '分页验收' }).click()
  await expect(page.getByRole('heading', { name: '分页验收' })).toBeVisible()

  // Pause the delivery after the real API has committed, then use the actual stop button.
  let release!: () => void
  let stored!: () => void
  let delivery!: Promise<void>
  const held = new Promise<void>(resolve => { release = resolve })
  const committed = new Promise<void>(resolve => { stored = resolve })
  await page.route('**/turns', async route => {
    const response = await route.fetch()
    expect(await response.text()).toContain('event:done')
    delivery = held.then(() => route.fulfill({ response }))
    stored()
    await delivery
  }, { times: 1 })
  await page.getByLabel('输入消息').fill('合成停止接收')
  await page.getByRole('button', { name: '发送', exact: true }).click()
  await committed
  try {
    await page.getByRole('button', { name: '停止接收回复' }).click()
    await expect(page.getByRole('alert')).toContainText('已停止接收')
  } finally { release() }
  // The abort notice precedes send()'s history sync. Drain the intercepted
  // request and verify the committed turn before starting another navigation.
  await delivery
  await expect(page.getByRole('button', { name: '停止接收回复' })).toHaveCount(0)
  await expect(page.locator('article.message.user').last()).toContainText('合成停止接收')
  await expect(page.locator('article.message').last()).toHaveClass(/assistant/)
  await page.reload()
  await expect(page.locator('article.message.user').last()).toContainText('合成停止接收')
  await expect(page.locator('article.message').last()).toHaveClass(/assistant/)
})
