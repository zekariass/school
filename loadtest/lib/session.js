import http from 'k6/http';
import { check } from 'k6';
import { API } from './env.js';
import { clientIp } from './util.js';

// One session per virtual user (each VU is its own JS runtime, so module state is per VU). Access tokens live 15 minutes; the
// session signs in again after 12 and whenever the API answers 401.
const state = { token: null, email: null, expiresAt: 0 };

/**
 * `ip`: a client address to present instead of the VU's own (set per call by the sign-in flows and by setup, where every
 * sign-in must come from a different address). `setup`: tag every request `op:setup` so that the preparation work stays out of
 * the latency budgets of the flows.
 */
export const ctx = { ip: null, setup: false };

const FORWARD_SECRET = __ENV.FORWARD_SECRET || '';

export function baseHeaders(extra) {
  const h = { 'Content-Type': 'application/json', Accept: 'application/json' };
  if (FORWARD_SECRET) {
    h['X-School-Web-Secret'] = FORWARD_SECRET;
    h['X-School-Client-Ip'] = ctx.ip || clientIp();
  }
  return Object.assign(h, extra || {});
}

function tag(op) {
  return ctx.setup ? 'setup' : op;
}

function remember(res, who) {
  const ok = check(res, {
    'sign-in answered 200 with a bearer access token': (r) => r.status === 200 && !!r.json('accessToken') && r.json('tokenType') === 'Bearer',
  });
  if (!ok) return false;
  state.token = res.json('accessToken');
  state.expiresAt = Date.now() + 12 * 60 * 1000;
  state.email = who;
  return true;
}

/** Password sign-in (staff and guardians of the seeded tenant). Returns true on success. */
export function signInWithPassword(email, password) {
  const res = http.post(`${API}/auth/password`, JSON.stringify({ identifier: email, password }), {
    headers: baseHeaders(),
    tags: { op: tag('signin') },
  });
  return remember(res, email);
}

/** Student sign-in with a class-sheet text code. */
export function signInWithCode(code) {
  const res = http.post(`${API}/auth/login-code`, JSON.stringify({ code }), { headers: baseHeaders(), tags: { op: tag('signin') } });
  return remember(res, 'student:' + code.slice(0, 2));
}

/** Makes sure this VU is signed in as `email` (a different email than before signs in again). */
export function ensurePasswordSession(email, password) {
  if (state.token && state.email === email && Date.now() < state.expiresAt) return true;
  return signInWithPassword(email, password);
}

export function signOutLocally() {
  state.token = null;
  state.email = null;
}

/** An authenticated request. `op` tags it for the per-operation thresholds. */
export function call(method, path, body, op, extraHeaders, expected) {
  const headers = baseHeaders(Object.assign({ Authorization: `Bearer ${state.token}` }, extraHeaders));
  const params = { headers, tags: { op: tag(op) } };
  // statuses that are the right answer for this call (a refusal the flow provokes on purpose) and so are not "failed requests"
  if (expected) params.responseCallback = expected;
  const payload = body === undefined || body === null ? null : JSON.stringify(body);
  const res = http.request(method, `${API}${path}`, payload, params);
  if (res.status === 401) {
    // an expired or revoked token: the next iteration signs in again
    state.token = null;
  }
  return res;
}

/** The parsed JSON body or null (never throws: a wrong answer is a failed check, not a crashed iteration). */
export function jsonOf(res) {
  try {
    return res.json();
  } catch (e) {
    return null;
  }
}
