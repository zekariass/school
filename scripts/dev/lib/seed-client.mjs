// Shared by the development seeds (`seed-local.mjs`, `seed-demo.mjs`): a tiny API client that signs in with the
// one-time codes the local API prints in its log ("console SMS" lines) and caches one session per phone number.
// DEVELOPMENT ONLY: it refuses an API that is not on localhost.

import { createInterface } from 'node:readline/promises';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname } from 'node:path';

export const PLATFORM_ADMIN_LOCAL = '0900000001'; // application-local.yaml: school.bootstrap.admin.phone

/** Throws unless `url` is http(s) on localhost / 127.0.0.1 (any port). */
export function assertLocalApi(url) {
  if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(url)) {
    throw new Error(`Refusing to seed ${url}: only a local API is allowed.`);
  }
}

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));

/**
 * @param {{ api: string, log?: string, sessionFile?: string }} options api: base URL without a path; log: path of the API's
 *   log file. Without a log the client asks for each code on the terminal (fine for one sign-in, not for a whole demo).
 *   sessionFile: keeps the refresh tokens of the people it signed in (file mode 600) so that a second run does not ask for
 *   new codes: the API allows 5 codes per phone and 30 per address an hour.
 *   onSignInLimited: optional async function called when the API refuses a sign-in code because of those limits; when it returns
 *   true (it cleared the limits of the demo's own Redis index) the request is made again once.
 */
export function createClient({ api, log, sessionFile, onSignInLimited }) {
  assertLocalApi(api);
  const v1 = `${api.replace(/\/$/, '')}/api/v1`;
  const sessions = new Map(); // key (phone or "student:<code>") -> { accessToken, refreshToken, at }
  const fileKey = (who) => `${v1}|${who}`;
  if (sessionFile && existsSync(sessionFile)) {
    try {
      const saved = JSON.parse(readFileSync(sessionFile, 'utf8'));
      for (const [k, v] of Object.entries(saved)) if (k.startsWith(`${v1}|`)) sessions.set(k.slice(v1.length + 1), { ...v, at: 0 });
    } catch {
      // an unreadable file is only a cache: sign in again
    }
  }
  const remember = (who, value) => {
    sessions.set(who, value);
    if (!sessionFile || who.startsWith('student:')) return;
    let all = {};
    try {
      all = existsSync(sessionFile) ? JSON.parse(readFileSync(sessionFile, 'utf8')) : {};
    } catch {
      all = {};
    }
    all[fileKey(who)] = { refreshToken: value.refreshToken };
    mkdirSync(dirname(sessionFile), { recursive: true });
    writeFileSync(sessionFile, JSON.stringify(all), { mode: 0o600 });
    chmodSync(sessionFile, 0o600);
  };
  let meta;

  const smsLines = () => (log ? readFileSync(log, 'utf8').split('\n').filter((l) => l.includes('console SMS')) : []);

  /** Raw HTTP call; `token` is a bearer token or empty. Retries a 429 that is not a sign-in limit once. */
  async function raw(method, path, { token, body, headers, retry = true } = {}) {
    const res = await fetch(`${v1}${path}`, {
      method,
      headers: {
        ...(body !== undefined ? { 'Content-Type': 'application/json' } : {}),
        'Accept-Language': 'en',
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
        ...headers,
      },
      body: body === undefined ? undefined : typeof body === 'string' && headers?.['Content-Type'] ? body : JSON.stringify(body),
    });
    const type = res.headers.get('content-type') ?? '';
    let data;
    if (type.includes('json')) {
      const text = await res.text();
      data = text ? JSON.parse(text) : null;
    } else if (type.startsWith('text/')) {
      data = await res.text();
    } else {
      data = Buffer.from(await res.arrayBuffer());
    }
    if (res.status === 429 && retry && !path.startsWith('/auth/')) {
      const wait = Math.min(Number(res.headers.get('retry-after') ?? 5), 30);
      await sleep((wait + 1) * 1000);
      return raw(method, path, { token, body, headers, retry: false });
    }
    return { status: res.status, body: data, headers: res.headers };
  }

  async function getMeta() {
    meta ??= (await raw('GET', '/meta')).body;
    return meta;
  }

  async function otpCode(phone) {
    const before = smsLines().length;
    let r = await raw('POST', '/auth/otp/request', { body: { phone } });
    if (r.status === 429 && onSignInLimited && (await onSignInLimited())) r = await raw('POST', '/auth/otp/request', { body: { phone } });
    if (r.status === 429) {
      throw new Error('The API limits sign-in codes per phone number: wait a few minutes (or restart the API) and run again.');
    }
    if (r.status >= 300) throw new Error(`otp request for ${phone.slice(-3)} -> ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
    if (!log) {
      const rl = createInterface({ input: process.stdin, output: process.stdout });
      const code = (await rl.question(`Sign-in code for ...${phone.slice(-4)} (printed in the API log): `)).trim();
      rl.close();
      return code;
    }
    // The log masks the number, so the line is matched by the last digits it still shows.
    const tail = phone.slice(-3);
    for (let i = 0; i < 40; i++) {
      const fresh = smsLines().slice(before).filter((l) => l.includes(tail));
      const m = fresh.at(-1)?.match(/:\s(\d{4,8})\s/);
      if (m) return m[1];
      await sleep(400);
    }
    throw new Error(`No sign-in code appeared in ${log}`);
  }

  /** Access token of `who`: a phone number in E.164, or `student:<class code>`. Cached; refreshed before it ends. */
  async function token(who) {
    const s = sessions.get(who);
    if (s && Date.now() - s.at < 8 * 60_000) return s.accessToken;
    if (s?.refreshToken) {
      const r = await raw('POST', '/auth/refresh', { body: { refreshToken: s.refreshToken } });
      if (r.status === 200) {
        remember(who, { ...r.body, at: Date.now() });
        return r.body.accessToken;
      }
    }
    let r;
    if (who.startsWith('student:')) {
      r = await raw('POST', '/auth/login-code', { body: { code: who.slice('student:'.length) } });
    } else {
      r = await raw('POST', '/auth/otp/verify', { body: { phone: who, code: await otpCode(who) } });
    }
    if (r.status !== 200) throw new Error(`sign in ${who.startsWith('student:') ? 'student' : who.slice(-4)} -> ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
    remember(who, { ...r.body, at: Date.now() });
    return r.body.accessToken;
  }

  /** Call as `who` (null: anonymous). Returns { status, body, headers }; never throws on an HTTP status. */
  async function call(who, method, path, body, { idem = false, headers } = {}) {
    const h = { ...(idem ? { 'Idempotency-Key': crypto.randomUUID() } : {}), ...headers };
    let r = await raw(method, path, { token: who ? await token(who) : undefined, body, headers: h });
    if (r.status === 401 && who && !who.startsWith('student:')) {
      const s = sessions.get(who);
      if (s) s.at = 0;
      r = await raw(method, path, { token: await token(who), body, headers: h });
    }
    return r;
  }

  /** Like `call`, but throws on a status of 300 or more and returns the body. */
  async function ok(who, method, path, body, opts) {
    const r = await call(who, method, path, body, opts);
    if (r.status >= 300) {
      throw new Error(`${method} ${path} -> ${r.status} ${typeof r.body === 'string' ? r.body.slice(0, 300) : JSON.stringify(r.body).slice(0, 400)}`);
    }
    return r.body;
  }

  return { v1, raw, call, ok, token, getMeta, smsLines };
}
