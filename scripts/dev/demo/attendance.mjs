// Attendance: rolls (today, yesterday, a per-period one), a class QR session with student check-ins, printed cards and a card scan,
// an absence report from a family, and staff attendance with a staff code.
import { addDays } from './dates.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedAttendance(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Attendance');
  const studentAs = (name) => (ctx.codes[name] ? `student:${ctx.codes[name]}` : undefined);
  const classA = ctx.classes['5A'];
  const classB = ctx.classes['5B'];
  const sidOf = (n) => ctx.students[n].id;

  await ctx.step('class QR code: students check in themselves, the live list fills', async () => {
    const lead = ctx.as('t5a');
    const roll = await c.ok(lead, 'GET', `/schools/${sid}/classes/${classA.id}/attendance?date=${ctx.today}`);
    if (roll.counts?.marked > 0) return;
    const session = await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/attendance/qr-sessions`, { slot: 'DAY', durationMinutes: 120, lateAfterMinutes: 30 });
    const codes = await c.ok(lead, 'GET', `/schools/${sid}/attendance/qr-sessions/${session.id}/codes`);
    const code = codes.codes[0].payload.split('.').pop();
    for (const name of ['Abel Tesfaye', 'Hana Alemu', 'Dawit Haile']) {
      const who = studentAs(name);
      if (!who) continue;
      const r = await c.call(who, 'POST', `/schools/${sid}/attendance/qr-sessions/${session.id}/check-ins`, { code });
      if (r.status >= 300) throw new Error(`check-in ${name} -> ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
    }
  });

  await ctx.step('rolls of today in 5A and 5B, a period roll', async () => {
    const lead = ctx.as('t5a');
    const todayA = await c.ok(lead, 'GET', `/schools/${sid}/classes/${classA.id}/attendance?date=${ctx.today}`);
    if (todayA.counts.unmarked > 0) {
      await c.ok(lead, 'PUT', `/schools/${sid}/classes/${classA.id}/attendance`, {
        date: ctx.today, slot: 'DAY', markAllPresent: true,
        records: [
          { studentId: sidOf('Chala Girma'), status: 'ABSENT', note: 'Family told the class teacher by phone.' },
          { studentId: sidOf('Fikru Mulugeta'), status: 'ABSENT' },
          { studentId: sidOf('Genet Wolde'), status: 'LATE', minutesLate: 12, note: 'Bus was late.' },
          { studentId: sidOf('Liya Wolde'), status: 'LEFT_EARLY', note: 'Doctor appointment.' },
        ],
      });
    }
    // Students joined their classes today, so a roll of an earlier day is refused ("every student must have been in the class"): today only.
    for (const [cls, key, date, absent] of [[classB, 't5b', ctx.today, ['Tigist Desta', 'Zelalem Wolde']]]) {
      const roll = await c.ok(ctx.as(key), 'GET', `/schools/${sid}/classes/${cls.id}/attendance?date=${date}`);
      if (roll.counts.marked > 0) continue;
      const names = Object.keys(ctx.students).filter((n) => ctx.students[n].classId === cls.id);
      await c.ok(ctx.as(key), 'PUT', `/schools/${sid}/classes/${cls.id}/attendance`, {
        date, slot: 'DAY', markAllPresent: true, records: absent.filter((n) => names.includes(n)).map((n) => ({ studentId: sidOf(n), status: 'ABSENT' })),
      });
    }
    // a per-period roll: first period, mathematics, class 5A
    const p1 = await c.ok(ctx.as('tmath'), 'GET', `/schools/${sid}/classes/${classA.id}/attendance?date=${ctx.today}&slot=P1`);
    if (p1.counts.marked === 0) {
      await c.ok(ctx.as('tmath'), 'PUT', `/schools/${sid}/classes/${classA.id}/attendance`, {
        date: ctx.today, slot: 'P1', subjectId: ctx.subjects.MATH.id, markAllPresent: true, records: [{ studentId: sidOf('Chala Girma'), status: 'ABSENT' }, { studentId: sidOf('Genet Wolde'), status: 'ABSENT' }],
      });
    }
  });

  await ctx.step('an absence report from a family, acknowledged by the teacher', async () => {
    const abel = ctx.students['Abel Tesfaye'];
    const mine = list(await c.ok(ctx.phone(21), 'GET', `/schools/${sid}/students/${abel.id}/absence-reports`));
    if (mine.length) return;
    const report = await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/students/${abel.id}/absence-reports`, { fromDate: addDays(ctx.today, 1), toDate: addDays(ctx.today, 2), reasonCode: 'ILLNESS', note: 'Fever since last night. The doctor said two days at home.' });
    await c.ok(ctx.as('t5a'), 'POST', `/schools/${sid}/absence-reports/${report.id}/acknowledge`, {});
    // a second one that stays waiting (family event)
    const nahom = ctx.students['Nahom Tesfaye'];
    await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/students/${nahom.id}/absence-reports`, { fromDate: addDays(ctx.today, 3), toDate: addDays(ctx.today, 3), reasonCode: 'FAMILY', note: 'A wedding in the family.' });
  });

  await ctx.step('printed cards for 5B (a card scan by the teacher)', async () => {
    const lead = ctx.as('t5b');
    const live = list(await c.ok(ctx.as('admin'), 'GET', `/schools/${sid}/attendance/credentials?state=LIVE&kind=STUDENT&limit=5`));
    if (live.length) return;
    const names = ['Mekdes Alemu', 'Nahom Tesfaye', 'Rediet Haile', 'Samson Bekele'];
    const issued = await c.ok(lead, 'POST', `/schools/${sid}/classes/${classB.id}/attendance-credentials`, { studentIds: names.map(sidOf), ttlDays: 365 });
    // the roll of today in 5B is already taken; a scan of a present child is a duplicate and shows the refusal text, a scan in a new slot works
    const first = issued.items[0];
    await c.call(lead, 'POST', `/schools/${sid}/classes/${classB.id}/attendance/scans`, { token: first.qrPayload, slot: 'AM', status: 'PRESENT', clientOpId: crypto.randomUUID() });
  });

  await ctx.step('staff attendance: a day marked by hand, a staff QR code opened', async () => {
    const admin = ctx.as('admin');
    const day = await c.ok(admin, 'GET', `/schools/${sid}/staff-attendance/days/${ctx.today}`);
    const rows = day.staff?.items ?? [];
    if (rows.some((r) => r.record)) return;
    const late = ctx.staff.tsci.id;
    const absent = ctx.staff.teng.id;
    await c.ok(admin, 'PUT', `/schools/${sid}/staff-attendance/days/${ctx.today}`, {
      markRestPresent: true, records: [{ staffId: late, status: 'LATE', minutesLate: 15, note: 'Traffic.' }, { staffId: absent, status: 'EXCUSED', note: 'Training day.' }],
    });
    await c.ok(admin, 'POST', `/schools/${sid}/staff-attendance/qr-sessions`, { durationMinutes: 240 });
  });
}
