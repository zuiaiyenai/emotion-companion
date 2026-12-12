import { fillRegistration } from './registration.mjs'
// One paid browser turn in the opt-in synthetic transport workflow.
import { chromium, expect } from '@playwright/test'
import { randomUUID } from 'node:crypto'
import { mkdir, writeFile } from 'node:fs/promises'

const browser = await chromium.launch({executablePath: process.env.BROWSER_PATH || undefined})
try {
  const page = await browser.newPage({baseURL: process.env.WEB_URL || 'http://127.0.0.1:5173'})
  await page.goto('/')
  await page.getByRole('button', {name:'没有账号，注册'}).click()
  await page.getByLabel('用户名').fill('transport_' + randomUUID().slice(0, 8))
  await fillRegistration(page)
  await page.getByRole('button', {name:'注册并登录'}).click()
  await expect(page.getByText('百炼真实模型', {exact:false})).toBeVisible()
  await page.getByLabel('输入消息').fill('等下要在小组面前发言，我有点紧张。能陪我用身边的感官做个回到当下的小练习吗？')
  await page.evaluate(() => {
    const clock = {start: 0, first: null, complete: null}
    window.transportTimes = clock
    document.addEventListener('submit', () => { clock.start = performance.now() }, {once:true, capture:true})
    const observer = new MutationObserver(() => {
      if (!clock.start) return
      for (const node of document.querySelectorAll('article.message.assistant p')) {
        if (node.getClientRects().length && node.textContent.trim() && node.textContent.trim() !== '正在整理回复…') {
          clock.first ??= performance.now() - clock.start
          if (!node.closest('[role="status"]')) {
            clock.complete = performance.now() - clock.start
            observer.disconnect()
          }
        }
      }
    })
    observer.observe(document.body, {childList:true, subtree:true, characterData:true})
  })
  await page.getByRole('button', {name:'发送', exact:true}).click()
  const reply = page.locator('article.message.assistant:not([role="status"])')
  await expect(reply).toHaveCount(1, {timeout:65000})
  await expect(reply.getByRole('link').first()).toHaveAttribute('href', /^https:\/\/(www\.who\.int|www\.nimh\.nih\.gov)\//)
  const body = await reply.locator('p').innerText()
  const timing = await page.evaluate(() => window.transportTimes)
  if (!(timing.first > 0 && timing.complete >= timing.first)) throw Error('Missing visible reply timing')
  await page.reload()
  await expect(reply.locator('p')).toHaveText(body)
  await mkdir('../.artifacts', {recursive:true})
  await writeFile('../.artifacts/browser-real.json', JSON.stringify({provider:'qwen', turns:1,
    visible_ms:timing.first, restored_complete_ms:timing.complete, refresh_matches:true}, null, 2))
} finally {
  await browser.close()
}
