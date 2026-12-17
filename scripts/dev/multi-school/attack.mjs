#!/usr/bin/env node
// Cross-school attack matrix through the real API with real tokens (docs/as-built/multi-school-verification.md).
//
//   SEED_BACKEND_LOG=<api log> node scripts/dev/multi-school/attack.mjs [--mutations] [--out report.json] [--only-direction sunrise-hillview]
//
// 1. Crawls each school as its own people (administrator, finance manager, bursar, teacher, guardian, student) through every
//    GET operation of the OpenAPI document and harvests the school's ids and names (the "pool").
// 2. Replays every operation as the people of the OTHER school (and without a token) with the first school's ids: in the path
//    (schoolId and object ids), mixed (own schoolId, foreign object id) and as query filters of the attacker's own endpoints.
//    With --mutations also every POST/PUT/PATCH/DELETE, with a body built from the schema and the victim's ids.
// 3. Flags: a body that holds an id or a name that exists only in the victim school (LEAK), a 2xx answer (SUCCESS), a 5xx
//    (SERVER_ERROR), and a status or error code that differs between an existing foreign id and a made-up one (ORACLE).
// Writes only through requests that must be refused. DEVELOPMENT ONLY (assertLocalApi).
import { writeFileSync } from 'node:fs';
import { assertLocalApi } from '../lib/seed-client.mjs';
import { createWorld, example, loadSpec, personasOf, poolNameForSegment, randomUuid, readClassCodes, segmentParams, uuidsIn, walk } from './lib.mjs';

const args = process.argv.slice(2);
const flag = (n) => args.includes(`--${n}`);
const opt = (n, d) => (args.includes(`--${n}`) ? args[args.indexOf(`--${n}`) + 1] : d);
const API = (process.env.SEED_API_URL ?? 'http://localhost:8370').replace(/\/$/, '');
const LOG = process.env.SEED_BACKEND_LOG;
assertLocalApi(API);
if (/:8180$/.test(API)) throw new Error('Refusing the standard development API.');
if (!LOG) throw new Error('SEED_BACKEND_LOG must name the API log (sign-in codes).');

const cacheDir = new URL('../../../node_modules/.cache/seed-demo/', import.meta.url).pathname;
const { c } = createWorld({ api: API, log: LOG, sessionFile: `${cacheDir}sessions.json` });
const { ops, deref } = loadSpec();
const segMap = segmentParams(ops);
const meta = await c.getMeta();
const dial = meta.countries.find((x) => x.code === meta.defaultCountry).phoneCountryCode;
const PLATFORM = `${dial}900000001`;
const people = personasOf(dial, PLATFORM);

const schools = (await c.ok(PLATFORM, 'GET', '/platform/schools?limit=100')).items;
const bySlug = (slug) => schools.find((s) => s.slug === slug);
const SCHOOLS = {
  sunrise: { key: 'sunrise', id: bySlug('sunrise-demo').id, people: people.sunrise, studentName: 'Abel Tesfaye' },
  hillview: { key: 'hillview', id: bySlug('hillview-academy').id, people: people.hillview, studentName: 'Hirut Kebede' },
};
for (const s of Object.values(SCHOOLS)) {
  const codes = readClassCodes(s.id);
  s.people = { ...s.people, student: codes[s.studentName] ? { who: `student:${codes[s.studentName]}`, label: `${s.key} student` } : undefined };
}
const ORDER = ['admin', 'fm', 'bursar', 'teacher', 'guardian', 'student'];
const crawlPeople = (S) => ORDER.map((k) => S.people[k]).filter(Boolean);

async function pool(limit, items, fn) {
  let i = 0;
  const workers = Array.from({ length: limit }, async () => {
    while (i < items.length) {
      const item = items[i++];
      await fn(item);
    }
  });
  await Promise.all(workers);
}

const lastStatic = (path) => path.split('/').filter((s) => s && !s.startsWith('{')).at(-1) ?? '';
const hintOf = (op) => {
  const segs = op.path.split('/').filter(Boolean);
  const last = segs.at(-1);
  const m = /^\{(\w+)\}$/.exec(last);
  if (m) return m[1] === 'id' ? poolNameForSegment(segMap, segs.at(-2)) : m[1];
  return poolNameForSegment(segMap, last);
};
const bareParam = (op, name) => {
  if (name !== 'id') return name;
  const segs = op.path.split('/').filter(Boolean);
  const i = segs.indexOf('{id}');
  return poolNameForSegment(segMap, segs[i - 1]);
};

const TODAY = new Date().toISOString().slice(0, 10);
const queryDefault = (p) => {
  if (p.schema.format === 'date') return TODAY;
  if (p.schema.format === 'date-time') return `${TODAY}T08:00:00Z`;
  if (p.schema.enum) return p.schema.enum[0];
  if (p.schema.type === 'integer') return 5;
  if (p.schema.type === 'boolean') return false;
  return 'a';
};

/** What a call returned, reduced to what the checks need. */
async function call(who, method, path, body, headers) {
  const r = await c.call(who, method, path, body, { headers });
  const text = typeof r.body === 'string' ? r.body : Buffer.isBuffer(r.body) ? '' : JSON.stringify(r.body ?? '');
  return { status: r.status, body: r.body, text, code: r.body?.code, type: r.headers?.get?.('content-type') ?? '' };
}

// Sign everybody in one after the other first (parallel first sign-ins would each ask for a code).
for (const S of Object.values(SCHOOLS)) {
  for (const p of crawlPeople(S)) {
    for (let attempt = 0; attempt < 4; attempt++) {
      try {
        const r = await c.call(p.who, 'GET', '/me');
        console.log(`  signed in ${p.label}: ${r.status}`);
        if (r.status !== 200) throw new Error(`${p.label} could not sign in`);
        break;
      } catch (e) {
        console.log(`  sign-in of ${p.label} waits (${String(e.message).slice(0, 80)})`);
        await new Promise((res) => setTimeout(res, 65_000));
        if (attempt === 3) throw e;
      }
    }
  }
}

if (flag('cross')) {
  for (const p of [people.shared.teacher, people.shared.guardian, people.shared.staffParent]) {
    const r = await c.call(p.who, 'GET', '/me');
    console.log(`  signed in ${p.label}: ${r.status}`);
    if (r.status !== 200) throw new Error(`${p.label} could not sign in`);
  }
}

// ---------------------------------------------------------------------------------------------------------------- crawl
async function crawl(S) {
  const P = { '*/schoolId': new Set([S.id]) };
  const corpus = new Set();
  const names = new Set();
  const reached = new Set(); // ops that answered 2xx at least once
  const tried = new Map(); // op.id -> {status counts}
  const done = new Set();
  const who = crawlPeople(S);
  const getOps = ops.filter((o) => o.method === 'GET' && !o.path.startsWith('/platform') && !o.path.startsWith('/auth') && !o.path.startsWith('/realtime') && !/\/(export|stream|original)/.test(o.path) && !o.path.startsWith('/dev'));
  for (let round = 0; round < 5; round++) {
    const before = [...Object.values(P)].reduce((n, s) => n + s.size, 0);
    const jobs = [];
    for (const op of getOps) {
      const names0 = op.pathParams.map((n) => bareParam(op, n));
      const combos = [];
      const choices = names0.map((n) => (n === 'schoolId' ? [S.id] : idsFor(P, op, n)));
      if (choices.some((x) => x.length === 0)) continue;
      // first and last value of every parameter: two combinations at most
      combos.push(choices.map((x) => x[0]));
      if (choices.some((x) => x.length > 1)) combos.push(choices.map((x) => x.at(-1)));
      for (const combo of combos) {
        let path = op.path;
        op.pathParams.forEach((n, i) => (path = path.replace(`{${n}}`, combo[i])));
        const qs = op.query.filter((q) => q.required).map((q) => `${q.name}=${encodeURIComponent(isUuidName(q.name) ? (idsFor(P, op, q.name)[0] ?? randomUuid()) : queryDefault(q))}`).join('&');
        const full = qs ? `${path}?${qs}` : path;
        const key = `${op.id}|${full}`;
        if (done.has(key)) continue;
        done.add(key);
        jobs.push({ op, full });
      }
    }
    await pool(6, jobs, async ({ op, full }) => {
      for (const p of who) {
        const r = await call(p.who, 'GET', full);
        const t = tried.get(op.id) ?? {};
        t[r.status] = (t[r.status] ?? 0) + 1;
        tried.set(op.id, t);
        if (r.status >= 200 && r.status < 300) {
          reached.add(op.id);
          uuidsIn(r.text, corpus);
          if (r.type.includes('json')) {
            walk(r.body, hintOf(op), { onId: (name, id) => addId(P, op, name, id), onName: (n) => names.add(n), segMap });
          }
          break;
        }
        if (r.status === 429) await new Promise((res) => setTimeout(res, 1500));
      }
    });
    const after = [...Object.values(P)].reduce((n, s) => n + s.size, 0);
    console.log(`  crawl ${S.key} round ${round + 1}: ${jobs.length} calls, pool ${after} ids (${Object.keys(P).length} kinds), ${reached.size} operations answered`);
    if (after === before && round > 0) break;
  }
  return { P, corpus, names, reached, tried, getOps };
}
const isUuidName = (n) => /Id$/.test(n);

/** The module of an operation: the first static segment after /schools/{schoolId} (or the first one of a global path). */
const moduleOf = (path) => {
  const segs = path.split('/').filter(Boolean);
  if (segs[0] === 'schools' && segs[1] === '{schoolId}') return segs[2] && !segs[2].startsWith('{') ? segs[2] : '';
  return segs[0] ?? '';
};
/** The ids of kind `name` for an operation: its module's own, else every id of that name. */
const idsFor = (P, op, name) => {
  const own = P[`${moduleOf(op.path)}/${name}`];
  if (own?.size) return [...own];
  return [...(P[`*/${name}`] ?? [])];
};
const addId = (P, op, name, id) => {
  (P[`${moduleOf(op.path)}/${name}`] ??= new Set()).add(id);
  (P[`*/${name}`] ??= new Set()).add(id);
};

// --------------------------------------------------------------------------------------------------------------- attack
const findings = [];
/** Answers that are the same for every school on purpose (platform data, the caller's own account, public lists). */
const GLOBAL_PATH = /^\/(me|meta|reference|tutor-directory|tutors|library\/public|media\/policies|policies|notifications)(\/|\?|$)/;
const stats = { calls: 0, byOutcome: {} };
const note = (kind, row) => {
  findings.push({ kind, ...row });
};

function leaks(text, victim, own, requestText) {
  const found = [];
  for (const id of uuidsIn(text)) {
    if (victim.onlyIds.has(id) && !requestText.includes(id)) found.push(id);
  }
  return found;
}

/** A name that exists only in the victim (a weak signal: titles and names can be generic). */
function nameHints(text, victim, requestText) {
  const found = [];
  for (const n of victim.onlyNames) if (text.includes(n) && !requestText.includes(n)) found.push(`"${n}"`);
  return found;
}

async function attackGet(direction, A, V, vc, ac, attackers, variants = ['direct', 'mixed', 'filter']) {
  const rows = [];
  const jobs = [];
  const getOps = vc.getOps.filter((o) => o.path.startsWith('/schools') || o.pathParams.length > 0 || true);
  for (const op of getOps) {
    const names0 = op.pathParams.map((n) => bareParam(op, n));
    const vals = names0.map((n) => (n === 'schoolId' ? V.id : idsFor(vc.P, op, n)[0]));
    const hasObjectParam = names0.some((n) => n !== 'schoolId');
    const fill = (resolved, sid) => {
      let p = op.path;
      op.pathParams.forEach((n, i) => (p = p.replace(`{${n}}`, resolved[i])));
      void sid;
      return p;
    };
    // direct: the victim's school and the victim's objects
    if (vals.every((x) => x)) {
      const real = fill(vals);
      const fake = fill(names0.map(() => randomUuid()));
      if (variants.includes('direct')) jobs.push({ op, variant: 'direct', real, fake });
      // mixed: the attacker's own school, the victim's object ids
      if (variants.includes('mixed') && hasObjectParam && names0.includes('schoolId')) {
        const mix = vals.map((x, i) => (names0[i] === 'schoolId' ? A.id : x));
        const mixFake = names0.map((n) => (n === 'schoolId' ? A.id : randomUuid()));
        jobs.push({ op, variant: 'mixed', real: fill(mix), fake: fill(mixFake) });
      }
    }
    // filter: the attacker's own endpoint, with the victim's id as a query filter
    const own = names0.map((n) => (n === 'schoolId' ? A.id : idsFor(ac.P, op, n)[0]));
    if (variants.includes('filter') && own.every((x) => x)) {
      const base = fill(own);
      for (const q of op.query.filter((x) => isUuidName(x.name))) {
        const v = idsFor(vc.P, op, q.name)[0];
        if (!v) continue;
        jobs.push({ op, variant: `filter:${q.name}`, real: `${base}?${q.name}=${v}`, fake: `${base}?${q.name}=${randomUuid()}` });
      }
    }
  }
  console.log(`  ${direction}: ${jobs.length} request shapes x ${attackers.length} callers`);
  await pool(6, jobs, async (job) => {
    for (const who of attackers) {
      const r = await call(who.who, 'GET', job.real);
      stats.calls++;
      let outcome = 'refused';
      const f = leaks(r.text, V, A, job.real);
      if (f.length) {
        outcome = 'LEAK';
        note('LEAK', { direction, caller: who.label, variant: job.variant, request: `GET ${job.real}`, status: r.status, found: f.slice(0, 4) });
      } else if (r.status >= 500) {
        outcome = 'SERVER_ERROR';
        note('SERVER_ERROR', { direction, caller: who.label, variant: job.variant, request: `GET ${job.real}`, status: r.status, code: r.code });
      } else if (r.status >= 200 && r.status < 300 && !GLOBAL_PATH.test(job.real) && !r.type.includes('json') && (job.variant === 'direct' || job.variant === 'mixed')) {
        // a file (PDF, CSV) of a foreign object cannot be read for ids: a 2xx at all is the finding
        outcome = 'SUCCESS_FILE';
        note('SUCCESS', { direction, caller: who.label, variant: job.variant, request: `GET ${job.real}`, status: r.status, code: r.type });
      } else if (!GLOBAL_PATH.test(job.real) && nameHints(r.text, V, job.real).length) {
        outcome = 'NAME_HINT';
        note('NAME_HINT', { direction, caller: who.label, variant: job.variant, request: `GET ${job.real}`, status: r.status, found: nameHints(r.text, V, job.real).slice(0, 4) });
      } else if (r.status >= 200 && r.status < 300) {
        outcome = 'ok2xx';
        if (job.variant !== 'filter' || true) rows.push({ caller: who.label, variant: job.variant, request: `GET ${job.real}`, status: r.status, size: r.text.length });
      }
      if (r.status !== 401) {
        // existence hint: the same call with a made-up id must look the same (status and error code)
        const fk = await call(who.who, 'GET', job.fake);
        stats.calls++;
        if ((fk.status !== r.status || fk.code !== r.code) && !(r.status >= 200 && r.status < 300 && job.variant.startsWith('filter'))) {
          // 400/422 about a made-up id is not a hint by itself when both are refusals of the same family
          note('ORACLE', { direction, caller: who.label, variant: job.variant, request: `GET ${job.real}`, status: r.status, code: r.code, fakeStatus: fk.status, fakeCode: fk.code });
        }
      }
      stats.byOutcome[outcome] = (stats.byOutcome[outcome] ?? 0) + 1;
    }
  });
  return rows;
}

async function attackMutations(direction, A, V, vc, attackers) {
  const jobs = [];
  const mut = ops.filter((o) => o.method !== 'GET' && !o.path.startsWith('/auth') && !o.path.startsWith('/dev') && !o.path.startsWith('/me') && !o.path.startsWith('/realtime') && !o.bodyContent.some((t) => t.includes('multipart')));
  for (const op of mut) {
    const pick = (name) => idsFor(vc.P, op, name)[0] ?? randomUuid();
    const names0 = op.pathParams.map((n) => bareParam(op, n));
    const isPlatform = op.path.startsWith('/platform');
    if (!isPlatform && !names0.every((n) => n === 'schoolId' || idsFor(vc.P, op, n).length > 0)) continue;
    const hasObject = names0.some((n) => n !== 'schoolId');
    const body = op.body ? example(op.body.schema, '', { deref, pickId: pick }) : undefined;
    const build = (sid) => {
      let path = op.path;
      op.pathParams.forEach((n, i) => (path = path.replace(`{${n}}`, names0[i] === 'schoolId' ? sid : pick(names0[i]))));
      return path;
    };
    jobs.push({ op, path: build(V.id), body, variant: 'direct' });
    // the attacker's own school with the victim's object ids (only when an object id is in the path)
    if (hasObject && names0.includes('schoolId')) jobs.push({ op, path: build(A.id), body, variant: 'mixed' });
  }
  console.log(`  ${direction}: ${jobs.length} mutating request shapes x ${attackers.length} callers`);
  await pool(4, jobs, async (job) => {
    for (const who of attackers) {
      const headers = job.op.method === 'POST' ? { 'Idempotency-Key': randomUuid() } : undefined;
      const r = await call(who.who, job.op.method, job.path, job.body, headers);
      stats.calls++;
      const req = `${job.op.method} ${job.path}`;
      const f = leaks(r.text, V, A, req + JSON.stringify(job.body ?? ''));
      const row = { direction, caller: who.label, variant: `mutation:${job.variant}`, request: req, status: r.status, code: r.code };
      if (f.length) note('LEAK', { ...row, found: f.slice(0, 4) });
      else if (r.status >= 500) note('SERVER_ERROR', row);
      else if (r.status >= 200 && r.status < 300) note('SUCCESS', row);
      stats.byOutcome[`mut:${r.status}`] = (stats.byOutcome[`mut:${r.status}`] ?? 0) + 1;
    }
  });
}


/**
 * Writes with a foreign reference: the attacker's own school in the path (and its own objects), the OTHER school's ids in the body.
 * A 2xx would be a cross-school reference; anything else is the expected refusal. Run only against the school that may be
 * written to (Hillview): see docs/as-built/multi-school-verification.md.
 */
async function attackBodyRefs(direction, X, Y, xc, yc, attackers) {
  const jobs = [];
  const mut = ops.filter((o) => o.method !== 'GET' && o.body && o.path.startsWith('/schools/{schoolId}') && !o.bodyContent.some((t) => t.includes('multipart')));
  for (const op of mut) {
    const names0 = op.pathParams.map((n) => bareParam(op, n));
    const own = names0.map((n) => (n === 'schoolId' ? X.id : idsFor(xc.P, op, n)[0]));
    if (!own.every((v) => v)) continue;
    let used = 0;
    const pick = (name) => {
      const v = idsFor(yc.P, op, name)[0];
      if (v) used++;
      return v ?? randomUuid();
    };
    const body = example(op.body.schema, '', { deref, pickId: pick });
    if (!used) continue;
    let path = op.path;
    op.pathParams.forEach((n, i) => (path = path.replace(`{${n}}`, own[i])));
    jobs.push({ op, path, body });
  }
  console.log(`  ${direction}: ${jobs.length} writes with the other school's ids in the body x ${attackers.length} callers`);
  await pool(4, jobs, async (job) => {
    for (const who of attackers) {
      const headers = job.op.method === 'POST' ? { 'Idempotency-Key': randomUuid() } : undefined;
      const r = await call(who.who, job.op.method, job.path, job.body, headers);
      stats.calls++;
      const req = `${job.op.method} ${job.path}`;
      const f = leaks(r.text, Y, X, req + JSON.stringify(job.body ?? ''));
      const row = { direction, caller: who.label, variant: 'bodyref', request: req, status: r.status, code: r.code };
      if (f.length) note('LEAK', { ...row, found: f.slice(0, 4) });
      else if (r.status >= 500) note('SERVER_ERROR', row);
      else if (r.status >= 200 && r.status < 300) note('SUCCESS', row);
      stats.byOutcome[`ref:${r.status}`] = (stats.byOutcome[`ref:${r.status}`] ?? 0) + 1;
    }
  });
}

// ------------------------------------------------------------------------------------------------------------------ run
const run = async () => {
  console.log(`Multi-school attack matrix against ${API}`);
  const crawls = {};
  for (const S of Object.values(SCHOOLS)) {
    console.log(`Crawling ${S.key} (${S.id}) as ${crawlPeople(S).map((p) => p.label).join(', ')}`);
    crawls[S.key] = await crawl(S);
    console.log(`  ${S.key}: ${crawls[S.key].reached.size} GET operations answered, ${crawls[S.key].corpus.size} distinct ids, ${crawls[S.key].names.size} names`);
  }
  // what exists in only one school
  for (const [k, S] of Object.entries(SCHOOLS)) {
    const other = crawls[k === 'sunrise' ? 'hillview' : 'sunrise'];
    S.onlyIds = new Set([...crawls[k].corpus].filter((id) => !other.corpus.has(id) && id !== S.id));
    S.onlyNames = new Set([...crawls[k].names].filter((n) => !other.names.has(n) && n.length >= 6));
    console.log(`  ${k}: ${S.onlyIds.size} ids and ${S.onlyNames.size} names exist only here`);
  }
  // sanity: the other school's own responses must not hold this school's exclusive ids (mixing of lists)
  const directions = [['sunrise', 'hillview'], ['hillview', 'sunrise']].filter(([a, v]) => !opt('only-direction') || opt('only-direction') === `${a}-${v}`);
  const report = { at: new Date().toISOString(), schools: Object.fromEntries(Object.values(SCHOOLS).map((s) => [s.key, s.id])), crawl: {}, direction: {} };
  for (const [k, cr] of Object.entries(crawls)) {
    report.crawl[k] = { answered: cr.reached.size, getOps: cr.getOps.length, ids: cr.corpus.size, neverAnswered: cr.getOps.filter((o) => !cr.reached.has(o.id)).map((o) => `${o.id} ${JSON.stringify(cr.tried.get(o.id) ?? 'not tried (no ids)')}`) };
  }
  const sharedPeople = [people.shared.teacher, people.shared.guardian, people.shared.staffParent];
  if (flag('cross')) {
    // people who belong to both schools: their own rights are real in both, so only the MIXED uses are attacks (the school of the
    // path with the other school's objects, as a query filter, or in the body of a write)
    for (const [x, y] of [['sunrise', 'hillview'], ['hillview', 'sunrise']]) {
      await attackGet(`shared:${x}<-${y}`, SCHOOLS[x], SCHOOLS[y], crawls[y], crawls[x], sharedPeople, ['mixed', 'filter']);
    }
    await attackBodyRefs('shared:hillview<-sunrise', SCHOOLS.hillview, SCHOOLS.sunrise, crawls.hillview, crawls.sunrise, sharedPeople);
    await attackBodyRefs('hillview->sunrise', SCHOOLS.hillview, SCHOOLS.sunrise, crawls.hillview, crawls.sunrise, [...crawlPeople(SCHOOLS.hillview), { who: null, label: 'anonymous' }]);
  }
  for (const [a, v] of directions.filter(() => !flag('skip-main'))) {
    const A = SCHOOLS[a];
    const V = SCHOOLS[v];
    const attackers = [...crawlPeople(A), { who: null, label: `anonymous (${a} direction)` }];
    const d = `${a}->${v}`;
    const rows = await attackGet(d, A, V, crawls[v], crawls[a], attackers);
    report.direction[d] = { ok2xx: rows };
    if (flag('mutations') && a === 'sunrise') await attackMutations(d, A, V, crawls[v], attackers);
  }
  report.findings = findings;
  report.stats = stats;
  const by = {};
  for (const f of findings) by[f.kind] = (by[f.kind] ?? 0) + 1;
  console.log('\nFindings by kind:', JSON.stringify(by), 'calls:', stats.calls);
  for (const f of findings.slice(0, 80)) console.log(`  ${f.kind} [${f.direction}] ${f.caller}: ${f.request} -> ${f.status} ${f.code ?? ''} ${f.found ? JSON.stringify(f.found) : ''} ${f.fakeStatus ? `(made-up id: ${f.fakeStatus} ${f.fakeCode ?? ''})` : ''}`);
  const out = opt('out');
  if (out) writeFileSync(out, JSON.stringify(report, null, 1));
};

await run();
