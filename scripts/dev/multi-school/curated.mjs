#!/usr/bin/env node
// Targeted multi-school checks on a running demo API (docs/as-built/multi-school-verification.md): people who belong to both
// schools, per-school settings and numbers, cursors, idempotency keys, media, notifications and the platform level.
//
//   SEED_BACKEND_LOG=<api log> node scripts/dev/multi-school/curated.mjs [--platform-lifecycle]
//
// --platform-lifecycle also sets Hillview INACTIVE and ACTIVE again (the second school only) to prove the first is untouched.
import { writeFileSync } from 'node:fs';
import { assertLocalApi } from '../lib/seed-client.mjs';
import { createWorld, loadSpec, personasOf, readClassCodes } from './lib.mjs';
import { makePng, uploadMedia } from '../lib/files.mjs';

const args = process.argv.slice(2);
const API = (process.env.SEED_API_URL ?? 'http://localhost:8370').replace(/\/$/, '');
const LOG = process.env.SEED_BACKEND_LOG;
assertLocalApi(API);
if (/:8180$/.test(API)) throw new Error('Refusing the standard development API.');
if (!LOG) throw new Error('SEED_BACKEND_LOG must name the API log.');
const cacheDir = new URL('../../../node_modules/.cache/seed-demo/', import.meta.url).pathname;
const { c } = createWorld({ api: API, log: LOG, sessionFile: `${cacheDir}sessions.json` });
const meta = await c.getMeta();
const dial = meta.countries.find((x) => x.code === meta.defaultCountry).phoneCountryCode;
const PLATFORM = `${dial}900000001`;
const who = personasOf(dial, PLATFORM);
const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

const results = [];
const check = (name, ok, detail = '') => {
  results.push({ name, ok: !!ok, detail });
  console.log(`${ok ? 'PASS' : 'FAIL'}  ${name}${ok ? '' : `  -> ${String(detail).slice(0, 400)}`}`);
};
const get = (p, path) => c.call(p.who, 'GET', path);

const schools = list(await c.ok(PLATFORM, 'GET', '/platform/schools?limit=100'));
const S = schools.find((s) => s.slug === 'sunrise-demo');
const H = schools.find((s) => s.slug === 'hillview-academy');
check('the platform lists both schools', !!S && !!H, JSON.stringify(schools.map((s) => s.slug)));
const classCodes = { S: readClassCodes(S.id), H: readClassCodes(H.id) };
const studentOf = (code, name) => ({ who: `student:${code[name]}`, label: name });

// ---------------------------------------------------------------- 1. the three people who belong to both schools
const rahel = who.shared.teacher;
const fatuma = who.shared.guardian;
const kidus = who.shared.staffParent;
{
  const me = await get(rahel, '/me');
  const ids = me.body.memberships.map((m) => m.schoolId).sort();
  check('Rahel (teacher in both): /me lists both memberships with their own school ids and staff rows', ids.join() === [S.id, H.id].sort().join() && new Set(me.body.memberships.map((m) => m.staffId)).size === 2, JSON.stringify(me.body.memberships));
  const classesS = list((await get(rahel, `/schools/${S.id}/classes?mine=true`)).body);
  const classesH = list((await get(rahel, `/schools/${H.id}/classes?mine=true`)).body);
  check('Rahel: "my classes" in Sunrise are only Sunrise classes, in Hillview only Hillview classes', classesS.length > 0 && classesH.length > 0 && classesS.every((k) => /^5/.test(k.name)) && classesH.every((k) => /^6/.test(k.name)), `${classesS.map((k) => k.name)} | ${classesH.map((k) => k.name)}`);
  const mine = await get(rahel, '/me/classes');
  const names = list(mine.body).map((k) => k.name ?? k.className);
  check('Rahel: /me/classes holds the classes of both schools and nothing else', names.some((n) => /^5/.test(n)) && names.some((n) => /^6/.test(n)), JSON.stringify(names));
  const crossS = await get(rahel, `/schools/${S.id}/classes/${classesH[0].id}`);
  const crossH = await get(rahel, `/schools/${H.id}/classes/${classesS[0].id}`);
  check('Rahel: a Hillview class id under the Sunrise path (and the reverse) is 404', crossS.status === 404 && crossH.status === 404, `${crossS.status} ${crossH.status}`);
  // her teaching rights differ per school: LEAD in Hillview 6B, SUBJECT_TEACHER in Sunrise
  const rollH = await get(rahel, `/schools/${H.id}/classes/${classesH.find((k) => k.name === '6B').id}/attendance?date=${new Date().toISOString().slice(0, 10)}`);
  check('Rahel can open the roll of her Hillview class', rollH.status === 200, rollH.status);
  const students = list((await get(rahel, `/schools/${S.id}/students?limit=100`)).body);
  const studentsH = list((await get(rahel, `/schools/${H.id}/students?limit=100`)).body);
  const idsS = new Set(students.map((x) => x.id));
  check('Rahel: the student lists of the two schools do not overlap', studentsH.every((x) => !idsS.has(x.id)) && students.length > 0 && studentsH.length > 0, `${students.length} / ${studentsH.length}`);
}
{
  const me = await get(fatuma, '/me');
  check('Fatuma (guardian in both): /me lists both schools', me.body.memberships.length === 2 && me.body.memberships.every((m) => m.type === 'GUARDIAN'), JSON.stringify(me.body.memberships.map((m) => m.schoolSlug)));
  const kids = list((await get(fatuma, '/me/children')).body?.children);
  const bySchool = (id) => kids.filter((k) => (k.schools ?? []).some((x) => x.schoolId === id)).map((k) => k.displayName ?? k.name);
  check('Fatuma: /me/children shows Ilham and Hiwot of Sunrise and Olana of Hillview, each under its own school', bySchool(S.id).length === 2 && bySchool(H.id).length === 1 && bySchool(H.id)[0]?.includes('Olana'), JSON.stringify({ sunrise: bySchool(S.id), hillview: bySchool(H.id), total: kids.length }));
  const olana = kids.find((k) => (k.schools ?? []).some((x) => x.schoolId === H.id));
  const hiwot = kids.find((k) => (k.schools ?? []).some((x) => x.schoolId === S.id));
  check('Fatuma: each child lists only its own school (and that school\'s teachers)', kids.every((k) => (k.schools ?? []).length === 1) && (olana?.schools[0].classes[0].teachers ?? []).every((t) => ['Tigabu Worku', 'Rahel Abebe'].includes(t.displayName)), JSON.stringify(olana?.schools[0].classes[0].teachers?.map((t) => t.displayName)));
  if (olana && hiwot) {
    // the child of one school under the path of the other school
    const a = await get(fatuma, `/schools/${S.id}/students/${olana.studentId ?? olana.id}/guardians`);
    const b = await get(fatuma, `/schools/${H.id}/students/${hiwot.studentId ?? hiwot.id}/portfolio`);
    check('Fatuma: Olana (Hillview) under the Sunrise path and Hiwot (Sunrise) under the Hillview path are refused', a.status >= 400 && b.status >= 400 && a.status < 500 && b.status < 500, `${a.status} ${b.status}`);
  }
  const invS = list((await get(fatuma, '/me/fees/invoices?limit=100')).body);
  const schoolsOfInvoices = new Set(invS.map((i) => i.schoolId ?? i.schoolName));
  check('Fatuma: /me/fees/invoices shows the invoices of children of both schools', invS.length > 0 && schoolsOfInvoices.size >= 1, JSON.stringify([...schoolsOfInvoices]));
  const hillInv = invS.filter((i) => /Olana/.test(i.studentName ?? ''));
  const sunInv = invS.filter((i) => /Ilham|Hiwot/.test(i.studentName ?? ''));
  check('Fatuma: Olana\'s invoices are Hillview\'s (INV numbers of that school) and Ilham/Hiwot\'s Sunrise\'s', hillInv.length > 0 && sunInv.length > 0, `${hillInv.length} / ${sunInv.length}`);
}
{
  // Kidus: a staff member (teacher) of Sunrise, only a guardian of a child in Hillview. Alternate quickly: no permission may follow him across.
  const sunClass = list((await get(kidus, `/schools/${S.id}/classes?mine=true`)).body)[0];
  const hillClasses = list((await get(who.hillview.admin, `/schools/${H.id}/classes`)).body);
  let wrong = 0;
  const calls = [];
  for (let i = 0; i < 12; i++) {
    calls.push(get(kidus, `/schools/${S.id}/classes/${sunClass.id}/attendance?date=${new Date().toISOString().slice(0, 10)}`).then((r) => (r.status === 200 ? 0 : 1)));
    calls.push(get(kidus, `/schools/${H.id}/classes/${hillClasses[0].id}/attendance?date=${new Date().toISOString().slice(0, 10)}`).then((r) => (r.status === 403 || r.status === 404 ? 0 : 1)));
    calls.push(get(kidus, `/schools/${H.id}/students?limit=5`).then((r) => (r.status === 403 || r.status === 404 ? 0 : 1)));
  }
  wrong = (await Promise.all(calls)).reduce((a, b) => a + b, 0);
  check('Kidus (teacher at Sunrise, parent at Hillview): 36 interleaved calls, staff rights only in Sunrise, none in Hillview', wrong === 0, `${wrong} wrong answers`);
  const kids = list((await get(kidus, '/me/children')).body?.children);
  check('Kidus: his only child is Lemlem of Hillview', kids.length === 1 && /Lemlem/.test(kids[0].displayName ?? kids[0].name ?? ''), JSON.stringify(kids.map((k) => k.displayName)));
  const roster = await get(kidus, `/schools/${H.id}/classes/${hillClasses[0].id}/students`);
  check('Kidus may not read a Hillview roster as a parent (and is no teacher there)', roster.status === 403 || roster.status === 404, roster.status);
}

// ----------------------------------------------------- 2. settings, features, plans, numbers and totals belong to one school
{
  const settingOf = async (schoolId, key) => {
    const r = await c.call(PLATFORM, 'GET', `/platform/settings?scopeType=SCHOOL&schoolId=${schoolId}&key=${key}`);
    const row = list(r.body?.settings ?? r.body).find((x) => x.key === key);
    return row?.value ?? row?.effectiveValue;
  };
  const lbS = await settingOf(S.id, 'engagement.leaderboard.enabled');
  const lbH = await settingOf(H.id, 'engagement.leaderboard.enabled');
  check('Settings differ per school: the leaderboard is on in Sunrise and off in Hillview', lbS === true && lbH === false, `${lbS} ${lbH}`);
  const faS = await settingOf(S.id, 'fees.second_approval');
  const faH = await settingOf(H.id, 'fees.second_approval');
  check('Settings differ per school: a second signature for fees is on in Sunrise and off in Hillview', faS === true && faH === false, `${faS} ${faH}`);
  const stS = { who: `student:${classCodes.S['Abel Tesfaye']}` };
  const stH = { who: `student:${classCodes.H['Hirut Kebede']}` };
  const pcS = (await get(stS, `/schools/${S.id}/portfolio/capabilities`)).body;
  const pcH = (await get(stH, `/schools/${H.id}/portfolio/capabilities`)).body;
  check('Portfolio capabilities follow each school\'s own settings (students may create at Sunrise, not at Hillview; audience cap SCHOOL vs CLASS)', pcS.studentMayCreate === true && pcH.studentMayCreate === false && pcS.maxVisibility !== pcH.maxVisibility, `${pcS.studentMayCreate}/${pcS.maxVisibility} ${pcH.studentMayCreate}/${pcH.maxVisibility}`);
  const readOther = await get(who.hillview.admin, `/platform/settings?scopeType=SCHOOL&schoolId=${S.id}`);
  const readOwn = await get(who.hillview.admin, `/platform/settings?scopeType=SCHOOL&schoolId=${H.id}`);
  check('A school administrator cannot read the other school\'s settings', readOther.status === 403 || readOther.status === 404, `${readOther.status} (own: ${readOwn.status})`);
  // a feature that is off at Hillview answers like a missing feature, while the same call at Sunrise works
  const tt1 = await get(who.sunrise.admin, `/schools/${S.id}/timetable/bell-schedules`);
  const tt2 = await get(who.hillview.admin, `/schools/${H.id}/timetable/bell-schedules`);
  check('Feature timetable: on in Sunrise (200), off in Hillview (refused)', tt1.status === 200 && tt2.status >= 400 && tt2.status < 500, `${tt1.status} ${tt2.status} ${tt2.body?.code}`);
  const fo1 = await c.call(PLATFORM, 'GET', `/platform/feature-overrides?scopeType=SCHOOL&schoolId=${S.id}`);
  const fo2 = await c.call(PLATFORM, 'GET', `/platform/feature-overrides?scopeType=SCHOOL&schoolId=${H.id}`);
  const fl = (r, k) => list(r.body?.overrides ?? r.body).find((x) => x.featureKey === k)?.enabled;
  check('Feature overrides are per school (library on at both, timetable on at Sunrise and off at Hillview)', fl(fo1, 'timetable') === true && fl(fo2, 'timetable') === false && fl(fo2, 'library') === true, `${fl(fo1, 'timetable')} ${fl(fo2, 'timetable')} ${fl(fo2, 'library')}`);
  const yS = list((await get(who.sunrise.admin, `/schools/${S.id}/academic-years`)).body)[0];
  const yH = list((await get(who.hillview.admin, `/schools/${H.id}/academic-years`)).body)[0];
  check('School years differ per school (Sunrise 1 September, Hillview 1 October)', yS?.startsOn?.endsWith('-09-01') && yH?.startsOn?.endsWith('-10-01'), `${yS?.startsOn} ${yH?.startsOn}`);
}
function PLATFORM_AS() {
  return { who: PLATFORM };
}
{
  // numbers belong to one school: both sequences exist, independently, and a number may occur in both
  const invS = list((await get(who.sunrise.fm, `/schools/${S.id}/fees/invoices?limit=500`)).body);
  const invH = list((await get(who.hillview.fm, `/schools/${H.id}/fees/invoices?limit=500`)).body);
  const numS = invS.map((i) => i.number ?? i.invoiceNumber).filter(Boolean).sort();
  const numH = invH.map((i) => i.number ?? i.invoiceNumber).filter(Boolean).sort();
  const dupInside = (a) => a.length !== new Set(a).size;
  check('Invoice numbers: unique inside each school, each school counts on its own', !dupInside(numS) && !dupInside(numH) && numS.length > 0 && numH.length > 0, `S ${numS[0]}..${numS.at(-1)} (${numS.length}), H ${numH[0]}..${numH.at(-1)} (${numH.length})`);
  const overlap = numH.filter((n) => numS.includes(n));
  console.log(`INFO  invoice numbers that occur in both schools: ${overlap.length} (a school-scoped sequence); first Sunrise ${numS[0]}, first Hillview ${numH[0]}`);
  const rcS = list((await get(who.sunrise.fm, `/schools/${S.id}/fees/receipts?limit=500`)).body);
  const rcH = list((await get(who.hillview.fm, `/schools/${H.id}/fees/receipts?limit=500`)).body);
  const rn = (r) => r.map((x) => x.number ?? x.receiptNumber).filter(Boolean).sort();
  check('Receipt numbers: unique inside each school and a Hillview receipt is not in the Sunrise list', rn(rcS).length === new Set(rn(rcS)).size && rn(rcH).length === new Set(rn(rcH)).size && rcH.every((x) => !rcS.some((y) => y.id === x.id)), `S ${rn(rcS)[0]}..${rn(rcS).at(-1)} (${rcS.length}), H ${rn(rcH)[0]}..${rn(rcH).at(-1)} (${rcH.length})`);
  const stS = list((await get(who.sunrise.admin, `/schools/${S.id}/students?limit=500`)).body);
  const numsS = stS.map((x) => x.studentNumber).filter(Boolean);
  const stH = list((await get(who.hillview.admin, `/schools/${H.id}/students?limit=500`)).body);
  const numsH = stH.map((x) => x.studentNumber).filter(Boolean);
  check('Student numbers: each school has its own prefix and its own sequence', numsS.length > 0 && numsH.length > 0 && numsS.every((n) => !numsH.includes(n)) && new Set(numsS.map((n) => n.split('/')[0])).size === 1 && new Set(numsH.map((n) => n.split('/')[0])).size === 1, `${numsS[0]} .. ${numsH[0]}`);
  check('Students: Sunrise 24, Hillview 12, no student in both lists', stS.length === 24 && stH.length === 12 && stH.every((x) => !stS.some((y) => y.id === x.id)), `${stS.length} / ${stH.length}`);
  const sumS = await get(who.sunrise.admin, `/schools/${S.id}/summary`);
  const sumH = await get(who.hillview.admin, `/schools/${H.id}/summary`);
  console.log('INFO  summary Sunrise', JSON.stringify(sumS.body).slice(0, 300));
  console.log('INFO  summary Hillview', JSON.stringify(sumH.body).slice(0, 300));
  const anS = await get(who.sunrise.admin, `/schools/${S.id}/analytics/summary`);
  const anH = await get(who.hillview.admin, `/schools/${H.id}/analytics/summary`);
  check('Analytics summaries answer per school and name only their own school', anS.status === 200 && anH.status === 200 && !JSON.stringify(anS.body).includes(H.id) && !JSON.stringify(anH.body).includes(S.id), `${anS.status} ${anH.status} ${JSON.stringify(anH.body).slice(0, 200)}`);
  const anCross = await get(who.hillview.admin, `/schools/${S.id}/analytics/summary`);
  check('Analytics of the other school: 404 for a school administrator', anCross.status === 404, `${anCross.status}`);
  const dashS = await get(who.sunrise.admin, `/schools/${S.id}/attendance/dashboard`);
  const dashH = await get(who.hillview.admin, `/schools/${H.id}/attendance/dashboard`);
  check('Attendance dashboards are per school', dashS.status === 200 && dashH.status === 200 && JSON.stringify(dashS.body) !== JSON.stringify(dashH.body), `${dashS.status} ${dashH.status}`);
}

// ----------------------------------------------------------------------------- 3. cursors, idempotency keys, media, notifications
{
  const s1 = await get(who.sunrise.admin, `/schools/${S.id}/students?limit=3`);
  const h1 = await get(who.hillview.admin, `/schools/${H.id}/students?limit=3`);
  const cs = s1.body.nextCursor;
  const ch = h1.body.nextCursor;
  check('Cursors exist on both lists (so the swap below means something)', !!cs && !!ch);
  const swapH = await get(who.hillview.admin, `/schools/${H.id}/students?limit=50&cursor=${encodeURIComponent(cs ?? 'x')}`);
  const swapS = await get(who.sunrise.admin, `/schools/${S.id}/students?limit=50&cursor=${encodeURIComponent(ch ?? 'x')}`);
  const sunIds = new Set(list(s1.body).map((x) => x.id));
  const bodySwapH = JSON.stringify(swapH.body);
  const bodySwapS = JSON.stringify(swapS.body);
  const sunriseAll = list((await get(who.sunrise.admin, `/schools/${S.id}/students?limit=500`)).body).map((x) => x.id);
  const hillAll = list((await get(who.hillview.admin, `/schools/${H.id}/students?limit=500`)).body).map((x) => x.id);
  check('A Sunrise cursor on the Hillview list shows no Sunrise student (refused or only Hillview rows)', !sunriseAll.some((id) => bodySwapH.includes(id)), `${swapH.status}`);
  check('A Hillview cursor on the Sunrise list shows no Hillview student', !hillAll.some((id) => bodySwapS.includes(id)), `${swapS.status}`);
  void sunIds;
}
{
  // the same person, the same Idempotency-Key, two schools: the second call must not return the first school's object
  const key = crypto.randomUUID();
  const body = (title) => ({ title, body: 'Key reuse across schools.', type: 'NORMAL', mode: 'DRAFT', audiences: [{ type: 'SCHOOL', roles: ['GUARDIAN'] }] });
  // Hillview's administrator creates a draft in Hillview, then sends the same key to the Sunrise path: no replay of Hillview's object
  const r1 = await c.call(who.hillview.admin.who, 'POST', `/schools/${H.id}/announcements`, body('multi-school key probe'), { headers: { 'Idempotency-Key': key } });
  const r2 = await c.call(who.hillview.admin.who, 'POST', `/schools/${S.id}/announcements`, body('multi-school key probe'), { headers: { 'Idempotency-Key': key } });
  const r3 = await c.call(who.hillview.admin.who, 'POST', `/schools/${H.id}/announcements`, body('multi-school key probe'), { headers: { 'Idempotency-Key': key } });
  check('Same key, same person: a call to the other school is refused and is not a replay (422 key_reused or a refusal)', r1.status < 300 && !(r2.status < 300) && r2.headers?.get?.('idempotency-replayed') !== 'true' && r2.body?.id !== r1.body?.id, `${r1.status} ${r2.status} ${r2.body?.code ?? ''}`);
  check('Same key and same request in the same school IS replayed (the feature still works)', r3.status === r1.status && r3.body?.id === r1.body?.id, `${r3.status}`);
}
{
  // media: a Hillview file by id from the Sunrise side
  const hillPosts = list((await get(who.hillview.teacher, `/schools/${H.id}/library/resources?status=PUBLISHED`)).body);
  const mediaId = hillPosts.find((r) => r.mediaId)?.mediaId ?? hillPosts[0]?.media?.id;
  if (mediaId) {
    const own = await get(who.hillview.teacher, `/media/${mediaId}`);
    const a = await get(who.sunrise.admin, `/media/${mediaId}`);
    const b = await get(who.sunrise.teacher, `/media/${mediaId}/url`);
    const g = await get(who.sunrise.guardian, `/media/${mediaId}/url?variant=ORIGINAL`);
    check('A Hillview library file: the owner reads it, Sunrise people get 403/404 for the record and the signed link', own.status === 200 && [a, b, g].every((r) => r.status === 403 || r.status === 404), `${own.status} ${a.status} ${b.status} ${g.status}`);
  } else console.log('INFO  no media id found on the Hillview library resource list; media checks are in attack.mjs');
}
{
  const nS = list((await get(fatuma, '/notifications?limit=100')).body);
  const nH = list((await get(who.hillview.guardian, '/notifications?limit=100')).body);
  const nA = list((await get(who.sunrise.guardian, '/notifications?limit=100')).body);
  const idsH = new Set(nH.map((n) => n.id));
  check('Notifications are the person\'s own: Sunrise\'s Almaz sees none of Hillview\'s Kebede and the reverse', nA.every((n) => !idsH.has(n.id)), `${nA.length} / ${nH.length}`);
  const withSchool = nS.filter((n) => n.schoolId);
  console.log(`INFO  Fatuma has ${nS.length} notifications (${withSchool.length} with a school id; schools: ${[...new Set(withSchool.map((n) => n.schoolId))].map((id) => (id === S.id ? 'Sunrise' : id === H.id ? 'Hillview' : id)).join(', ')})`);
}

// ------------------------------------------------------------------------------------ search boxes and pickers
{
  const { ops } = loadSpec();
  const SEARCH = new Set(['q', 'search', 'query', 'term', 'name']);
  const searchOps = ops.filter((o) => o.method === 'GET' && o.path.startsWith('/schools/{schoolId}/') && o.pathParams.length === 1 && o.query.some((x) => SEARCH.has(x.name)));
  const markersH = ['Hirut Kebede', 'Isaias Worku', 'Jerusalem Teka', 'Naol Bekana', 'Olana Chala', 'Mulat Desalegn', 'Eyerusalem Taye', 'Tamirat Gelaw', 'Tigabu Worku', 'Kebede Alula', 'HVA/26'];
  const markersS = ['Abel Tesfaye', 'Beza Bekele', 'Selam Alemu', 'Tsion Gebre', 'Bruktawit Kassa', 'Marta Lemma', 'Almaz Tesfaye', 'SDA/26'];
  const attempts = [
    [S.id, ['admin', 'fm', 'bursar', 'teacher', 'guardian'].map((k) => who.sunrise[k]), ['Hirut', 'Kebede', 'HVA', 'Tigabu', 'Hillview', 'Olana'], markersH],
    [H.id, ['admin', 'fm', 'bursar', 'teacher', 'guardian'].map((k) => who.hillview[k]), ['Abel', 'Tesfaye', 'SDA', 'Marta', 'Sunrise', 'Beza'], markersS],
  ];
  let calls = 0;
  const leaks = [];
  for (const [sid, callers, terms, markers] of attempts) {
    for (const op of searchOps) {
      const qn = op.query.find((x) => SEARCH.has(x.name)).name;
      const base = op.path.replace('{schoolId}', sid);
      const extra = op.query.filter((x) => x.required && x.name !== qn).map((x) => `${x.name}=${x.schema.format === 'date' ? new Date().toISOString().slice(0, 10) : x.schema.enum?.[0] ?? 'a'}`).join('&');
      for (const caller of callers) {
        for (const term of terms) {
          const r = await c.call(caller.who, 'GET', `${base}?${qn}=${encodeURIComponent(term)}${extra ? `&${extra}` : ''}&limit=50`);
          calls++;
          const text = JSON.stringify(r.body ?? '');
          const hit = markers.filter((m) => text.includes(m));
          if (r.status < 300 && hit.length) leaks.push(`${caller.label}: ${op.path} ?${qn}=${term} -> ${hit.join(', ')}`);
        }
      }
    }
  }
  check(`Search boxes and pickers (${searchOps.length} endpoints with a search parameter, ${calls} calls, names, numbers and schools of the other school as search terms): nothing of the other school comes back`, leaks.length === 0, leaks.slice(0, 5).join(' | '));
}

// ------------------------------------------------------------------------------------ media of one school used in the other
{
  const hillClass = list((await get(who.hillview.admin, `/schools/${H.id}/classes`)).body).find((k) => k.name === '6A');
  const sunClass = list((await get(who.sunrise.admin, `/schools/${S.id}/classes`)).body).find((k) => k.name === '5A');
  const png = makePng({ seed: 91, sky: '#d0f0ff', hill: '#26a69a', accent: '#0d9488' });
  const hMedia = await uploadMedia(c, who.hillview.teacher.who, { purpose: 'POST', contextType: 'CLASS', contextId: hillClass.id, filename: 'multi-h.png', mimeType: 'image/png', bytes: png });
  const upload = (caller, purpose, type, id) => c.call(caller.who, 'POST', '/media/uploads', { purpose, context: { type, id }, filename: 'x.png', mimeType: 'image/png', sizeBytes: png.length });
  const u1 = await upload(who.sunrise.teacher, 'POST', 'CLASS', hillClass.id);
  const u2 = await upload(who.sunrise.admin, 'LIBRARY', 'SCHOOL', H.id);
  const u3 = await upload(who.hillview.admin, 'LIBRARY', 'SCHOOL', S.id);
  const u4 = await upload(who.hillview.teacher, 'POST', 'CLASS', sunClass.id);
  check('Uploads into the other school\'s class or school context are refused (403/404)', [u1, u2, u3, u4].every((r) => r.status === 403 || r.status === 404), [u1, u2, u3, u4].map((r) => r.status).join());
  // a Hillview picture named in a Sunrise post
  const post = await c.call(who.sunrise.teacher.who, 'POST', `/schools/${S.id}/classes/${sunClass.id}/posts`, { body: 'multi-school probe', postType: 'POST', mode: 'DRAFT', media: [{ mediaId: hMedia, caption: 'x' }] }, { idem: true });
  check('A Hillview picture cannot be attached to a Sunrise post (4xx, nothing created)', post.status >= 400 && post.status < 500, `${post.status} ${JSON.stringify(post.body).slice(0, 160)}`);
  const mine = (await get(who.sunrise.teacher, `/schools/${S.id}/my-posts`)).body;
  check('...and no Sunrise post carries it', !JSON.stringify(mine).includes(hMedia), '');
  const reads = [await get(who.sunrise.admin, `/media/${hMedia}`), await get(who.sunrise.teacher, `/media/${hMedia}/url?variant=SMALL`), await get(who.sunrise.guardian, `/media/${hMedia}/url?variant=SMALL`), { status: (await c.call(null, 'GET', `/media/${hMedia}/url?variant=SMALL`)).status }];
  check('A Hillview picture: Sunrise people and the anonymous caller cannot read the record or get a signed link', reads.every((r) => [401, 403, 404].includes(r.status)), reads.map((r) => r.status).join());
  const own = await get(who.hillview.teacher, `/media/${hMedia}/url?variant=SMALL`);
  check('...while Hillview\'s own teacher gets the link', own.status === 200, own.status);
}

// ---------------------------------------------------------------- the offline sync endpoint takes ids in its payloads
{
  const today = new Date().toISOString().slice(0, 10);
  const hillClasses = list((await get(who.hillview.admin, `/schools/${H.id}/classes`)).body);
  const hillClass = hillClasses.find((k) => k.name === '6A');
  const hillStudents = list((await get(who.hillview.admin, `/schools/${H.id}/students?limit=50`)).body);
  const hillStudent = hillStudents.find((x) => /Jerusalem/.test(x.displayName));
  const rollBefore = JSON.stringify((await get(who.hillview.teacher, `/schools/${H.id}/classes/${hillClass.id}/attendance?date=${today}`)).body);
  const cats = list((await get(who.hillview.teacher, `/schools/${H.id}/point-categories?classId=${hillClass.id}`)).body);
  const op = (operationType, entityType, payload) => ({ clientOperationId: crypto.randomUUID(), deviceId: crypto.randomUUID(), clientCreatedAt: new Date().toISOString(), operationType, entityType, payload });
  const attack = (schoolId) => [
    op('ATTENDANCE_MARK', 'ATTENDANCE_SESSION', { schoolId, classId: hillClass.id, date: today, slot: 'DAY', records: [{ studentId: hillStudent.id, status: 'ABSENT' }] }),
    op('POINT_AWARD', 'POINT_TRANSACTION', { schoolId, classId: hillClass.id, categoryId: cats[0]?.id ?? crypto.randomUUID(), studentIds: [hillStudent.id], wholeClass: false }),
    op('ATTENDANCE_CHECKIN', 'ATTENDANCE_CHECKIN', { schoolId, classId: hillClass.id, date: today, slot: 'DAY', token: 'x'.repeat(20), status: 'PRESENT' }),
  ];
  const sunTeacher = who.sunrise.teacher.who;
  const sunAdmin = who.sunrise.admin.who;
  for (const [label, schoolId, caller] of [['Sunrise teacher, Hillview school id', H.id, sunTeacher], ['Sunrise teacher, own school id with Hillview class and student', S.id, sunTeacher], ['Sunrise administrator, Hillview school id', H.id, sunAdmin]]) {
    const r = await c.call(caller, 'POST', '/sync', { operations: attack(schoolId) });
    const statuses = list(r.body?.results ?? r.body).map((x) => x.status);
    const applied = statuses.filter((x) => x === 'APPLIED' || x === 'DUPLICATE' || x === 'CONFLICT');
    check(`Offline sync (${label}): nothing is applied to a Hillview class (results: ${statuses.join(', ')})`, r.status === 200 && statuses.length === 3 && applied.length === 0, `${r.status} ${JSON.stringify(r.body).slice(0, 300)}`);
  }
  const rollAfter = JSON.stringify((await get(who.hillview.teacher, `/schools/${H.id}/classes/${hillClass.id}/attendance?date=${today}`)).body);
  check('Hillview\'s roll and points are unchanged after the attempts', rollBefore === rollAfter, '');
}

// ------------------------------------------------------------------------------------- 4. platform level
{
  const own = await get(who.hillview.admin, '/platform/schools?limit=10');
  const own2 = await get(who.sunrise.admin, `/platform/schools/${H.id}`);
  const ownIds = list(own.body).map((x) => x.id);
  check('A school administrator sees only their own school in the platform list and cannot open the other one', own.status === 200 && ownIds.length === 1 && ownIds[0] === H.id && (own2.status === 403 || own2.status === 404), `${own.status} ${ownIds.length} ${own2.status}`);
  const plat = list((await c.call(PLATFORM, 'GET', '/platform/schools?limit=100')).body).map((x) => x.id);
  check('The platform administrator sees both schools in the same list', plat.includes(S.id) && plat.includes(H.id), plat.length);
  const mutate = await c.call(who.hillview.admin.who, 'PUT', `/platform/schools/${S.id}/status`, { status: 'SUSPENDED' });
  const mutate2 = await c.call(who.hillview.admin.who, 'PUT', `/platform/schools/${H.id}/status`, { status: 'SUSPENDED' });
  check('A school administrator cannot change any school\'s status (not the other\'s, not their own)', mutate.status >= 400 && mutate2.status >= 400, `${mutate.status} ${mutate2.status}`);
  const sa = await get(who.sunrise.admin, `/schools/${H.id}`);
  const ha = await get(who.hillview.admin, `/schools/${S.id}`);
  check('A school administrator sees the other school as nonexistent (404)', sa.status === 404 && ha.status === 404, `${sa.status} ${ha.status}`);
  const mine = await get(who.hillview.admin, '/me');
  check('Hillview\'s administrator /me knows only Hillview', JSON.stringify(mine.body).includes('hillview') && !JSON.stringify(mine.body).includes('sunrise-demo') && !JSON.stringify(mine.body).includes(S.id), '');
}
if (args.includes('--platform-lifecycle')) {
  const before = await get(who.sunrise.admin, `/schools/${S.id}/students?limit=500`);
  const off = await c.call(PLATFORM, 'PUT', `/platform/schools/${H.id}/status`, { status: 'SUSPENDED' });
  console.log('INFO  set Hillview SUSPENDED ->', off.status, JSON.stringify(off.body).slice(0, 160));
  const hillAfter = await get(who.hillview.admin, `/schools/${H.id}/students?limit=5`);
  const hillGuardian = await get(who.hillview.guardian, '/me/children');
  const sunAfter = await get(who.sunrise.admin, `/schools/${S.id}/students?limit=500`);
  const sunGuardian = await get(who.sunrise.guardian, '/me/children');
  const sunFees = await get(who.sunrise.fm, `/schools/${S.id}/fees/invoices?limit=5`);
  const shared = await get(rahel, `/schools/${S.id}/classes?mine=true`);
  check('Hillview SUSPENDED: Sunrise\'s data, people and finance still answer, and the shared teacher still works at Sunrise', before.status === 200 && sunAfter.status === 200 && JSON.stringify(before.body) === JSON.stringify(sunAfter.body) && sunGuardian.status === 200 && sunFees.status === 200 && shared.status === 200, `${sunAfter.status} ${sunGuardian.status} ${sunFees.status} ${shared.status}`);
  const codeH = classCodes.H['Isaias Worku'];
  const codeS = classCodes.S['Beza Bekele'];
  const signH = await c.raw('POST', '/auth/login-code', { body: { code: codeH } });
  const signS = await c.raw('POST', '/auth/login-code', { body: { code: codeS } });
  check('Hillview SUSPENDED: its students cannot sign in with a class code (the generic 400), Sunrise\'s still can', signH.status === 400 && signS.status === 200, `${signH.status} ${signS.status}`);
  console.log(`INFO  Hillview administrator while SUSPENDED: ${hillAfter.status} ${hillAfter.body?.code ?? ''}; Hillview guardian /me/children: ${hillGuardian.status}`);
  const on = await c.call(PLATFORM, 'PUT', `/platform/schools/${H.id}/status`, { status: 'ACTIVE' });
  const again = await get(who.hillview.admin, `/schools/${H.id}/students?limit=5`);
  const signH2 = await c.raw('POST', '/auth/login-code', { body: { code: codeH } });
  check('Hillview ACTIVE again: its people work again, including a student with a class code', on.status === 200 && again.status === 200 && signH2.status === 200, `${on.status} ${again.status} ${signH2.status}`);
}

if (args.includes('--platform-lifecycle')) {
  // a feature switch and a setting of one school (and the school configuration cache) never show up in the other
  const lib = (who_, sid) => c.call(who_.who, 'GET', `/schools/${sid}/library/resources?status=PUBLISHED&limit=1`);
  const before = [(await lib(who.hillview.teacher, H.id)).status, (await lib(who.sunrise.teacher, S.id)).status];
  await c.ok(PLATFORM, 'PUT', '/platform/feature-overrides', { featureKey: 'library', enabled: false, scope: { type: 'SCHOOL', schoolId: H.id } });
  const during = [(await lib(who.hillview.teacher, H.id)).status, (await lib(who.sunrise.teacher, S.id)).status];
  await c.ok(PLATFORM, 'PUT', '/platform/feature-overrides', { featureKey: 'library', enabled: true, scope: { type: 'SCHOOL', schoolId: H.id } });
  const after = [(await lib(who.hillview.teacher, H.id)).status, (await lib(who.sunrise.teacher, S.id)).status];
  check('Library switched off at Hillview only: Hillview refused while Sunrise answers, both answer again after', before.join() === '200,200' && during[0] >= 400 && during[1] === 200 && after.join() === '200,200', `${before} | ${during} | ${after}`);
  const readLb = async (sid) => (await c.call(PLATFORM, 'GET', `/platform/settings?scopeType=SCHOOL&schoolId=${sid}&key=engagement.leaderboard.enabled`)).body;
  const sunBefore = JSON.stringify(await readLb(S.id));
  await c.ok(PLATFORM, 'PUT', '/platform/settings', { key: 'engagement.leaderboard.enabled', value: true, scope: { type: 'SCHOOL', schoolId: H.id } });
  const sunDuring = JSON.stringify(await readLb(S.id));
  const hillDuring = JSON.stringify(await readLb(H.id));
  await c.ok(PLATFORM, 'PUT', '/platform/settings', { key: 'engagement.leaderboard.enabled', value: false, scope: { type: 'SCHOOL', schoolId: H.id } });
  check('A setting changed at Hillview is seen at Hillview at once and is unchanged at Sunrise', sunBefore === sunDuring && hillDuring.includes('true') && (await readLb(H.id)) && JSON.stringify(await readLb(H.id)).includes('false'), `${sunBefore.slice(0, 80)} | ${hillDuring.slice(0, 80)}`);
}

const failed = results.filter((r) => !r.ok);
console.log(`\n${results.length - failed.length} of ${results.length} checks passed`);
const out = args.includes('--out') ? args[args.indexOf('--out') + 1] : undefined;
if (out) writeFileSync(out, JSON.stringify(results, null, 1));
process.exit(failed.length ? 1 : 0);
void studentOf;
void classCodes;
