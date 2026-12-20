// Scratch branch only: renders the pitch deck preview to PNGs, printed as base64 in the job log.
import { chromium } from 'playwright';
import { readFileSync } from 'node:fs';
const browser = await chromium.launch({ channel: 'chrome' });
const page = await browser.newPage({ viewport: { width: 1920, height: 1080 }, javaScriptEnabled: false });
await page.route('**/*', (r) => { const u = r.request().url(); (u.startsWith('http://localhost:8001/') || u.startsWith('https://fonts.googleapis.com/') || u.startsWith('https://fonts.gstatic.com/')) ? r.continue() : r.abort('aborted'); });
await page.goto('http://localhost:8001/index.html'); await page.waitForTimeout(2500);
const ids = await page.$$eval('body > section', (s) => s.map((x) => x.id));
for (const id of ids) {
  const el = await page.$(`#${id}`); await el.scrollIntoViewIfNeeded(); await page.waitForTimeout(250);
  const f = `/tmp/deck-${id}.png`; await el.screenshot({ path: f, animations: 'disabled' });
  console.log(`=====SHOT ${id}`); const b = readFileSync(f).toString('base64');
  for (let i = 0; i < b.length; i += 3000) console.log(b.slice(i, i + 3000));
  console.log(`=====END ${id}`);
}
await browser.close();
