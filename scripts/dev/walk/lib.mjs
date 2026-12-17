// Tools of the marketplace browser walk (docs/as-built/e2e-marketplace.md): a real headless Chromium (Playwright), a sign-in with the
// one-time code read from the API log, and a page recorder (screenshot, horizontal overflow, console errors, failed requests).
// DEVELOPMENT ONLY: it refuses every address that is not on localhost.
import { chromium } from 'playwright';
import { execFileSync } from 'node:child_process';
import { existsSync, mkdirSync, readFileSync, statSync, writeFileSync, appendFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';

const HERE = dirname(fileURLToPath(import.meta.url));
export const APP = process.env.WALK_APP ?? 'http://localhost:3395';
export const API_LOG = process.env.WALK_API_LOG;
export const OUT = process.env.WALK_OUT ?? join(HERE, 'out');
if (!/^http:\/\/localhost:\d+$/.test(APP)) throw new Error('the walk only runs against localhost');
const STATE = join(OUT, 'state');
mkdirSync(STATE, { recursive: true });

export const VIEWPORTS = { phone: { width: 390, height: 844 }, desktop: { width: 1440, height: 900 } };
const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

let browserPromise;
export const browser = () => (browserPromise ??= chromium.launch());
export async function closeBrowser() {
  if (browserPromise) await (await browserPromise).close();
  browserPromise = undefined;
}

const smsLines = () => (API_LOG ? readFileSync(API_LOG, 'utf8').split('\n').filter((l) => l.includes('console SMS')) : []);

/** Signs in with the phone: asks the web for a code, reads it from the API log, verifies; the cookies stay in the context. */
async function signIn(ctx, phone) {
  const before = smsLines().length;
  const headers = { origin: APP, 'content-type': 'application/json' };
  let asked = await ctx.request.post(`${APP}/api/auth/otp/request`, { data: { phone }, headers });
  if (asked.status() === 429 && process.env.WALK_REDIS_INDEX && Number(process.env.WALK_REDIS_INDEX) > 0) {
    // the API allows 30 sign-in codes per address an hour: clear the limits of the walk's own Redis index (never index 0) and ask again
    execFileSync('docker', ['exec', process.env.WALK_REDIS_CONTAINER ?? 'school-redis-1', 'redis-cli', '-n', String(Number(process.env.WALK_REDIS_INDEX)), 'flushdb'], { stdio: 'ignore' });
    asked = await ctx.request.post(`${APP}/api/auth/otp/request`, { data: { phone }, headers });
  }
  if (!asked.ok()) throw new Error(`otp request ${phone}: ${asked.status()} ${(await asked.text()).slice(0, 200)}`);
  const tail = phone.slice(-3);
  for (let i = 0; i < 40; i++) {
    const line = smsLines().slice(before).filter((l) => l.includes(tail)).at(-1);
    const m = line?.match(/:\s(\d{4,8})\s/);
    if (m) {
      const ok = await ctx.request.post(`${APP}/api/auth/otp/verify`, { data: { phone, code: m[1] }, headers });
      if (!ok.ok()) throw new Error(`otp verify ${phone}: ${ok.status()} ${(await ok.text()).slice(0, 200)}`);
      return;
    }
    await sleep(300);
  }
  throw new Error(`no code for ${phone} in the API log`);
}

/**
 * A person in a browser: { page, ctx, phone, issues }. `viewport`: 'phone' | 'desktop'; `theme`: 'light' | 'dark'. The sign-in
 * is kept per phone number (cookies in out/state) and reused while it works.
 */
export async function person(phone, { viewport = 'desktop', theme = 'light', locale = 'en' } = {}) {
  const b = await browser();
  const file = join(STATE, `${phone.replace(/\D/g, '')}.json`);
  const make = async (storageState) => b.newContext({ viewport: VIEWPORTS[viewport], colorScheme: theme, locale: locale === 'am' ? 'am-ET' : 'en-US', deviceScaleFactor: 1, ...(storageState ? { storageState } : {}) });
  let ctx = await make(existsSync(file) && Date.now() - statSync(file).mtimeMs < 6 * 3600_000 ? file : undefined);
  let page = await ctx.newPage();
  const probe = await page.request.get(`${APP}/api/bff/api/v1/me`).catch(() => null);
  if (!probe || probe.status() !== 200) {
    await ctx.close();
    ctx = await make();
    await signIn(ctx, phone);
    page = await ctx.newPage();
  }
  writeFileSync(file, JSON.stringify(await ctx.storageState()));
  const issues = [];
  page.on('pageerror', (e) => issues.push({ kind: 'pageerror', text: String(e.message ?? e).slice(0, 300) }));
  page.on('console', (m) => {
    if (m.type() === 'error') issues.push({ kind: 'console', text: m.text().slice(0, 300) });
  });
  page.on('requestfailed', (r) => {
    if (!/_next\/|favicon|\.woff/.test(r.url())) issues.push({ kind: 'requestfailed', text: `${r.method()} ${r.url().replace(APP, '')} ${r.failure()?.errorText}` });
  });
  page.on('response', (r) => {
    if (r.status() >= 400 && /\/api\//.test(r.url())) issues.push({ kind: 'http', text: `${r.status()} ${r.request().method()} ${r.url().replace(APP, '').slice(0, 160)}` });
  });
  return { page, ctx, phone, issues, viewport, theme, locale };
}

const slug = (s) => s.replace(/[^a-z0-9]+/gi, '-').replace(/^-|-$/g, '').toLowerCase().slice(0, 70);

/**
 * Goes to a path (or looks at the current page when `path` is null), waits for it to settle, and records it: screenshot, overflow,
 * issues since the last call. Returns { text, overflow, issues, file }.
 */
export async function look(p, name, path = null, { full = true, wait = 900 } = {}) {
  const { page } = p;
  if (path) await page.goto(`${APP}${path}`, { waitUntil: 'domcontentloaded' });
  await page.waitForLoadState('networkidle', { timeout: 15000 }).catch(() => {});
  await page.waitForFunction(() => !document.querySelector('[aria-busy=true], [role=status]') || /Loading|…/.test(document.querySelector('[role=status]')?.textContent ?? '') === false, null, { timeout: 25000 }).catch(() => {});
  await sleep(wait);
  const overflow = await page.evaluate(() => ({ scrollW: document.documentElement.scrollWidth, clientW: document.documentElement.clientWidth }));
  const dir = join(OUT, 'shots', p.phone.replace(/\D/g, '').slice(-4));
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${slug(name)}-${p.viewport}-${p.theme}-${p.locale}.png`);
  await page.screenshot({ path: file, fullPage: full }).catch(() => {});
  const text = await page.evaluate(() => (document.querySelector('main') ?? document.body).innerText.replace(/\n{2,}/g, '\n'));
  const issues = p.issues.splice(0);
  const rec = { name, url: page.url().replace(APP, ''), viewport: p.viewport, theme: p.theme, locale: p.locale, overflowX: overflow.scrollW > overflow.clientW + 1, issues, file: file.replace(OUT + '/', '') };
  appendFileSync(join(OUT, 'records.jsonl'), JSON.stringify(rec) + '\n');
  return { ...rec, text };
}

/** The visible buttons and links of the page (for choosing what to click). */
export async function controls(page, within = 'main') {
  return page.evaluate((sel) => {
    const root = document.querySelector(sel) ?? document.body;
    const vis = (e) => !!(e.offsetWidth || e.offsetHeight);
    return [...root.querySelectorAll('button, a[href], [role=tab], [role=radio], input, select, textarea')].filter(vis).map((e) => {
      const label = e.getAttribute('aria-label') || e.innerText?.trim().replace(/\s+/g, ' ').slice(0, 60) || e.getAttribute('placeholder') || e.name || '';
      return `${e.tagName.toLowerCase()}${e.getAttribute('role') ? `[${e.getAttribute('role')}]` : ''}${e.type ? `:${e.type}` : ''} "${label}"${e.href ? ` -> ${e.getAttribute('href')}` : ''}${e.disabled ? ' (disabled)' : ''}`;
    });
  }, within);
}

export async function end(p) {
  await p.ctx.close();
}
