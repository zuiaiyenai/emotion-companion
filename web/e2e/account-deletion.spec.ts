import { expect, test } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { fillRegistration } from './registration.mjs'

test('账号注销需要密码和二次确认，退出所有已登录会话', async ({ page, browser }, info) => {
  await page.setViewportSize({ width: 390, height: 844 })
  const username = '注销验收_' + randomUUID().slice(0, 8)
  const password = 'Aa1' + randomUUID().replaceAll('-', '')
  await page.goto('/')
  await page.getByRole('button', { name: '没有账号，注册' }).click()
  await page.getByLabel('用户名').fill(username)
  await fillRegistration(page, password)
  await page.getByRole('button', { name: '注册并登录' }).click()
  await page.getByRole('button', { name: '隐私说明' }).click()

  const otherDevice = await browser.newContext({ baseURL: info.project.use.baseURL })
  try {
    const csrf = await (await otherDevice.request.get('/api/auth/csrf')).json()
    const login = await otherDevice.request.post('/api/auth/login', {
      headers: { [csrf.headerName]: csrf.token }, form: { username, password },
    })
    expect(login.status()).toBe(204)

    await page.getByRole('button', { name: '开始注销' }).click()
    const confirm = page.getByRole('button', { name: '确认注销账号', exact: true })
    await expect(confirm).toBeDisabled()
    const creation = page.getByRole('form', { name: '确认注销账号' })
    await creation.getByLabel('输入「注销账号」确认').fill('注销账号')
    await creation.getByLabel('当前密码').fill('wrong123')
    await confirm.click()
    await expect(creation.getByRole('alert')).toHaveText('当前密码不正确。')
    await expect(creation.getByLabel('当前密码')).toHaveValue('')
    expect((await otherDevice.request.get('/api/auth/me')).status()).toBe(200)
    await page.screenshot({ path: info.outputPath('注销二次确认.png'), mask: [page.locator('.account span')] })
    await creation.getByLabel('当前密码').fill(password)
    const request = page.waitForResponse(result => result.url().endsWith('/api/auth/delete-account'))
    await confirm.click()
    expect((await request).status()).toBe(204)
    await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
    expect((await otherDevice.request.get('/api/auth/me')).status()).toBe(401)
    await page.reload()
    await expect(page.getByRole('button', { name: '登录', exact: true })).toBeVisible()
    await page.screenshot({ path: info.outputPath('注销后返回登录.png') })
  } finally {
    await otherDevice.close()
  }
})
