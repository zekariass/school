#!/usr/bin/env node
// One command that builds the complete demo school: every built feature switched on and sample data in every area, through
// the public HTTP API only (the one SQL statement, the payment provider of the country, is marked in demo/platform.mjs).
//
//   npm run seed:demo            # needs the demo API (README, "Demo data") and SEED_BACKEND_LOG, the API's log file
//
// Idempotent: a second run finds what exists and adds only what is missing. To rebuild from nothing, drop the demo database,
// create it again and flush the demo Redis index (README).
// DEVELOPMENT ONLY: it refuses an API that is not on localhost and the standard development API (port 8180, the database
// "school" of a developer's own preview). Everything is invented; the phone numbers are in the local test range.

import { execFileSync } from 'node:child_process';
import { chmodSync, existsSync, mkdirSync, readFileSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { assertLocalApi, createClient } from './lib/seed-client.mjs';
import { phoneOf } from './demo/cast.mjs';
import { setupPlatform } from './demo/platform.mjs';
import { seedPeople } from './demo/people.mjs';
import { seedInvitations } from './demo/invitations.mjs';
import { seedCurriculum } from './demo/curriculum.mjs';
import { seedTimetable } from './demo/timetable.mjs';
import { seedLibrary, seedLessonPlans } from './demo/library.mjs';
import { seedGrading } from './demo/grading.mjs';
import { seedAssignments } from './demo/assignments.mjs';
import { seedQuizzes } from './demo/quizzes.mjs';
import { seedReportCards } from './demo/reportcards.mjs';
import { seedAttendance } from './demo/attendance.mjs';
import { seedConsent, seedPoints, seedFeed } from './demo/schoollife.mjs';
import { seedMessaging, seedAnnouncements, seedCalendar } from './demo/communication.mjs';
import { seedPortfolio } from './demo/portfolio.mjs';
import { seedMoney, seedPayments } from './demo/money.mjs';
import { seedIdCards, seedGovernance } from './demo/misc.mjs';
import { seedTutors } from './demo/tutors.mjs';
import { seedMarketplace, startLessonNow, startClassNow } from './demo/marketplace.mjs';
import { printSummary } from './demo/summary.mjs';
import { seedSecondSchool } from './demo/second-school.mjs';

const HERE = dirname(fileURLToPath(import.meta.url));
const API = (process.env.SEED_API_URL ?? 'http://localhost:8370').replace(/\/$/, '');
const LOG = process.env.SEED_BACKEND_LOG;
const started = Date.now();

try {
  assertLocalApi(API);
  if (/:8180$/.test(API) && process.env.SEED_DEMO_ALLOW_DEV_API !== 'yes') {
    throw new Error(
      'Refusing to seed the standard development API (port 8180): its database "school" is a developer\'s own preview. Start a separate API on its own port and database (README, "Demo data") and set SEED_API_URL.',
    );
  }
  if (!LOG) {
    throw new Error('SEED_BACKEND_LOG must name the API\'s log file: the demo signs in as many people and reads each one-time code ("console SMS" line) from it.');
  }
} catch (e) {
  console.error(e.message);
  process.exit(1);
}

const cacheDir = join(HERE, '..', '..', 'node_modules', '.cache', 'seed-demo');
mkdirSync(cacheDir, { recursive: true });
/**
 * The API allows 30 sign-in codes per address an hour and the demo signs in as about sixty people, so a first run on an empty cache
 * would stop half way. When the API refuses a code, the seed clears the rate limits of the demo's OWN Redis index (README: the demo has
 * its own index; the API keeps sessions in the database, so nothing else is lost) and asks again. Refused for index 0 (a developer's
 * everyday copy), for a Redis that is not on this machine, and with SEED_DEMO_REDIS_FLUSH=no.
 */
let flushes = 0;
async function clearSignInLimits() {
  if (process.env.SEED_DEMO_REDIS_FLUSH === 'no' || flushes >= 30) return false;
  const url = new URL(process.env.SEED_DEMO_REDIS_URL ?? 'redis://localhost:6390/7');
  const index = Number(url.pathname.replace(/^\//, '') || 0);
  if (!['localhost', '127.0.0.1'].includes(url.hostname) || !Number.isInteger(index) || index === 0) return false;
  try {
    execFileSync('docker', ['exec', process.env.SEED_DEMO_REDIS_CONTAINER ?? 'school-redis-1', 'redis-cli', '-n', String(index), 'flushdb'], { stdio: 'ignore' });
  } catch {
    return false;
  }
  flushes++;
  console.log(`  (the API limits sign-in codes: cleared the limits of the demo's Redis index ${index} and went on)`);
  return true;
}
const c = createClient({ api: API, log: LOG, sessionFile: join(cacheDir, 'sessions.json'), onSignInLimited: clearSignInLimits });

/**
 * A small file for what a run needs again on the next one and cannot read back from the API: the student class codes (shown once
 * by the API; fictional children of a throw-away database). Local only, mode 600, inside node_modules/.cache (git-ignored).
 */
const stateFile = join(cacheDir, 'state.json');
const cache = {
  read() {
    try {
      return existsSync(stateFile) ? JSON.parse(readFileSync(stateFile, 'utf8')) : {};
    } catch {
      return {};
    }
  },
  get(schoolId, key) {
    return this.read()[schoolId]?.[key];
  },
  set(schoolId, key, value) {
    const all = this.read();
    all[schoolId] = { ...all[schoolId], [key]: value };
    writeFileSync(stateFile, JSON.stringify(all), { mode: 0o600 });
    chmodSync(stateFile, 0o600);
  },
};

/** Everything the areas share. */
const ctx = {
  c,
  api: API,
  log: LOG,
  /** what the final table prints */
  out: { logins: [], classCodes: [], notes: [], skipped: [] },
  ids: {},
  cache,
};

/** Runs one step; a failure is reported at the end and does not stop the others. */
ctx.step = async (name, fn) => {
  const t0 = Date.now();
  try {
    const r = await fn();
    console.log(`  ok   ${name} (${((Date.now() - t0) / 1000).toFixed(1)} s)`);
    return r;
  } catch (e) {
    const reason = String(e.message ?? e).slice(0, 400);
    console.log(`  FAIL ${name}: ${reason}`);
    ctx.out.skipped.push({ name, reason });
    return undefined;
  }
};
ctx.area = (title) => console.log(`\n${title}`);
/** GET that returns the items of a keyset-paged list (all pages, at most 20). */
ctx.list = async (who, path, { limit = 100, key = 'items' } = {}) => {
  const all = [];
  let cursor;
  for (let i = 0; i < 20; i++) {
    const sep = path.includes('?') ? '&' : '?';
    const body = await c.ok(who, 'GET', `${path}${sep}limit=${limit}${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`);
    const items = Array.isArray(body) ? body : (body[key] ?? []);
    all.push(...items);
    cursor = Array.isArray(body) ? undefined : body.nextCursor;
    if (!cursor) break;
  }
  return all;
};

async function main() {
  console.log(`Seeding the demo school through ${API}`);
  ctx.meta = await c.getMeta();
  const country = ctx.meta.countries.find((x) => x.code === ctx.meta.defaultCountry);
  ctx.country = country;
  ctx.dial = country.phoneCountryCode;
  ctx.phone = (n) => phoneOf(ctx.dial, n);
  ctx.platformPhone = `${ctx.dial}900000001`;

  // --only-second: add (or complete) only the second school, Hillview Academy, and leave the first school untouched.
  // SEED_DEMO_SECOND=no builds the first school only.
  if (process.argv.includes('--only-second')) {
    await seedSecondSchool(ctx);
    printSummary(ctx, Date.now() - started);
    return;
  }

  // --only-marketplace: the tutor directory and the marketplace on top of it (an existing demo database); --live-lesson: Almaz's next
  // lesson starts in five minutes, so the simulated classroom can be joined (see demo/marketplace.mjs)
  if (process.argv.includes('--live-lesson')) {
    await startLessonNow(ctx);
    return;
  }
  if (process.argv.includes('--live-class')) {
    await startClassNow(ctx);
    return;
  }
  if (process.argv.includes('--only-marketplace')) {
    await seedTutors(ctx);
    await seedMarketplace(ctx);
    printSummary(ctx, Date.now() - started);
    return;
  }

  await setupPlatform(ctx);
  await seedPeople(ctx);
  await seedInvitations(ctx);
  await seedCurriculum(ctx);
  await seedTimetable(ctx);
  await seedLibrary(ctx);
  await seedLessonPlans(ctx);
  await seedAssignments(ctx);
  await seedQuizzes(ctx);
  await seedGrading(ctx);
  await seedReportCards(ctx);
  await seedAttendance(ctx);
  await seedConsent(ctx);
  await seedPoints(ctx);
  await seedFeed(ctx);
  await seedMessaging(ctx);
  await seedAnnouncements(ctx);
  await seedCalendar(ctx);
  await seedPortfolio(ctx);
  await seedMoney(ctx);
  await seedPayments(ctx);
  await seedIdCards(ctx);
  await seedTutors(ctx);
  if (process.env.SEED_DEMO_MARKETPLACE !== 'no') await seedMarketplace(ctx);
  await seedGovernance(ctx);
  if (process.env.SEED_DEMO_SECOND !== 'no') {
    // the second school re-uses the clients and the platform administrator; it keeps its own state in ctx.second
    await seedSecondSchool(ctx);
  }

  printSummary(ctx, Date.now() - started);
}

main().catch((e) => {
  console.error(`\n${e.message}`);
  process.exit(1);
});
