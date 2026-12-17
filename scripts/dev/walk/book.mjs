// Fatuma books a lesson with Tinsae in the browser: profile, slot, confirm, family notice, hold, simulated payment, return.
import { person, look, controls, end, closeBrowser, APP } from './lib.mjs';

const viewport = process.argv[2] ?? 'desktop';
const tutorId = process.argv[3];
const p = await person('+251911120025', { viewport });
const { page } = p;
const say = (t) => console.log(`\n== ${t}`);

say('profile');
let r = await look(p, 'book-1-profile', `/en/tutor-directory/${tutorId}`);
console.log(r.text.slice(0, 600));
// first free day chip with times
const times = page.getByRole('button', { name: /^\d\d:\d\d (AM|PM)$/ });
await times.first().waitFor({ timeout: 15000 }).catch(() => {});
console.log('slot buttons:', await times.count());
await times.first().click();
await look(p, 'book-2-slot-chosen');
await page.getByRole('button', { name: /^Continue/ }).click();
await page.waitForURL(/tutoring\/book/, { timeout: 15000 }).catch(() => {});
r = await look(p, 'book-3-confirm');
console.log(r.url, '\n', r.text.slice(0, 1500));
console.log((await controls(page)).join('\n'));
if (r.issues.length) console.log('ISSUES', r.issues);
await page.getByRole('radio').first().check();
await page.getByRole('button', { name: /^Next/ }).click();
await page.waitForTimeout(1500);
r = await look(p, 'book-4-after-next');
console.log(r.url, '\n', r.text.slice(0, 2500));
console.log((await controls(page)).slice(5).join('\n'));
if (r.issues.length) console.log('ISSUES', r.issues);
const accept = page.getByRole('button', { name: 'I have read this and accept' });
if (await accept.count()) {
  await accept.click();
  await page.waitForTimeout(1200);
  await page.getByRole('button', { name: /^Next/ }).click();
  await page.waitForTimeout(2500);
}
r = await look(p, 'book-5-hold');
console.log(r.url, '\n', r.text.slice(0, 2500));
console.log((await controls(page)).slice(5).join('\n'));
if (r.issues.length) console.log('ISSUES', r.issues);
await end(p);
await closeBrowser();
