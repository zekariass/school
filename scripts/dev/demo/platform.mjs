// The platform side of the demo: the school, its plan, every feature flag and the settings the features need.
import { execFileSync } from 'node:child_process';
import { SCHOOL } from './cast.mjs';

const FEATURES = [
  'announcements', 'assignments', 'attendance', 'calendar', 'certificates', 'curriculum', 'exams', 'feed', 'fees', 'grading', 'idcards',
  'lesson_planning', 'library', 'messaging', 'moderation', 'payments', 'points', 'portfolio', 'reportcards', 'timetable',
];

/** Platform-wide settings (the demo database is its own platform). */
const PLATFORM_SETTINGS = [
  ['tutor_directory.enabled', true],
  ['governance.requests.enabled', true],
  ['governance.retention.enabled', true],
];

/** Settings of the demo school. Student-facing switches need the safeguarding lead (created before these are set). */
const SCHOOL_SETTINGS = [
  // student messaging, contributions, announcements
  ['messaging.student.enabled', true],
  ['messaging.student.teacher_direct.enabled', true],
  ['messaging.student.student_direct.enabled', true],
  ['messaging.student.media_enabled', true],
  ['messaging.parent_parent.enabled', true],
  ['feed.student_contributions.enabled', true],
  ['feed.parent_contributions.enabled', true],
  ['feed.comments.students_can_comment', true],
  ['feed.notify_class_members', true],
  ['announcements.students_enabled', true],
  // portfolios
  ['portfolio.student_create.enabled', true],
  ['portfolio.full.enabled', true],
  ['portfolio.max_visibility', 'SCHOOL'],
  // attendance: both QR methods, periods, staff attendance
  ['attendance.methods.enabled', ['MANUAL', 'QR_ROTATING', 'QR_STATIC']],
  ['attendance.slots', ['DAY', 'AM', 'PM', 'P1', 'P2', 'P3', 'P4']],
  ['attendance.staff.enabled', true],
  // learning
  ['grading.marklist_approval_required', true],
  ['grading.rank.visibility', 'OWN'],
  ['quizzes.bank.review_required', true],
  ['reportcards.second_signature_required', true],
  ['lesson_plans.notify_on_review', true],
  // points, calendar, students' own accounts
  ['engagement.leaderboard.enabled', true],
  ['calendar.notify.new_events', true],
  ['students.password_login.enabled', true],
  // fees: second person on billing, cash sessions (both limits set), reminders
  ['fees.second_approval', true],
  ['fees.cash.approval_threshold_minor', 500000],
  ['fees.cash.session_at_once_limit_minor', 2000000],
];

/** SQL against the demo database: only for the step the public API has no endpoint for (see enableSimulatedPayments). */
export function psql(statement) {
  const url = process.env.SEED_DEMO_DATABASE_URL ?? 'postgresql://school:school@localhost:5442/school_demo';
  const dbName = new URL(url).pathname.replace(/^\//, '');
  if (dbName === 'school' || !dbName) {
    throw new Error(`Refusing to run SQL against the database "${dbName}": the demo needs its own database (README, "Demo data").`);
  }
  try {
    return execFileSync('psql', [url, '-Atq', '-v', 'ON_ERROR_STOP=1', '-c', statement], { encoding: 'utf8' }).trim();
  } catch (e) {
    if (e.code !== 'ENOENT') throw e;
    // no psql on the PATH: the local infrastructure's container has one
    return execFileSync('docker', ['exec', process.env.SEED_DEMO_DB_CONTAINER ?? 'school-postgres-1', 'psql', '-U', 'school', '-d', dbName, '-Atq', '-v', 'ON_ERROR_STOP=1', '-c', statement], { encoding: 'utf8' }).trim();
  }
}

export async function setupPlatform(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  ctx.area('Platform and school');

  await ctx.step('platform administrator signs in', async () => {
    const me = await c.ok(P, 'GET', '/me');
    ctx.out.logins.push({ role: 'Platform administrator', who: 'Dev Admin', phone: P, where: '/en/platform' });
    return me;
  });

  await ctx.step('school created and activated', async () => {
    const found = (await ctx.list(P, `/platform/schools?q=${encodeURIComponent(SCHOOL.slug)}`)).find((s) => s.slug === SCHOOL.slug);
    let school = found;
    if (!school) {
      school = await c.ok(P, 'POST', '/platform/schools', {
        name: SCHOOL.name, shortName: SCHOOL.shortName, slug: SCHOOL.slug, countryCode: ctx.country.code, schoolType: 'PRIMARY',
        ownershipType: 'PRIVATE', brandColor: '#7c3aed',
      });
      ctx.out.created = true;
    }
    ctx.school = school;
    ctx.sid = school.id;
    if (school.status !== 'ACTIVE') await c.ok(P, 'PUT', `/platform/schools/${school.id}/status`, { status: 'ACTIVE' });
  });
  if (!ctx.sid) throw new Error('The school could not be created.');

  await ctx.step('highest plan (Enterprise)', async () => {
    await c.ok(P, 'PUT', `/platform/schools/${ctx.sid}/subscription`, { planCode: 'ENTERPRISE', status: 'ACTIVE' });
  });

  await ctx.step('every feature flag on', async () => {
    for (const featureKey of FEATURES) {
      await c.ok(P, 'PUT', '/platform/feature-overrides', { featureKey, enabled: true, scope: { type: 'SCHOOL', schoolId: ctx.sid } });
    }
  });

  await ctx.step('platform settings (tutor directory, data governance)', async () => {
    for (const [key, value] of PLATFORM_SETTINGS) await c.ok(P, 'PUT', '/platform/settings', { key, value, scope: { type: 'PLATFORM' } });
  });

  await ctx.step('simulated payment provider for the default country', async () => enableSimulatedPayments(ctx));
}

/**
 * THE ONE SQL STEP. Which payment provider collects a country's payments is data, and the API has no endpoint for it (Runbook
 * section 16.4 does it as the database owner). This enables the in-memory simulated provider (local profile only) for the
 * platform's default country, the same row the earlier browser walks inserted by hand. It writes nothing else.
 */
async function enableSimulatedPayments(ctx) {
  const code = ctx.country.code.replace(/[^A-Z]/g, '');
  const current = psql('select current_database()');
  // Before touching anything, check that this database is the one the API uses: the school the API just created must be in it.
  const there = psql(`select count(*) from schools where id = '${ctx.sid}'`);
  if (there !== '1') {
    throw new Error(`The database "${current}" does not hold the demo school the API created: SEED_DEMO_DATABASE_URL must point at the API's database.`);
  }
  psql(
    `insert into country_payment_providers (country_code, provider_code, is_enabled, sort_order) values ('${code}', 'SIMULATED', true, 0) ` +
      'on conflict (country_code, provider_code) do update set is_enabled = true, sort_order = 0',
  );
}

export async function applySchoolSettings(ctx) {
  const P = ctx.platformPhone;
  await ctx.step('school settings (student messaging, contributions, portfolios, QR, staff attendance, cash sessions, ...)', async () => {
    for (const [key, value] of SCHOOL_SETTINGS) {
      await ctx.c.ok(P, 'PUT', '/platform/settings', { key, value, scope: { type: 'SCHOOL', schoolId: ctx.sid } });
    }
  });
}
