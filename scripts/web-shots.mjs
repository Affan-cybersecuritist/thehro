// Screens branch only: screenshots of the web app for the pitch deck, printed as base64 in the job log.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
const base = 'http://localhost:8000/';
const shots = [];
const browser = await chromium.launch({ channel: 'chrome' });
async function clk(page, sel) {
  await page.evaluate((s) => { const els = [...document.querySelectorAll(s)]; (els.find((e) => e.offsetParent !== null) || els[0])?.click(); }, sel);
  await page.waitForTimeout(900);
}
async function snap(page, name) { const f = `/tmp/web-${name}.png`; await page.screenshot({ path: f }); shots.push([name, f]); }
async function run(name, viewport, scale) {
  const page = await browser.newPage({ viewport, deviceScaleFactor: scale });
  await page.goto(base); await page.waitForTimeout(1500);
  await snap(page, `${name}-welcome`);
  await clk(page, '[data-action="enter-demo"]');
  await snap(page, `${name}-tour`);
  await clk(page, '[data-tour="skip"]');
  await snap(page, `${name}-home`);
  await clk(page, '[data-action="scan"]');
  await clk(page, '[data-action="sample"][data-i="1"]');
  await clk(page, '[data-action="intent"][data-intent="pay"]');
  await snap(page, `${name}-amount`);
  await page.evaluate(() => document.querySelector('#amount-form')?.requestSubmit()); await page.waitForTimeout(1500);
  await snap(page, `${name}-hold`);
  await clk(page, '[data-action="helper-demo"]');
  await snap(page, `${name}-helper`);
  await page.evaluate(() => { const c = document.querySelector('#spoke'); if (c) { c.checked = true; c.dispatchEvent(new Event('change', { bubbles: true })); } }); await page.waitForTimeout(300);
  await clk(page, '#show-code'); await page.waitForTimeout(800);
  await snap(page, `${name}-code`);
  await page.screenshot({ path: `/tmp/web-${name}-codefull.png`, fullPage: true }); shots.push([`${name}-codefull`, `/tmp/web-${name}-codefull.png`]);
  await clk(page, '[data-action="open-hold"]');
  await page.evaluate(() => document.querySelector('[data-action="upi-open"]')?.click()); await page.waitForTimeout(800);
  await snap(page, `${name}-upipause`);
  await page.evaluate(() => document.querySelector('[data-nav="home"]')?.click()); await page.waitForTimeout(800);
  await snap(page, `${name}-home-after`);
  await page.close();
}
try { await run('phone', { width: 390, height: 844 }, 2); } catch (e) { console.log('phone run stopped:', e.message); }
await browser.close();
for (const [n, f] of shots) {
  console.log(`=====SHOT ${n}`);
  const b = readFileSync(f).toString('base64');
  for (let i = 0; i < b.length; i += 3000) console.log(b.slice(i, i + 3000));
  console.log(`=====END ${n}`);
}
