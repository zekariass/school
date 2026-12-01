// Configuration, the target guard and the load profiles. Everything the scripts need from the environment is read here.
//
//   BASE_URL                       API root, default http://localhost:8214
//   LOADTEST_ALLOW_HOST            REQUIRED: must equal the host of BASE_URL (a typo in BASE_URL must not hit another system)
//   LOADTEST_CONFIRM_NOT_PRODUCTION=yes   REQUIRED for any host that is not loopback
//   FIXTURE                        absolute path of the fixture written by seed/seed.sh
//   LOADTEST_PROFILE               smoke (default), pilot or x10: the rates below
//   FORWARD_SECRET                 the API's SCHOOL_WEB_FORWARDED_IP_SECRET, so that every virtual user signs in from its own
//                                  client address (see docs/ops/Load_Testing.md; without it all of them share one rate-limit bucket)

export const BASE_URL = (__ENV.BASE_URL || 'http://localhost:8214').replace(/\/+$/, '');
export const API = BASE_URL + '/api/v1';

function hostOf(url) {
  const m = /^https?:\/\/(\[[^\]]+\]|[^/:?#]+)/i.exec(url);
  return m ? m[1].replace(/^\[|\]$/g, '') : '';
}

/** Throws (so k6 aborts before the first request) unless the target is one this run was explicitly allowed to load. */
export function guardTarget() {
  const host = hostOf(BASE_URL);
  const allowed = __ENV.LOADTEST_ALLOW_HOST || '';
  if (!host || allowed !== host) {
    throw new Error(`refusing to run: LOADTEST_ALLOW_HOST ('${allowed}') must equal the host of BASE_URL ('${host}')`);
  }
  if (/(prod|production|live|prd)/i.test(host)) {
    throw new Error(`refusing to run: '${host}' looks like production`);
  }
  if (!/^(localhost|127\.0\.0\.1|::1)$/.test(host) && __ENV.LOADTEST_CONFIRM_NOT_PRODUCTION !== 'yes') {
    throw new Error(`refusing to run: '${host}' is not loopback; set LOADTEST_CONFIRM_NOT_PRODUCTION=yes if it is a staging or disposable system`);
  }
}

export const PROFILE = __ENV.LOADTEST_PROFILE || 'smoke';

/**
 * Iterations per second of every flow, by profile. One iteration is one user doing one thing (see docs/ops/Load_Testing.md for
 * how the pilot figures were derived from the assumed tenant; they are proposals to be corrected with real pilot telemetry).
 * x10 is ten times the pilot rate. smoke only proves the scripts and finds gross problems; it is not a capacity figure.
 */
const RATES = {
  smoke: { feedRead: 3, feedPost: 0.3, msgRead: 2, msgSend: 0.5, roll: 0.5, sync: 0.5, inbox: 1.5, signIn: 0.5, studentSignIn: 0.3 },
  pilot: { feedRead: 10, feedPost: 0.3, msgRead: 5, msgSend: 1, roll: 1, sync: 1.5, inbox: 4, signIn: 2, studentSignIn: 2 },
  x10: { feedRead: 100, feedPost: 3, msgRead: 50, msgSend: 10, roll: 10, sync: 15, inbox: 40, signIn: 20, studentSignIn: 20 },
};
const DURATIONS = {
  smoke: { ramp: '10s', hold: '40s' },
  pilot: { ramp: '1m', hold: '5m' },
  x10: { ramp: '2m', hold: '5m' },
};

if (!RATES[PROFILE]) {
  throw new Error(`unknown LOADTEST_PROFILE '${PROFILE}' (smoke, pilot, x10)`);
}
// LOADTEST_RATE_SCALE multiplies every rate (0.5 = half the profile) and LOADTEST_RAMP / LOADTEST_HOLD (k6 durations, e.g. 30s, 2m)
// replace the profile's phases: a way to fit a run to the machine without editing the table.
const SCALE = Number(__ENV.LOADTEST_RATE_SCALE || 1);
export const RATE = Object.fromEntries(Object.entries(RATES[PROFILE]).map(([k, v]) => [k, v * SCALE]));

/**
 * An open-model scenario: `rate` iterations per second (ramped up, held, ramped down) of the exported function `exec`. k6 wants
 * whole numbers per time unit, so the rate is given per minute.
 */
export function openScenario(exec, rate, extra = {}) {
  const d = { ramp: __ENV.LOADTEST_RAMP || DURATIONS[PROFILE].ramp, hold: __ENV.LOADTEST_HOLD || DURATIONS[PROFILE].hold };
  const perMinute = Math.max(1, Math.round(rate * 60));
  return Object.assign(
    {
      executor: 'ramping-arrival-rate',
      exec,
      startRate: 0,
      timeUnit: '1m',
      preAllocatedVUs: Math.max(5, Math.ceil(rate * 2)),
      maxVUs: Math.max(20, Math.ceil(rate * 12)),
      stages: [
        { target: perMinute, duration: d.ramp },
        { target: perMinute, duration: d.hold },
        { target: 0, duration: '10s' },
      ],
      gracefulStop: '30s',
    },
    extra,
  );
}

/**
 * Proposed budgets (docs/ops/Load_Testing.md explains them). A check failing is a wrong answer, not a slow one, so the check rate
 * is held to 99.5 % for every run. Latency budgets are per operation tag (`op`), measured at the API (no mobile network in them).
 */
export const BUDGETS = {
  feed_list: 'p(95)<400',
  feed_read: 'p(95)<300',
  feed_react: 'p(95)<400',
  feed_post: 'p(95)<800',
  msg_list: 'p(95)<400',
  msg_read: 'p(95)<400',
  msg_send: 'p(95)<600',
  roll_read: 'p(95)<500',
  roll_write: 'p(95)<1000',
  sync_batch: 'p(95)<2500',
  inbox: 'p(95)<400',
  signin: 'p(95)<1500',
  me: 'p(95)<300',
};

export function thresholds(ops) {
  const t = {
    checks: ['rate>0.995'],
    http_req_failed: ['rate<0.005'],
  };
  for (const op of ops) {
    t[`http_req_duration{op:${op}}`] = [BUDGETS[op]];
  }
  return t;
}
