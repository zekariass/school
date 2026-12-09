// A second school on the same platform: "Hillview Academy" (own administrator, finance people, teachers, classes, students,
// guardians, fees with receipts, an assignment with a graded result, a post, an announcement, a closed day, a library resource,
// a portfolio item and a conversation), and people who belong to BOTH schools with the same phone number:
//   - Rahel Abebe teaches in both schools,
//   - Fatuma Yusuf is a guardian in both schools (a child in each),
//   - Kidus Tilahun is a staff member of Sunrise and a guardian of a Hillview child.
// Its settings, features, plan and school year differ from the first school's on purpose (multi-school verification,
// docs/as-built/multi-school-verification.md). Everything is invented. Idempotent: every step probes before it writes, and
// nothing of the first school is changed (the shared people only get a second membership in this school).
import { addDays, dateIn, instantAt, nextWeekday } from './dates.mjs';
import { makePdf, makePng, uploadMedia } from '../lib/files.mjs';

export const HILL = {
  name: 'Hillview Academy',
  shortName: 'Hillview',
  slug: process.env.SEED_DEMO_SECOND_SLUG ?? 'hillview-academy',
};

/** Phone of a Hillview-only person: the platform dial code, 9111, then five digits starting at 30001. */
const own = (dial, n) => `${dial}9111${String(30000 + n)}`;
/** Phone of a person who already exists in Sunrise (same numbering as cast.mjs: 9111 + 20000 + n). */
const sunrise = (dial, n) => `${dial}9111${String(20000 + n)}`;

const STAFF = {
  admin: { phone: (d) => own(d, 1), given: 'Mulat', family: 'Desalegn', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_ADMIN', title: 'School administrator' },
  fm: { phone: (d) => own(d, 2), given: 'Eyerusalem', family: 'Taye', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_STAFF', title: 'Finance manager' },
  bursar: { phone: (d) => own(d, 3), given: 'Tamirat', family: 'Gelaw', staffType: 'SUPPORT_STAFF', title: 'Bursar' },
  t6a: { phone: (d) => own(d, 4), given: 'Tigabu', family: 'Worku', staffType: 'TEACHER', title: 'Class 6A lead teacher' },
  // the same person as Rahel Abebe of Sunrise (the same phone number): a teacher in both schools
  t6b: { phone: (d) => sunrise(d, 8), given: 'Rahel', family: 'Abebe', staffType: 'TEACHER', title: 'Class 6B lead teacher (also teaches at Sunrise)', shared: true },
};

const SUBJECTS = [
  { name: 'Mathematics', code: 'MATH', color: '#2563eb' },
  { name: 'English', code: 'ENG', color: '#16a34a' },
  { name: 'Environmental Science', code: 'SCI', color: '#f59e0b' },
];
const CLASSES = [
  { name: '6A', color: '#0d9488', icon: '🌄', lead: 't6a' },
  { name: '6B', color: '#ea580c', icon: '🧭', lead: 't6b' },
];
const STUDENTS = {
  '6A': [['Hirut', 'Kebede'], ['Isaias', 'Worku'], ['Jerusalem', 'Teka'], ['Kaleb', 'Dereje'], ['Lemlem', 'Gashaw'], ['Meron', 'Fanta']],
  '6B': [['Naol', 'Bekana'], ['Olana', 'Chala'], ['Pawlos', 'Dires'], ['Qene', 'Ejigu'], ['Rahwa', 'Fikre'], ['Sisay', 'Gebru']],
};
/** Guardians: `n` is a Hillview-only number; `sunrise` a number the first school already knows (same person in both). */
const GUARDIANS = {
  h1: { n: 21, name: 'Kebede Alula', rel: 'FATHER', children: ['Hirut Kebede', 'Naol Bekana'] },
  h2: { n: 22, name: 'Worku Mamo', rel: 'FATHER', children: ['Isaias Worku'] },
  h3: { n: 23, name: 'Teka Birru', rel: 'MOTHER', children: ['Jerusalem Teka'] },
  // the same person as Fatuma Yusuf of Sunrise (two children there): here the mother of one Hillview child
  shared: { sunrise: 25, name: 'Fatuma Yusuf', rel: 'MOTHER', children: ['Olana Chala'], label: 'Guardian in both schools (a child in each)' },
  // a Sunrise staff member (Kidus Tilahun, science teacher) who is a parent in this school
  staffParent: { sunrise: 9, name: 'Kidus Tilahun', rel: 'FATHER', children: ['Lemlem Gashaw'], label: 'Sunrise teacher, guardian here' },
};

const FEATURES_ON = ['announcements', 'assignments', 'attendance', 'calendar', 'feed', 'fees', 'grading', 'library', 'messaging', 'moderation', 'points', 'portfolio', 'idcards'];
/** On at Sunrise and OFF here (or not enabled at all). */
const FEATURES_OFF = ['exams', 'lesson_planning', 'reportcards', 'timetable', 'payments', 'curriculum'];

/** Values that differ from the first school's on purpose. */
const SETTINGS = [
  ['fees.second_approval', false],
  ['engagement.leaderboard.enabled', false],
  ['grading.rank.visibility', 'NONE'],
  ['grading.marklist_approval_required', false],
  ['attendance.methods.enabled', ['MANUAL']],
  ['attendance.staff.enabled', false],
  ['portfolio.full.enabled', true],
  ['portfolio.max_visibility', 'CLASS'],
  ['portfolio.student_create.enabled', false],
  ['feed.parent_contributions.enabled', false],
  ['calendar.notify.new_events', false],
  ['fees.cash.approval_threshold_minor', 300000],
  ['fees.cash.session_at_once_limit_minor', 1000000],
];

/** The phone numbers of the people of this school (for the verification scripts). */
export function hillPersonas(dial) {
  return {
    admin: STAFF.admin.phone(dial), fm: STAFF.fm.phone(dial), bursar: STAFF.bursar.phone(dial), t6a: STAFF.t6a.phone(dial), t6b: STAFF.t6b.phone(dial),
    h1: own(dial, GUARDIANS.h1.n), h2: own(dial, GUARDIANS.h2.n), shared: sunrise(dial, GUARDIANS.shared.sunrise), staffParent: sunrise(dial, GUARDIANS.staffParent.sunrise),
  };
}

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedSecondSchool(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  const zone = ctx.country.defaultTimezone;
  const today = dateIn(zone);
  const dial = ctx.dial;
  const h = { staff: {}, classes: {}, students: {}, subjects: {}, codes: {} };
  const as = (key) => STAFF[key].phone(dial);
  const guardianPhone = (g) => (g.sunrise ? sunrise(dial, g.sunrise) : own(dial, g.n));
  ctx.second = h;

  ctx.area(`Second school: ${HILL.name}`);

  await ctx.step('Hillview: school created, activated, plan, features and settings that differ from Sunrise', async () => {
    let school = list(await c.ok(P, 'GET', `/platform/schools?q=${encodeURIComponent(HILL.slug)}&limit=50`)).find((s) => s.slug === HILL.slug);
    if (!school) {
      school = await c.ok(P, 'POST', '/platform/schools', {
        name: HILL.name, shortName: HILL.shortName, slug: HILL.slug, countryCode: ctx.country.code, schoolType: 'SECONDARY', ownershipType: 'PRIVATE', brandColor: '#0d9488',
      });
    }
    h.school = school;
    h.sid = school.id;
    if (school.status !== 'ACTIVE') await c.ok(P, 'PUT', `/platform/schools/${school.id}/status`, { status: 'ACTIVE' });
    // another plan than Sunrise's Enterprise
    await c.ok(P, 'PUT', `/platform/schools/${h.sid}/subscription`, { planCode: 'SCHOOL_PREMIUM', status: 'ACTIVE' });
    for (const featureKey of FEATURES_ON) await c.ok(P, 'PUT', '/platform/feature-overrides', { featureKey, enabled: true, scope: { type: 'SCHOOL', schoolId: h.sid } });
    for (const featureKey of FEATURES_OFF) await c.ok(P, 'PUT', '/platform/feature-overrides', { featureKey, enabled: false, scope: { type: 'SCHOOL', schoolId: h.sid } });
    for (const [key, value] of SETTINGS) await c.ok(P, 'PUT', '/platform/settings', { key, value, scope: { type: 'SCHOOL', schoolId: h.sid } });
  });
  if (!h.sid) throw new Error('The second school could not be created.');
  const sid = h.sid;

  await ctx.step('Hillview: school year (starts in October), grade 6, subjects, a term', async () => {
    const year = new Date().getUTCFullYear();
    const years = list(await c.ok(P, 'GET', `/schools/${sid}/academic-years?limit=50`));
    let ay = years.find((y) => y.current) ?? years[0];
    ay ??= await c.ok(P, 'POST', `/schools/${sid}/academic-years`, { name: `${year}/${year + 1}`, startsOn: `${year}-10-01`, endsOn: `${year + 1}-07-15`, status: 'ACTIVE', makeCurrent: true });
    h.year = ay;
    const grades = list(await c.ok(P, 'GET', `/schools/${sid}/grade-levels?limit=50`));
    h.grade = grades.find((g) => g.code === 'G6') ?? (await c.ok(P, 'POST', `/schools/${sid}/grade-levels`, { name: 'Grade 6', code: 'G6' }));
    const subs = list(await c.ok(P, 'GET', `/schools/${sid}/subjects?limit=50`));
    for (const s of SUBJECTS) h.subjects[s.code] = subs.find((x) => x.code === s.code) ?? (await c.ok(P, 'POST', `/schools/${sid}/subjects`, s));
    const periods = list(await c.ok(P, 'GET', `/schools/${sid}/academic-years/${ay.id}/periods?limit=50`));
    h.term = periods.find((p) => p.name === 'Semester 1') ?? (await c.ok(P, 'POST', `/schools/${sid}/academic-years/${ay.id}/periods`, { name: 'Semester 1', periodType: 'SEMESTER', startsOn: ay.startsOn, endsOn: `${year + 1}-02-28` }));
  });
  if (!h.term) throw new Error('No academic year for the second school.');

  await ctx.step('Hillview: staff, finance roles (administrator, finance manager, bursar, two teachers)', async () => {
    const existing = list(await c.ok(P, 'GET', `/schools/${sid}/staff?limit=100`));
    for (const [key, p] of Object.entries(STAFF)) {
      const name = `${p.given} ${p.family}`;
      let s = existing.find((x) => x.displayName === name);
      s ??= await c.ok(P, 'POST', `/schools/${sid}/staff`, {
        givenName: p.given, familyName: p.family, staffType: p.staffType, adminRole: p.adminRole, jobTitle: p.title, phone: as(key), country: ctx.country.code,
      });
      h.staff[key] = s;
      ctx.out.logins.push({ role: `${p.title} (${HILL.shortName})`, who: name, phone: as(key), where: `/en/s/${HILL.slug}` });
    }
    const roles = list(await c.ok(as('admin'), 'GET', `/schools/${sid}/fees/roles`));
    for (const [key, role] of [['bursar', 'BURSAR'], ['fm', 'FINANCE_MANAGER']]) {
      if (!roles.some((r) => r.userId === h.staff[key].userId && r.role === role)) await c.ok(as('admin'), 'POST', `/schools/${sid}/fees/roles`, { role, userId: h.staff[key].userId });
    }
  });
  if (!h.staff.t6b) throw new Error('No staff for the second school.');

  await ctx.step('Hillview: classes 6A and 6B with their teachers', async () => {
    const existing = list(await c.ok(as('admin'), 'GET', `/schools/${sid}/classes?limit=100`));
    const subjectIds = Object.values(h.subjects).map((s) => s.id);
    for (const cl of CLASSES) {
      let k = existing.find((x) => x.name === cl.name);
      const fresh = !k;
      k ??= await c.ok(as('admin'), 'POST', `/schools/${sid}/classes`, { name: cl.name, classType: 'HOMEROOM', academicYearId: h.year.id, gradeLevelId: h.grade.id, subjectIds, color: cl.color, icon: cl.icon });
      h.classes[cl.name] = k;
      if (fresh) {
        await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${k.id}/teachers`, { teacherId: h.staff[cl.lead].userId, role: 'LEAD' });
        const other = cl.lead === 't6a' ? 't6b' : 't6a';
        await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${k.id}/teachers`, { teacherId: h.staff[other].userId, role: 'SUBJECT_TEACHER', subjectId: h.subjects.MATH.id });
      }
    }
  });

  await ctx.step('Hillview: students, class codes, guardians (two of them also known at Sunrise)', async () => {
    const existing = list(await c.ok(as('admin'), 'GET', `/schools/${sid}/students?limit=100`));
    const tag = 'hv' + String(Date.now()).slice(-3);
    for (const [className, names] of Object.entries(STUDENTS)) {
      let i = 0;
      for (const [given, family] of names) {
        const name = `${given} ${family}`;
        let st = existing.find((x) => x.displayName === name);
        st ??= await c.ok(as('admin'), 'POST', `/schools/${sid}/students`, {
          givenName: given, familyName: family, classId: h.classes[className].id, dateOfBirth: `${2014 + (i % 2)}-0${2 + (i % 7)}-0${1 + (i % 8)}`, username: `${given}.${family}.${className}.${tag}`.toLowerCase(),
        });
        h.students[name] = { ...st, className, classId: h.classes[className].id };
        i++;
      }
    }
    const known = ctx.cache.get(sid, 'classCodes') ?? {};
    for (const className of Object.keys(STUDENTS)) {
      const need = [];
      for (const [given, family] of STUDENTS[className]) {
        const st = h.students[`${given} ${family}`];
        const live = list(await c.ok(as('admin'), 'GET', `/schools/${sid}/students/${st.id}/login-codes`));
        if (!live.length) need.push(st.id);
      }
      if (need.length) {
        const issued = await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${h.classes[className].id}/login-codes`, { studentIds: need, type: 'TEXT' });
        for (const row of issued) known[row.displayName] = row.textCode;
      }
    }
    ctx.cache.set(sid, 'classCodes', known);
    h.codes = known;
    for (const [className, names] of Object.entries(STUDENTS)) {
      for (const [given, family] of names) if (known[`${given} ${family}`]) ctx.out.classCodes.push({ className: `${className} (${HILL.shortName})`, name: `${given} ${family}`, code: known[`${given} ${family}`] });
    }
    for (const [key, g] of Object.entries(GUARDIANS)) {
      for (const childName of g.children) {
        const st = h.students[childName];
        const links = list(await c.ok(as('admin'), 'GET', `/schools/${sid}/students/${st.id}/guardians`));
        if (!links.some((l) => l.guardianName === g.name)) {
          await c.ok(as('admin'), 'POST', `/schools/${sid}/students/${st.id}/guardians`, { name: g.name, phone: guardianPhone(g), country: ctx.country.code, relationshipType: g.rel });
        }
      }
      ctx.out.logins.push({ role: g.label ?? `Guardian (${HILL.shortName})`, who: g.name, phone: guardianPhone(g), where: `/en/family  (${g.children.join(', ')})` });
    }
  });

  const hillStudent = (name) => (h.codes[name] ? `student:${h.codes[name]}` : undefined);
  const classA = () => h.classes['6A'];

  await ctx.step('Hillview: fees (one finance manager, no second approval): structure, invoices, cash and cheque receipts', async () => {
    const base = `/schools/${sid}/fees`;
    const fm = as('fm');
    const bursar = as('bursar');
    const items = list(await c.ok(fm, 'GET', `${base}/items?limit=100`));
    const item = async (name, category, amountMinor) => items.find((i) => i.name === name) ?? (await c.ok(fm, 'POST', `${base}/items`, { name, category, amountMinor, academicYearId: h.year.id }));
    const tuition = await item('Tuition (monthly)', 'TUITION', 90000);
    const reg = await item('Registration', 'REGISTRATION', 25000);
    let structure = list(await c.ok(fm, 'GET', `${base}/structures`)).find((s) => s.name === 'Grade 6 fees');
    structure ??= await c.ok(fm, 'POST', `${base}/structures`, {
      name: 'Grade 6 fees', academicYearId: h.year.id, gradeLevelId: h.grade.id,
      items: [{ feeItemId: tuition.id, billingCycle: 'MONTHLY' }, { feeItemId: reg.id, billingCycle: 'ONCE' }],
    });
    if (structure.status === 'DRAFT') structure = await c.ok(fm, 'POST', `${base}/structures/${structure.id}/activate`);
    h.structure = structure;
    if (!list(await c.ok(fm, 'GET', `${base}/assignments?limit=5`)).length) {
      for (const k of Object.values(h.classes)) await c.ok(fm, 'POST', `${base}/assignments/bulk`, { feeStructureId: structure.id, classId: k.id, effectiveOn: h.year.startsOn });
    }
    if (!list(await c.ok(fm, 'GET', `${base}/runs`)).some((r) => !r.dryRun)) {
      const run = async (billingCycle, periodDate) => {
        const dry = await c.ok(fm, 'POST', `${base}/runs`, { feeStructureId: structure.id, billingCycle, periodDate, dueAfterDays: 14, dryRun: true }, { idem: true });
        const real = await c.ok(fm, 'POST', `${base}/runs`, { feeStructureId: structure.id, billingCycle, periodDate, dueAfterDays: 14, dryRun: false, dryRunId: dry.id }, { idem: true });
        if (real.awaitingApproval) throw new Error('Hillview must not need a second approval (fees.second_approval is off).');
      };
      await run('ONCE', h.year.startsOn);
      await run('MONTHLY', `${h.year.startsOn.slice(0, 4)}-11-01`);
      await run('MONTHLY', `${h.year.startsOn.slice(0, 4)}-12-01`);
    }
    const paid = list(await c.ok(fm, 'GET', `${base}/manual-payments?limit=50`));
    {
      const open = (i) => ['ISSUED', 'PARTIALLY_PAID', 'OVERDUE'].includes(i.status);
      const invoicesOf = async (name) => list(await c.ok(fm, 'GET', `${base}/invoices?studentId=${h.students[name].id}&limit=50`));
      if (!paid.some((p) => p.reference === 'HV-CASH-1')) {
      const session = await c.ok(bursar, 'POST', `${base}/cash-sessions`, { openingFloatMinor: 20000 });
      const hirut = (await invoicesOf('Hirut Kebede')).find(open);
      await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: h.students['Hirut Kebede'].id, invoiceId: hirut.id, method: 'CASH', amountMinor: hirut.balanceMinor, receivedOn: today, reference: 'HV-CASH-1' }, { idem: true });
      const detail = await c.ok(bursar, 'GET', `${base}/cash-sessions/${session.id}`);
      const closed = await c.ok(bursar, 'POST', `${base}/cash-sessions/${session.id}/close`, { countedMinor: (detail.cashMinor ?? 0) + 20000 });
      // a cash payment above the school's own threshold waits for the finance manager before the session can be signed off
      for (const p of list(await c.ok(fm, 'GET', `${base}/manual-payments?limit=20`))) {
        if (p.status === 'PENDING' && p.cashSessionId === session.id) await c.ok(fm, 'POST', `${base}/manual-payments/${p.id}/verify`);
      }
      await c.ok(fm, 'POST', `${base}/cash-sessions/${session.id}/sign-off`, { countId: closed.counts?.at(-1)?.id ?? closed.counts?.[0]?.id });
      }
      if (!paid.some((p) => p.reference === 'HV-CHQ-77')) {
      const isa = (await invoicesOf('Isaias Worku')).find(open);
      const cheque = await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: h.students['Isaias Worku'].id, invoiceId: isa.id, method: 'CHEQUE', amountMinor: Math.min(isa.balanceMinor, 50000), receivedOn: today, reference: 'HV-CHQ-77' }, { idem: true });
      await c.ok(fm, 'POST', `${base}/manual-payments/${cheque.id}/verify`);
      }
    }
  });

  await ctx.step('Hillview: its own student number format (prefix HVA, three digits, no check digit) and numbers', async () => {
    const admin = as('admin');
    const formats = list(await c.ok(admin, 'GET', `/schools/${sid}/student-number-formats`));
    if (!formats.some((f) => f.active)) await c.ok(admin, 'POST', `/schools/${sid}/student-number-formats`, { prefix: 'HVA', includeYear: true, seqWidth: 3, checkDigit: false });
    const dry = await c.ok(admin, 'POST', `/schools/${sid}/student-numbers/generation`, { dryRun: true });
    if (dry.total > 0) await c.ok(admin, 'POST', `/schools/${sid}/student-numbers/generation`, { dryRun: false, expectedCount: dry.total });
  });

  await ctx.step('Hillview: an assignment handed in, returned and graded in the gradebook', async () => {
    const t = as('t6a');
    const cid = classA().id;
    let a = list(await c.ok(t, 'GET', `/schools/${sid}/classes/${cid}/assignments`)).find((x) => x.title === 'Hillview geometry sheet');
    if (a) return;
    const due = instantAt(zone, addDays(today, 5), '17:00');
    a = await c.ok(t, 'POST', `/schools/${sid}/assignments`, {
      title: 'Hillview geometry sheet', assignmentType: 'HOMEWORK', classId: cid, subjectId: h.subjects.MATH.id, academicPeriodId: h.term.id,
      instructions: 'Measure the sides of three objects at home and write the perimeter of each.', dueAt: due, allowLate: false, maxAttempts: 1, submissionTypes: ['TEXT'], mode: 'PUBLISH',
    });
    const who = hillStudent('Hirut Kebede');
    if (who) {
      const sub = await c.ok(who, 'POST', `/schools/${sid}/assignments/${a.id}/submissions`, { clientOpId: crypto.randomUUID(), mode: 'SUBMIT', textContent: 'The desk is 120 by 60 cm, so its perimeter is 360 cm.' });
      await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/submissions/${sub.id}/review`, { action: 'RETURN', feedback: 'Correct. Now try a round object.' });
    }
    const linked = await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/gradebook`, { maxScore: 10, weight: 5, academicPeriodId: h.term.id, subjectId: h.subjects.MATH.id });
    const assessmentId = (linked.assessment ?? linked).id;
    await c.ok(t, 'PUT', `/schools/${sid}/classes/${cid}/assessments/${assessmentId}/results`, {
      entries: [['Hirut Kebede', 9], ['Isaias Worku', 7], ['Jerusalem Teka', 8]].map(([n, score]) => ({ studentId: h.students[n].id, score })),
    });
    await c.ok(t, 'POST', `/schools/${sid}/classes/${cid}/assessments/${assessmentId}/publish`);
  });

  await ctx.step('Hillview: a class post, an announcement and a closed day', async () => {
    const t = as('t6a');
    const cid = classA().id;
    if (!list(await c.ok(t, 'GET', `/schools/${sid}/my-posts`)).length) {
      await c.ok(t, 'POST', `/schools/${sid}/classes/${cid}/posts`, { body: 'Hillview 6A measured the school garden today.', postType: 'ACTIVITY', mode: 'PUBLISH', commentsEnabled: true });
    }
    const admin = as('admin');
    if (!list(await c.ok(admin, 'GET', `/schools/${sid}/announcements?limit=20`)).length) {
      await c.ok(admin, 'POST', `/schools/${sid}/announcements`, {
        title: 'Hillview: welcome to the new year', body: 'Classes start on Monday at 8:15. Hillview families: please read the fee schedule.', type: 'NORMAL', mode: 'PUBLISH', audiences: [{ type: 'SCHOOL', roles: ['GUARDIAN', 'STAFF'] }],
      });
    }
    const window = `from=${encodeURIComponent(instantAt(zone, today, '00:00'))}&to=${encodeURIComponent(instantAt(zone, addDays(today, 60), '00:00'))}&sources=EVENT`;
    if (!JSON.stringify(await c.ok(admin, 'GET', `/calendar?${window}`)).includes('Hillview closed day')) {
      await c.ok(admin, 'POST', `/schools/${sid}/events`, {
        eventType: 'SCHOOL_EVENT', scope: 'SCHOOL', title: 'Hillview closed day (staff training)', description: 'School is closed for students.', timeZone: zone, allDay: true, startDate: addDays(today, 12), endDate: addDays(today, 12),
      }, { idem: true });
    }
  });

  await ctx.step('Hillview: a library resource', async () => {
    const t = as('t6a');
    const admin = as('admin');
    const published = list(await c.ok(admin, 'GET', `/schools/${sid}/library/resources?status=PUBLISHED&limit=50`));
    if (published.some((r) => r.title === 'Hillview perimeter worksheet')) return;
    const cats = list(await c.ok(admin, 'GET', `/schools/${sid}/library/categories`));
    const cat = cats.find((x) => x.name?.en === 'Mathematics') ?? (await c.ok(admin, 'POST', `/schools/${sid}/library/categories`, { name: { en: 'Mathematics', am: 'ሒሳብ' }, sortOrder: 0 }));
    const mediaId = await uploadMedia(c, t, { purpose: 'LIBRARY', contextType: 'SCHOOL', contextId: sid, filename: 'perimeter.pdf', mimeType: 'application/pdf', bytes: makePdf('Hillview perimeter worksheet', ['Find the perimeter of each shape.', '1) 4 cm by 6 cm', '2) 5 cm square']) });
    const res = await c.ok(t, 'POST', `/schools/${sid}/library/resources`, {
      title: 'Hillview perimeter worksheet', resourceType: 'PDF', ownerType: 'TEACHER', mediaId, licenseType: 'OWNED', languageCode: 'en', gradeLevelId: h.grade.id,
      subjectId: h.subjects.MATH.id, categoryId: cat.id, downloadable: true, authorName: 'Hillview teacher', description: 'Perimeter practice for Grade 6.', rightsConfirmed: true,
    });
    await c.ok(admin, 'PUT', `/schools/${sid}/library/resources/${res.id}/access`, { rules: [{ type: 'SCHOOL', audienceRoles: ['STUDENT', 'TEACHER', 'GUARDIAN'] }] });
    await c.ok(t, 'POST', `/schools/${sid}/library/resources/${res.id}/publish`, { rightsConfirmed: true });
  });

  await ctx.step('Hillview: a portfolio item (teacher quick capture; student creation is off here)', async () => {
    const t = as('t6a');
    const st = h.students['Hirut Kebede'];
    const items = list(await c.ok(t, 'GET', `/schools/${sid}/students/${st.id}/portfolio`));
    if (items.some((i) => i.title.startsWith('Hirut measured'))) return;
    await c.ok(t, 'POST', `/schools/${sid}/classes/${classA().id}/portfolio/quick-capture`, {
      itemType: 'TEXT', studentId: st.id, title: 'Hirut measured the garden', textContent: 'Hirut paced out the garden and wrote 14 steps by 9 steps.', reflection: 'Careful counting.', visibility: 'GUARDIANS', workDate: today, subjectId: h.subjects.MATH.id,
    });
  });

  await ctx.step('Hillview: a family writes to the class teacher', async () => {
    const g = guardianPhone(GUARDIANS.h1);
    if (list(await c.ok(g, 'GET', '/me/conversations')).some((x) => x.type === 'DIRECT')) return;
    const st = h.students['Hirut Kebede'];
    const contacts = list(await c.ok(g, 'GET', `/schools/${sid}/messaging/contacts?studentId=${st.id}`));
    const teacher = contacts.find((x) => x.label?.displayName === 'Tigabu Worku') ?? contacts[0];
    const conv = await c.ok(g, 'POST', `/schools/${sid}/messaging/conversations/direct`, { recipientUserId: teacher.userId, studentId: st.id });
    const id = conv.summary?.id ?? conv.id;
    await c.ok(g, 'POST', `/conversations/${id}/messages`, { body: 'Hillview parent here: Hirut will bring the measuring tape tomorrow.', clientMessageId: crypto.randomUUID() });
    await c.ok(as('t6a'), 'POST', `/conversations/${id}/messages`, { body: 'Thank you, see you at the garden lesson.', clientMessageId: crypto.randomUUID() });
  });

  ctx.out.notes.push(`Second school: ${HILL.name} (${HILL.slug}), plan SCHOOL_PREMIUM, school year from ${h.year?.startsOn ?? '?'}; shared phones: Rahel Abebe (teacher in both), Fatuma Yusuf (guardian in both), Kidus Tilahun (Sunrise teacher, Hillview guardian).`);
  void makePng;
  void nextWeekday;
}
