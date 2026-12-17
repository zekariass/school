// Terms, bell schedule, rooms, weekly requirements, a published timetable (with a one-day substitute) and the annual plan.
import { addDays, dateIn, nextWeekday, weekdayOf } from './dates.mjs';

export async function seedTimetable(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.zone = ctx.country.defaultTimezone;
  ctx.today = dateIn(ctx.zone);
  ctx.area('Terms, timetable and annual plan');

  await ctx.step('academic terms', async () => {
    const periods = await ctx.list(admin, `/schools/${sid}/academic-years/${ctx.year.id}/periods`);
    const y = ctx.year.startsOn.slice(0, 4);
    const next = Number(y) + 1;
    const want = [
      ['Term 1', `${y}-09-01`, `${next}-01-31`],
      ['Term 2', `${next}-02-01`, `${next}-06-30`],
    ];
    ctx.terms = [];
    for (const [name, startsOn, endsOn] of want) {
      let p = periods.find((x) => x.name === name);
      p ??= await c.ok(admin, 'POST', `/schools/${sid}/academic-years/${ctx.year.id}/periods`, { name, periodType: 'TERM', startsOn, endsOn });
      ctx.terms.push(p);
    }
    ctx.term = ctx.terms.find((t) => t.startsOn <= ctx.today && ctx.today <= t.endsOn) ?? ctx.terms[0];
  });

  await ctx.step('bell schedule, rooms and weekly requirements', async () => {
    const bells = await c.ok(admin, 'GET', `/schools/${sid}/timetable/bell-schedules`);
    let bell = (Array.isArray(bells) ? bells : bells.items ?? []).find((b) => b.name === 'Weekday bells');
    bell ??= await c.ok(admin, 'POST', `/schools/${sid}/timetable/bell-schedules`, {
      name: 'Weekday bells', academicYearId: ctx.year.id, makeDefault: true,
      periods: [
        { periodNo: 1, startsAt: '08:00', endsAt: '08:40', kind: 'LESSON' },
        { periodNo: 2, startsAt: '08:45', endsAt: '09:25', kind: 'LESSON' },
        { periodNo: 3, startsAt: '09:30', endsAt: '10:10', kind: 'LESSON' },
        { periodNo: 4, startsAt: '10:10', endsAt: '10:30', kind: 'BREAK' },
        { periodNo: 5, startsAt: '10:30', endsAt: '11:10', kind: 'LESSON' },
        { periodNo: 6, startsAt: '11:15', endsAt: '11:55', kind: 'LESSON' },
        { periodNo: 7, startsAt: '11:55', endsAt: '13:00', kind: 'LUNCH' },
        { periodNo: 8, startsAt: '13:00', endsAt: '13:40', kind: 'LESSON' },
      ],
    });
    ctx.bell = bell;
    const rooms = await c.ok(admin, 'GET', `/schools/${sid}/timetable/rooms`);
    const roomList = Array.isArray(rooms) ? rooms : rooms.items ?? [];
    ctx.rooms = {};
    for (const [name, roomType] of [['Room 5A', 'CLASSROOM'], ['Room 5B', 'CLASSROOM'], ['Science lab', 'LAB'], ['Library', 'LIBRARY'], ['Main hall', 'HALL']]) {
      ctx.rooms[name] = roomList.find((r) => r.name === name) ?? (await c.ok(admin, 'POST', `/schools/${sid}/timetable/rooms`, { name, roomType, capacity: roomType === 'CLASSROOM' ? 30 : 40 }));
    }
    const teacherOf = { MATH: 'tmath', ENG: 'teng', SCI: 'tsci' };
    const perWeek = { MATH: 5, ENG: 4, SCI: 3, AMH: 4 };
    ctx.requirements = [];
    for (const className of ['5A', '5B']) {
      for (const [code, n] of Object.entries(perWeek)) {
        const teacherKey = teacherOf[code] ?? (className === '5A' ? 't5a' : 't5b');
        ctx.requirements.push({ className, code, n, teacherKey });
        await c.ok(admin, 'PUT', `/schools/${sid}/timetable/requirements`, {
          classId: ctx.classes[className].id, subjectId: ctx.subjects[code].id, periodsPerWeek: n, maxPerDay: 2, needsDouble: false,
          roomType: code === 'SCI' ? 'LAB' : 'CLASSROOM', teacherId: ctx.staff[teacherKey].userId,
        });
      }
    }
  });

  await ctx.step('timetable drafted, checked and published', async () => {
    const versions = await c.ok(admin, 'GET', `/schools/${sid}/timetable/versions`);
    const list = Array.isArray(versions) ? versions : versions.items ?? [];
    let version = list.find((v) => v.name === 'Term 1 timetable');
    if (!version) {
      version = await c.ok(admin, 'POST', `/schools/${sid}/timetable/versions`, { name: 'Term 1 timetable', academicYearId: ctx.year.id, bellScheduleId: ctx.bell.id });
    }
    ctx.timetable = version;
    if (version.status === 'DRAFT' && !version.entryCount) {
      const lessonPeriods = ctx.bell.periods.filter((p) => p.kind === 'LESSON').sort((a, b) => a.periodNo - b.periodNo);
      const busy = { class: new Set(), teacher: new Set(), room: new Set() };
      let shift = 0;
      for (const req of ctx.requirements) {
        const classId = ctx.classes[req.className].id;
        const teacherId = ctx.staff[req.teacherKey].userId;
        const roomName = req.code === 'SCI' ? 'Science lab' : `Room ${req.className}`;
        const roomId = ctx.rooms[roomName].id;
        let placed = 0;
        for (let k = 0; k < 40 && placed < req.n; k++) {
          const weekday = 1 + ((k + shift) % 5);
          const period = lessonPeriods[Math.floor(k / 5 + shift) % lessonPeriods.length];
          const keys = { class: `${classId}|${weekday}|${period.id}`, teacher: `${teacherId}|${weekday}|${period.id}`, room: `${roomId}|${weekday}|${period.id}` };
          if (busy.class.has(keys.class) || busy.teacher.has(keys.teacher) || busy.room.has(keys.room)) continue;
          // not twice on one day for one subject
          if (busy.class.has(`${classId}|${weekday}|${req.code}`)) continue;
          const r = await c.call(admin, 'POST', `/schools/${sid}/timetable/versions/${version.id}/entries`, {
            classId, subjectId: ctx.subjects[req.code].id, periodId: period.id, weekday, roomId, teachers: [{ teacherId, role: 'LEAD' }],
          });
          if (r.status === 409) continue; // a clash the local bookkeeping did not foresee: try the next slot
          if (r.status >= 300) throw new Error(`entry -> ${r.status} ${JSON.stringify(r.body).slice(0, 300)}`);
          busy.class.add(keys.class);
          busy.teacher.add(keys.teacher);
          busy.room.add(keys.room);
          busy.class.add(`${classId}|${weekday}|${req.code}`);
          placed++;
        }
        shift += 1;
        if (placed < req.n) ctx.out.notes.push(`Timetable: only ${placed} of ${req.n} lessons of ${req.code} in ${req.className} could be placed.`);
      }
    }
    if (version.status === 'DRAFT') {
      version = await c.ok(admin, 'POST', `/schools/${sid}/timetable/versions/${version.id}/publish`, { effectiveFrom: ctx.today });
      ctx.timetable = version;
    }
  });

  await ctx.step('a one-day substitute teacher', async () => {
    if (!ctx.timetable || ctx.timetable.status !== 'PUBLISHED') return;
    const existing = await c.ok(admin, 'GET', `/schools/${sid}/timetable/overrides`);
    if ((Array.isArray(existing) ? existing : existing.items ?? []).length) return;
    const entries = await c.ok(admin, 'GET', `/schools/${sid}/timetable/versions/${ctx.timetable.id}/entries`);
    const list = Array.isArray(entries) ? entries : entries.items ?? [];
    const mathEntry = list.find((e) => e.subjectId === ctx.subjects.MATH.id && e.classId === ctx.classes['5A'].id);
    if (!mathEntry) throw new Error('no maths lesson to substitute');
    const onDate = nextWeekday(addDays(ctx.today, 1), mathEntry.weekday);
    for (const key of ['tsci', 'teng', 't5b', 't5a']) {
      const r = await c.call(admin, 'POST', `/schools/${sid}/timetable/overrides`, { entryId: mathEntry.id, onDate, type: 'SUBSTITUTE', substituteTeacherId: ctx.staff[key].userId, reasonCode: 'ABSENCE' });
      if (r.status < 300) return;
    }
    throw new Error('no free substitute found');
  });

  await ctx.step('annual academic plan published (terms, exams, break)', async () => {
    const plans = await c.ok(admin, 'GET', `/schools/${sid}/timetable/academic-plans`);
    if ((Array.isArray(plans) ? plans : plans.items ?? []).some((p) => (p.plan ?? p).name === 'Academic year plan')) return;
    const made = await c.ok(admin, 'POST', `/schools/${sid}/timetable/academic-plans`, { academicYearId: ctx.year.id, name: 'Academic year plan', notifyOnPublish: true });
    const planId = (made.plan ?? made).id;
    const y = Number(ctx.year.startsOn.slice(0, 4));
    const items = [
      ['TERM_START', 'Term 1 begins', `${y}-09-01`, `${y}-09-01`],
      ['EXAM_WINDOW', 'Term 1 exams', `${y + 1}-01-18`, `${y + 1}-01-29`],
      ['TERM_END', 'Term 1 ends', `${y + 1}-01-31`, `${y + 1}-01-31`],
      ['HOLIDAY', 'Mid-year break', `${y + 1}-02-01`, `${y + 1}-02-05`],
      ['TERM_START', 'Term 2 begins', `${y + 1}-02-08`, `${y + 1}-02-08`],
      ['MEETING', 'Parents meeting', `${y + 1}-03-12`, `${y + 1}-03-12`],
      ['EXAM_WINDOW', 'Final exams', `${y + 1}-06-14`, `${y + 1}-06-25`],
      ['TERM_END', 'School year ends', `${y + 1}-06-30`, `${y + 1}-06-30`],
    ];
    for (const [itemType, title, startsOn, endsOn] of items) {
      await c.ok(admin, 'POST', `/schools/${sid}/timetable/academic-plans/${planId}/items`, { itemType, title, startsOn, endsOn });
    }
    await c.ok(admin, 'POST', `/schools/${sid}/timetable/academic-plans/${planId}/publish`);
  });
}
