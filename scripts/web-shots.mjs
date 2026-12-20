// Screens branch only: screenshots of the web app for the pitch deck, printed as base64 in the job log.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
const base = 'http://localhost:8000/';
const shots = [];
const browser = await chromium.launch({ channel: 'chrome' });
async function snap(page, name) { const f = `/tmp/web-${name}.png`; await page.screenshot({ path: f }); shots.push([name, f]); }
async function run(name, viewport, scale) {
  const page = await browser.newPage({ viewport, deviceScaleFactor: scale });
  await page.goto(base); await page.waitForTimeout(1500);
  await snap(page, `${name}-welcome`);
  await page.click('[data-action="enter-demo"]'); await page.waitForTimeout(1200);
  await snap(page, `${name}-tour`);
  const skip = await page.$('[data-tour="skip"]'); if (skip) { await skip.click(); await page.waitForTimeout(600); }
  await snap(page, `${name}-home`);
  await page.click('[data-action="scan"]'); await page.waitForTimeout(600);
  await page.click('[data-action="sample"][data-i="1"]'); await page.waitForTimeout(600);
  const pay = await page.$('[data-action="intent"][data-intent="pay"]'); if (pay) { await pay.click(); await page.waitForTimeout(600); }
  await snap(page, `${name}-amount`);
  await page.evaluate(() => document.querySelector('#amount-form')?.requestSubmit()); await page.waitForTimeout(1500);
  await snap(page, `${name}-hold`);
  await page.evaluate(() => document.querySelector('[data-action="upi-open"]')?.click()); await page.waitForTimeout(800);
  await snap(page, `${name}-upipause`);
  await page.evaluate(() => document.querySelector('[data-nav="home"]')?.click()); await page.waitForTimeout(800);
  await snap(page, `${name}-home-after`);
  await page.close();
}
await run('phone', { width: 390, height: 844 }, 2);
await run('laptop', { width: 1366, height: 820 }, 1);
await browser.close();
for (const [n, f] of shots) {
  console.log(`=====SHOT ${n}`);
  const b = readFileSync(f).toString('base64');
  for (let i = 0; i < b.length; i += 3000) console.log(b.slice(i, i + 3000));
  console.log(`=====END ${n}`);
}
