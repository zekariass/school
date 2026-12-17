// A family pays a held lesson (or enrolment): "Pay now", the confirmation, the provider's page (simulated: nobody serves it, the walk
// plays the payer through the local-only control), the return page, then the lesson page.
// node pay.mjs <phone> <lessons|group-enrolments> <id> [phone|desktop] [light|dark]
import { person, look, end, closeBrowser, APP } from './lib.mjs';
import { createClient } from '../lib/seed-client.mjs';

const [phone, area, id, viewport = 'desktop', theme = 'light'] = process.argv.slice(2);
const p = await person(phone, { viewport, theme });
const { page } = p;
const c = createClient({ api: process.env.WALK_API ?? 'http://localhost:8395', log: process.env.WALK_API_LOG, sessionFile: process.env.WALK_SEED_SESSIONS });
let checkout = null;
await page.route((u) => !u.href.startsWith(APP) && /^https?:/.test(u.href), async (route) => {
  checkout = route.request().url();
  await route.fulfill({ status: 200, contentType: 'text/html', body: '<h1>Simulated provider page (the walk plays the payer)</h1>' });
});
const prefix = area === 'lessons' ? 'pay' : 'gpay';
await look(p, `${prefix}-1-held`, `/en/tutoring/${area}/${id}`);
await page.getByRole('button', { name: 'Pay now' }).click();
await page.waitForTimeout(600);
await look(p, `${prefix}-2-confirm-dialog`, null, { full: false });
await page.getByRole('button', { name: 'Continue' }).click();
await page.waitForTimeout(3500);
console.log('provider page requested:', checkout);
await look(p, `${prefix}-3-provider`, null, { full: false });
if (checkout) {
  const ref = checkout.split('/').pop().split('?')[0];
  const r = await c.call(phone, 'POST', `/dev/simulated-payments/${ref}/succeed`);
  console.log('simulated succeed ->', r.status);
}
await page.goto(`${APP}/en/payments/return`, { waitUntil: 'domcontentloaded' });
await page.waitForTimeout(3000);
const ret = await look(p, `${prefix}-4-return`);
console.log(ret.url, '\n', ret.text.slice(0, 900));
for (let i = 0; i < 5; i++) {
  await page.waitForTimeout(2500);
  if (/succe|paid|thank|confirmed/i.test(await page.locator('main').innerText())) break;
}
const done = await look(p, `${prefix}-5-after`);
console.log(done.url, '\n', done.text.slice(0, 900));
if (done.issues.length) console.log('ISSUES', done.issues);
await end(p);
await closeBrowser();
