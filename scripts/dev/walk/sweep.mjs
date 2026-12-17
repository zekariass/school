// Read-only sweep of the marketplace pages: every page of the set at the viewports/themes/languages asked for, with screenshots,
// overflow, console errors and failed requests recorded (out/records.jsonl). Ids come from the API (the demo seed's data).
// node sweep.mjs <set> [variants]   variants: comma list of viewport-theme-locale (default: phone-light-en,desktop-light-en)
import { person, look, end, closeBrowser } from './lib.mjs';
import { createClient } from '../lib/seed-client.mjs';

const c = createClient({ api: process.env.WALK_API ?? 'http://localhost:8395', log: process.env.WALK_API_LOG, sessionFile: process.env.WALK_SEED_SESSIONS });
const ph = (n) => `+2519111${20000 + n}`;
const get = async (n, path) => (await c.ok(ph(n), 'GET', path));
const first = (r) => (Array.isArray(r) ? r : r.items ?? [])[0];

const [set, variantArg] = process.argv.slice(2);
const variants = (variantArg ?? 'phone-light-en,desktop-light-en').split(',').map((v) => v.split('-'));

const dagim = (await get(41, '/tutors/me')).tutorId;
const tinsae = (await get(42, '/tutors/me')).tutorId;
const cls = first(await get(22, '/tutoring/group-classes'));
const enrol = first(await get(22, '/tutoring/group-enrolments?scope=UPCOMING'));
const almazUp = first(await get(21, '/tutoring/bookings?scope=UPCOMING'));
const almazPast = first(await get(21, '/tutoring/bookings?scope=PAST'));
const haile = first(await get(24, '/tutoring/bookings?scope=PAST'));
const muluHome = first(await get(23, '/tutoring/home-requests'));
const hailreq = (await get(24, '/tutoring/home-requests')).items?.[0];
const section = cls?.weeklyTimes?.[0];

const SETS = {
  family: [
    [21, 'directory', '/tutor-directory'],
    [21, 'profile-dagim-reviews', `/tutor-directory/${dagim}`],
    [21, 'saved', '/tutoring/saved'],
    [21, 'children', '/tutoring/children'],
    [21, 'lessons-upcoming', '/tutoring/lessons'],
    [21, 'lesson-upcoming', `/tutoring/lessons/${almazUp?.id}`],
    [21, 'lesson-completed-reviewed', `/tutoring/lessons/${almazPast?.id}`],
    [21, 'lesson-receipt', `/tutoring/lessons/${almazPast?.id}/receipt`],
    [24, 'lesson-completed-to-review', `/tutoring/lessons/${haile?.id}`],
    [21, 'group-classes', '/tutoring/group-classes'],
    [21, 'group-class', `/tutoring/group-classes/${cls?.id}`],
    [22, 'group-enrolments', '/tutoring/group-enrolments'],
    [22, 'group-enrolment', `/tutoring/group-enrolments/${enrol?.id}`],
    [23, 'home-requests', '/tutoring/home-requests'],
    [23, 'home-request-accepted', `/tutoring/home-requests/${muluHome?.id}`],
    [24, 'home-request-waiting', `/tutoring/home-requests/${hailreq?.id}`],
  ],
  tutor: [
    [41, 'tutor-hub', '/tutor'],
    [41, 'tutor-lessons', '/tutor/lessons'],
    [41, 'tutor-group-classes', '/tutor/group-classes'],
    [41, 'tutor-group-section', `/tutor/group-sections/${section?.id}`],
    [41, 'tutor-home-requests', '/tutor/home-requests'],
    [41, 'tutor-reviews', '/tutor/reviews'],
    [42, 'tutor-trial-hub', '/tutor'],
  ],
  console: [
    [1, 'console-marketplace', '/platform/marketplace'],
    [1, 'console-settings', '/platform/marketplace/settings'],
    [1, 'console-subscriptions', '/platform/marketplace/subscriptions'],
    [1, 'console-payouts', '/platform/marketplace/payouts'],
    [1, 'console-classes', '/platform/marketplace/classes'],
    [1, 'console-reports', '/platform/marketplace/reports'],
    [1, 'console-bookings', '/platform/tutoring/bookings'],
    [1, 'console-refunds', '/platform/tutoring/refunds'],
    [1, 'console-groups', '/platform/tutoring/groups'],
    [1, 'console-group-disputes', '/platform/tutoring/group-disputes'],
    [1, 'console-tutors', '/platform/tutors'],
  ],
};
const pages = SETS[set];
if (!pages) throw new Error(`sets: ${Object.keys(SETS).join(', ')}`);

for (const [viewport, theme, locale] of variants) {
  let current = null;
  let p = null;
  for (const [n, name, path] of pages) {
    const phone = n === 1 ? '+251900000001' : ph(n);
    if (current !== phone) {
      if (p) await end(p);
      p = await person(phone, { viewport, theme, locale });
      current = phone;
    }
    if (path.includes('undefined')) {
      console.log(`SKIP ${name}: no data for ${path}`);
      continue;
    }
    const r = await look(p, name, `/${locale}${path}`);
    console.log(`${r.overflowX ? 'OVERFLOW ' : ''}${r.issues.length ? 'ISSUES ' : ''}${viewport}-${theme}-${locale} ${name} ${r.url}${r.issues.length ? ' ' + JSON.stringify(r.issues.map((i) => i.text)) : ''}`);
  }
  if (p) await end(p);
}
await closeBrowser();
