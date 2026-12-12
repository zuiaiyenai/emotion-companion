import { expect } from '@playwright/test'
import { randomUUID } from 'node:crypto'

export async function fillRegistration(page, password = 'Aa1' + randomUUID().replaceAll('-', '')) {
  await page.getByLabel('密码', { exact: true }).fill(password)
  await page.getByLabel('确认密码', { exact: true }).fill(password)
  const question = page.locator('#captcha-question')
  await expect(question).toHaveText(/^\d+ \+ \d+ = \?$/)
  const [left, right] = (await question.innerText()).match(/\d+/g).map(Number)
  await page.getByLabel('验证码', { exact: true }).fill(String(left + right))
}
