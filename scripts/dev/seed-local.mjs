#!/usr/bin/env node
// Seeds a local database with one demo school, so every role can be tried on web and phone.
//
//   npm run seed:local                          # asks you for the sign-in code
//   SEED_BACKEND_LOG=/path/to/backend.log npm run seed:local   # reads the code from the API's log
//
// Needs the API from `npm run dev -- --filter=school-backend` (profile "local"). It signs in as the
// bootstrap platform administrator ("Dev Admin") and only uses the public API, so it creates what a
// school would create by hand: school, year, grade, subjects, staff, two classes, students,
// guardians. Run it again and it reports the existing school and changes nothing.
// DEVELOPMENT ONLY: it refuses an API that is not on localhost.

import { createInterface } from 'node:readline/promises';
import { readFileSync } from 'node:fs';

const API = (process.env.SEED_API_URL ?? 'http://localhost:8180').replace(/\/$/, '');
const LOG = process.env.SEED_BACKEND_LOG;
const SLUG = process.env.SEED_SCHOOL_SLUG ?? 'demo-school-seed';
const ADMIN_PHONE_LOCAL = '0900000001'; // application-local.yaml: school.bootstrap.admin.phone

if (!/^https?:\/\/(localhost|127\.0\.0\.1)(:\d+)?$/.test(API)) {
  console.error(`Refusing to seed ${API}: only a local API is allowed.`);
  process.exit(1);
}

const v1 = `${API}/api/v1`;
let token = '';
let creating = false;

async function call(method, path, body, { auth = true, allow = [] } = {}) {
  const res = await fetch(`${v1}${path}`, {
    method,
    headers: {
      'Content-Type': 'application/json',
      ...(auth && token ? { Authorization: `Bearer ${token}` } : {}),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  const json = text ? JSON.parse(text) : null;
  if (res.status === 429 && path.startsWith('/auth/')) {
    throw new Error('The API limits sign-in codes per phone number: wait a few minutes (or restart the API) and run again.');
  }
  if (!res.ok && !allow.includes(res.status)) {
    throw new Error(`${method} ${path} -> ${res.status} ${text.slice(0, 300)}`);
  }
  return { status: res.status, body: json };
}

function logCodes() {
  if (!LOG) return [];
  return readFileSync(LOG, 'utf8')
    .split('\n')
    .filter((l) => l.includes('console SMS'));
}

async function signInAsAdmin() {
  const before = logCodes().length;
  await call('POST', '/auth/otp/request', { phone: ADMIN_PHONE_LOCAL }, { auth: false });
  let code;
  if (LOG) {
    for (let i = 0; i < 20 && !code; i++) {
      const lines = logCodes();
      if (lines.length > before) code = lines.at(-1).match(/:\s(\d{4,8})\s/)?.[1];
      else await new Promise((r) => setTimeout(r, 500));
    }
    if (!code) throw new Error(`No sign-in code appeared in ${LOG}`);
  } else {
    const rl = createInterface({ input: process.stdin, output: process.stdout });
    code = (await rl.question('Sign-in code for Dev Admin (printed in the API log): ')).trim();
    rl.close();
  }
  const meta = (await call('GET', '/meta', undefined, { auth: false })).body;
  const phone = `${meta.countries.find((c) => c.code === meta.defaultCountry).phoneCountryCode}${ADMIN_PHONE_LOCAL.slice(1)}`;
  const res = await call('POST', '/auth/otp/verify', { phone, code }, { auth: false });
  token = res.body.accessToken;
  return meta;
}

const FIRST_NAMES = ['Abel', 'Beza', 'Chala', 'Dawit', 'Eden', 'Fikru', 'Genet', 'Hana', 'Ilham', 'Jemal', 'Kalkidan', 'Liya'];
const FAMILY_NAMES = ['Tesfaye', 'Bekele', 'Girma', 'Haile', 'Desta', 'Mulugeta', 'Wolde', 'Alemu'];

async function main() {
  const meta = await signInAsAdmin();
  const country = meta.countries.find((c) => c.code === meta.defaultCountry);
  const dial = country.phoneCountryCode;
  const phone = (n) => `${dial}9111${String(n).padStart(5, '0')}`;

  // Already there?
  const existing = (await call('GET', `/platform/schools?q=${encodeURIComponent(SLUG)}`)).body?.items?.find((s) => s.slug === SLUG);
  if (existing) {
    console.log(`School "${SLUG}" already exists (${existing.id}). Nothing changed.`);
    printSummary(existing.slug, phone);
    return;
  }

  creating = true;
  const school = (await call('POST', '/platform/schools', { name: 'Demo School', slug: SLUG, countryCode: country.code, schoolType: 'PRIMARY' })).body;
  const sid = school.id;
  await call('PUT', `/platform/schools/${sid}/status`, { status: 'ACTIVE' });

  const year = new Date().getUTCFullYear();
  const academicYear = (await call('POST', `/schools/${sid}/academic-years`, { name: `${year}/${year + 1}`, startsOn: `${year}-09-01`, endsOn: `${year + 1}-06-30`, status: 'ACTIVE', makeCurrent: true })).body;
  const grade = (await call('POST', `/schools/${sid}/grade-levels`, { name: 'Grade 5', code: 'G5' })).body;
  const subjects = [];
  for (const [name, code, color] of [['Mathematics', 'MATH', '#2563eb'], ['English', 'ENG', '#16a34a'], ['Science', 'SCI', '#f59e0b']]) {
    subjects.push((await call('POST', `/schools/${sid}/subjects`, { name, code, color })).body);
  }

  const staff = {};
  for (const [key, n, givenName, familyName, staffType, adminRole] of [
    ['admin', 1, 'Selam', 'Admin', 'ADMINISTRATOR', 'SCHOOL_ADMIN'],
    ['lead', 2, 'Tigist', 'Lead', 'TEACHER', undefined],
    ['second', 3, 'Yonas', 'Second', 'TEACHER', undefined],
  ]) {
    staff[key] = (await call('POST', `/schools/${sid}/staff`, { givenName, familyName, staffType, adminRole, phone: phone(n), country: country.code })).body;
  }

  const classes = {};
  // A class icon is an emoji (the web's picker and every class card draw it as text).
  for (const [name, color, icon] of [['5A', '#7c3aed', '📚'], ['5B', '#0ea5e9', '🚀']]) {
    classes[name] = (await call('POST', `/schools/${sid}/classes`, { name, classType: 'HOMEROOM', academicYearId: academicYear.id, gradeLevelId: grade.id, subjectIds: subjects.map((s) => s.id), color, icon })).body;
  }
  await call('POST', `/schools/${sid}/classes/${classes['5A'].id}/teachers`, { teacherId: staff.lead.userId, role: 'LEAD' });
  await call('POST', `/schools/${sid}/classes/${classes['5B'].id}/teachers`, { teacherId: staff.second.userId, role: 'LEAD' });
  await call('POST', `/schools/${sid}/classes/${classes['5A'].id}/teachers`, { teacherId: staff.second.userId, role: 'SUBJECT_TEACHER', subjectId: subjects[0].id });

  // Usernames are unique across the platform, so each school gets its own short tag.
  const tag = [...SLUG].reduce((h, ch) => (h * 31 + ch.charCodeAt(0)) >>> 0, 7).toString(36).slice(0, 5);
  const students = { '5A': [], '5B': [] };
  for (const [className, offset] of [['5A', 0], ['5B', 3]]) {
    for (let i = 0; i < 12; i++) {
      const given = FIRST_NAMES[i % FIRST_NAMES.length];
      const family = FAMILY_NAMES[(i + offset) % FAMILY_NAMES.length];
      students[className].push((await call('POST', `/schools/${sid}/students`, { givenName: given, familyName: family, classId: classes[className].id, username: `${given}${family}${className}.${tag}`.toLowerCase() })).body);
    }
  }

  // One guardian with two children (in both classes), one with a single child.
  const g1 = { name: 'Almaz Tesfaye', phone: phone(4), country: country.code };
  await call('POST', `/schools/${sid}/students/${students['5A'][0].id}/guardians`, { ...g1, relationshipType: 'MOTHER' });
  await call('POST', `/schools/${sid}/students/${students['5B'][0].id}/guardians`, { ...g1, relationshipType: 'MOTHER' });
  await call('POST', `/schools/${sid}/students/${students['5A'][1].id}/guardians`, { name: 'Bekele Girma', phone: phone(5), country: country.code, relationshipType: 'FATHER' });

  const codes = (await call('POST', `/schools/${sid}/classes/${classes['5A'].id}/login-codes`, { type: 'TEXT' })).body;
  await seedContent(sid, classes, students);

  console.log(`Created school "${SLUG}" (${sid}) with classes 5A and 5B.`);
  printSummary(SLUG, phone, codes, students['5A']);
}

/**
 * Something to look at on the feed, points and announcement screens: a few point awards in 5A, two published
 * announcements (one asks for a confirmation) and a draft, and two class posts. Best effort: a part that fails is reported
 * and skipped, the rest of the demo school is already there.
 */
async function seedContent(sid, classes, students) {
  const attempt = async (what, fn) => {
    try {
      await fn();
    } catch (e) {
      console.warn(`  (skipped ${what}: ${e.message.slice(0, 160)})`);
    }
  };
  const classA = classes['5A'];
  await attempt('point awards', async () => {
    const cats = (await call('GET', `/schools/${sid}/point-categories`)).body;
    const list = Array.isArray(cats) ? cats : (cats.items ?? []);
    const positive = list.filter((c) => c.active !== false && c.polarity === 'POSITIVE');
    if (positive.length === 0) throw new Error('no positive point category');
    const ids = students['5A'].map((st) => st.id);
    await call('POST', `/schools/${sid}/classes/${classA.id}/points/awards`, { categoryId: positive[0].id, wholeClass: true, clientOpId: crypto.randomUUID() });
    for (let i = 0; i < 8; i++) {
      const cat = positive[i % positive.length];
      await call('POST', `/schools/${sid}/classes/${classA.id}/points/awards`, { categoryId: cat.id, studentIds: [ids[i % ids.length]], clientOpId: crypto.randomUUID() });
    }
  });
  const audience = [{ type: 'SCHOOL', roles: ['GUARDIAN'] }];
  await attempt('announcements', async () => {
    await call('POST', `/schools/${sid}/announcements`, { title: 'Welcome to the new term', body: 'Classes start on Monday. Please check the timetable in the app.', type: 'NORMAL', mode: 'PUBLISH', audiences: audience });
    await call('POST', `/schools/${sid}/announcements`, { title: 'Parents meeting on Friday', body: 'We would like to meet every family. Please confirm that you have read this.', type: 'IMPORTANT', requiresAcknowledgement: true, mode: 'PUBLISH', audiences: audience });
    await call('POST', `/schools/${sid}/announcements`, { title: 'Sports day (draft)', body: 'Details to follow.', type: 'NORMAL', mode: 'DRAFT', audiences: [{ type: 'CLASS', classId: classA.id, roles: ['GUARDIAN'] }] });
  });
  await attempt('class posts', async () => {
    await call('POST', `/schools/${sid}/classes/${classA.id}/posts`, { body: 'Our scientists planted seeds today. We will watch them grow for two weeks.', postType: 'ACTIVITY', mode: 'PUBLISH', commentsEnabled: true });
    await call('POST', `/schools/${sid}/classes/${classA.id}/posts`, { body: 'Well done to everyone for the reading challenge!', postType: 'ACHIEVEMENT', mode: 'PUBLISH', commentsEnabled: true });
  });
}

function printSummary(slug, phone, codes, students) {
  console.log(`
Sign in at /en/sign-in (web) or in the phone app with a phone number; the one-time code is printed in the API log.
  school admin   ${phone(1)}   /en/s/${slug}
  lead teacher   ${phone(2)}   (class 5A; sees the wall, points, attendance)
  second teacher ${phone(3)}   (class 5B lead, maths in 5A)
  guardian       ${phone(4)}   (Abel in 5A and a child in 5B)
  guardian       ${phone(5)}   (one child in 5A)
  platform admin ${ADMIN_PHONE_LOCAL}`);
  if (codes) {
    const list = Array.isArray(codes) ? codes : (codes.codes ?? codes.items ?? []);
    console.log('\nStudent class codes of 5A (shown once; sign in at /en/student-code or "I am a student" on the phone):');
    for (const c of list.slice(0, 4)) {
      const s = students?.find((x) => x.id === c.studentId);
      console.log(`  ${s?.displayName ?? c.studentId}: ${c.textCode ?? c.code ?? c.plaintext ?? JSON.stringify(c)}`);
    }
  }
}

main().catch((e) => {
  console.error(e.message);
  if (creating) console.error(`The school "${SLUG}" may be half created (there is no delete): run again with SEED_SCHOOL_SLUG=<another slug>.`);
  process.exit(1);
});
