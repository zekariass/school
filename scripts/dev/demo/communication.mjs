// Messages (family and teacher, class groups, teacher and student, student and student), announcements in every state and the
// calendar (school, class, exam, repeating and parent meeting events).
import { addDays, instantAt, nextWeekday } from './dates.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedMessaging(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Messages');
  const say = (who, conversationId, body) => c.ok(who, 'POST', `/conversations/${conversationId}/messages`, { body, clientMessageId: crypto.randomUUID() });
  const studentAs = (name) => (ctx.codes[name] ? `student:${ctx.codes[name]}` : undefined);

  await ctx.step('a family writes to the class teacher about their child (and the answers)', async () => {
    const inbox = list(await c.ok(ctx.phone(21), 'GET', '/me/conversations'));
    if (inbox.length) return;
    const abel = ctx.students['Abel Tesfaye'];
    const contacts = list(await c.ok(ctx.phone(21), 'GET', `/schools/${sid}/messaging/contacts?studentId=${abel.id}`));
    const teacher = contacts.find((x) => x.label?.displayName === 'Marta Lemma') ?? contacts[0];
    const conv = await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/messaging/conversations/direct`, { recipientUserId: teacher.userId, studentId: abel.id });
    const id = conv.summary?.id ?? conv.id;
    await say(ctx.phone(21), id, 'Good morning teacher. Abel will be away on Thursday for a medical check. Can he get the homework by message?');
    await say(ctx.as('t5a'), id, 'Good morning. Thank you for telling me. I will keep the fractions worksheet for him; it is also in the library.');
    await say(ctx.phone(21), id, 'Thank you very much.');
    // a second family, a second subject teacher
    const beza = ctx.students['Beza Bekele'];
    const cb = list(await c.ok(ctx.phone(22), 'GET', `/schools/${sid}/messaging/contacts?studentId=${beza.id}`));
    const maths = cb.find((x) => x.label?.displayName === 'Rahel Abebe') ?? cb[0];
    const conv2 = await c.ok(ctx.phone(22), 'POST', `/schools/${sid}/messaging/conversations/direct`, { recipientUserId: maths.userId, studentId: beza.id });
    await say(ctx.phone(22), conv2.summary?.id ?? conv2.id, 'Could Beza have some extra practice with fractions?');
  });

  await ctx.step('class groups: parents of 5A and students of 5A', async () => {
    const lead = ctx.as('t5a');
    const groups = list(await c.ok(lead, 'GET', `/schools/${sid}/messaging/groups`));
    if (groups.length) return;
    const parents = await c.ok(lead, 'POST', `/schools/${sid}/messaging/groups`, { kind: 'CLASS_PARENTS', classId: ctx.classes['5A'].id, title: '5A families' });
    await say(lead, parents.id, 'Welcome to the 5A families group. I will post the weekly plan here every Sunday evening.');
    await say(ctx.phone(25), parents.id, 'Thank you teacher.');
    const kids = await c.ok(lead, 'POST', `/schools/${sid}/messaging/groups`, { kind: 'CLASS_STUDENTS', classId: ctx.classes['5A'].id, title: '5A class chat' });
    await say(lead, kids.id, 'Hello 5A! Share one thing you learned this week.');
    const who = studentAs('Hana Alemu');
    if (who) await say(who, kids.id, 'I learned that plants need light and water.');
    await c.ok(ctx.as('admin'), 'POST', `/schools/${sid}/messaging/groups`, { kind: 'SCHOOL_STAFF', title: 'Staff room' }).then((g) => say(ctx.as('admin'), g.id, 'Staff meeting on Friday after the last lesson.'));
  });

  await ctx.step('a teacher and a student write to each other, two students write to each other', async () => {
    const lead = ctx.as('t5a');
    const dawit = ctx.students['Dawit Haile'];
    const hana = ctx.students['Hana Alemu'];
    const mine = list(await c.ok(ctx.as('t5a'), 'GET', '/me/conversations'));
    if (mine.some((x) => x.type === 'DIRECT' && x.counterpart?.actingAs === 'STUDENT')) return;
    const conv = await c.ok(lead, 'POST', `/schools/${sid}/messaging/conversations/direct`, { recipientUserId: dawit.id });
    const id = conv.summary?.id ?? conv.id;
    await say(lead, id, 'Dawit, please bring your reading log tomorrow.');
    const who = studentAs('Dawit Haile');
    if (who) await say(who, id, 'Yes teacher, I will.');
    if (who && hana) {
      const sc = await c.call(who, 'POST', `/schools/${sid}/messaging/conversations/direct`, { recipientUserId: hana.id });
      if (sc.status < 300) await say(who, sc.body.summary?.id ?? sc.body.id, 'Do you want to practise fractions together at break?');
    }
  });
}

export async function seedAnnouncements(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Announcements');
  await ctx.step('announcements: school-wide, asking for a confirmation, urgent, for one class, to students, scheduled and draft', async () => {
    const existing = list(await c.ok(admin, 'GET', `/schools/${sid}/announcements?limit=50`));
    if (existing.length) return;
    const post = (who, body) => c.ok(who, 'POST', `/schools/${sid}/announcements`, body);
    const everyone = [{ type: 'SCHOOL', roles: ['GUARDIAN', 'STAFF'] }];
    await post(admin, { title: 'Welcome to the new term', body: 'Classes run Monday to Friday from 8:00. Please check the timetable in the app.', type: 'NORMAL', mode: 'PUBLISH', audiences: everyone });
    const parents = await post(admin, { title: 'Parents meeting on Friday', body: 'We would like to meet every family on Friday at 15:00 in the main hall. Please confirm that you have read this.', type: 'IMPORTANT', requiresAcknowledgement: true, mode: 'PUBLISH', audiences: [{ type: 'SCHOOL', roles: ['GUARDIAN'] }] });
    await post(admin, { title: 'Water supply interrupted this afternoon', body: 'The water will be off from 13:00 to 16:00. Children should bring a bottle from home.', type: 'URGENT', mode: 'PUBLISH', audiences: [{ type: 'SCHOOL', roles: ['GUARDIAN', 'STAFF'] }] });
    await post(ctx.as('t5a'), { title: '5A: bring a reading book', body: 'On Monday every child needs a reading book for the library lesson.', type: 'NORMAL', mode: 'PUBLISH', audiences: [{ type: 'CLASS', classId: ctx.classes['5A'].id, roles: ['GUARDIAN', 'STUDENT'] }] });
    await post(admin, { title: 'For our students: sports day', body: 'Sports day is on the first Saturday of next month. Wear your sports clothes and bring water.', type: 'NORMAL', mode: 'PUBLISH', audiences: [{ type: 'GRADE_LEVEL', gradeLevelId: ctx.grade.id, roles: ['STUDENT', 'GUARDIAN'] }] });
    await post(admin, { title: 'Term 2 timetable (scheduled)', body: 'The Term 2 timetable will be published at the start of term.', type: 'NORMAL', mode: 'SCHEDULE', scheduledFor: instantAt(ctx.zone, addDays(ctx.today, 20), '08:00'), audiences: everyone });
    await post(admin, { title: 'Uniform reminder (draft)', body: 'Draft text to be completed.', type: 'NORMAL', mode: 'DRAFT', audiences: [{ type: 'SCHOOL', roles: ['GUARDIAN'] }] });
    // one family confirms the meeting announcement
    await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/announcements/${parents.id}/acknowledge`);
  });
}

export async function seedCalendar(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Calendar');
  await ctx.step('events: school day, class event, exam, a repeating assembly, parent meeting with an answer', async () => {
    const tz = ctx.zone;
    const window = `from=${encodeURIComponent(instantAt(tz, ctx.today, '00:00'))}&to=${encodeURIComponent(instantAt(tz, addDays(ctx.today, 60), '00:00'))}&sources=EVENT`;
    const seen = await c.ok(admin, 'GET', `/calendar?${window}`);
    if (JSON.stringify(seen).includes('Sports day')) return;
    const monday = nextWeekday(addDays(ctx.today, 1), 1);
    const friday = nextWeekday(addDays(ctx.today, 1), 5);
    await c.ok(admin, 'POST', `/schools/${sid}/events`, { eventType: 'SCHOOL_EVENT', scope: 'SCHOOL', title: 'Sports day', description: 'All classes. Bring water and wear sports clothes.', location: 'School field', timeZone: tz, allDay: true, startDate: addDays(ctx.today, 18), endDate: addDays(ctx.today, 18), rsvpEnabled: true }, { idem: true });
    await c.ok(admin, 'POST', `/schools/${sid}/events`, { eventType: 'OTHER', scope: 'SCHOOL', title: 'Morning assembly', description: 'Every Monday.', location: 'Main hall', timeZone: tz, startAt: instantAt(tz, monday, '07:45'), endAt: instantAt(tz, monday, '08:00'), recurrenceRule: 'FREQ=WEEKLY;BYDAY=MO;COUNT=12' }, { idem: true });
    await c.ok(ctx.as('t5a'), 'POST', `/schools/${sid}/events`, { eventType: 'CLASS_EVENT', scope: 'CLASS', classId: ctx.classes['5A'].id, title: '5A trip to the botanical garden', description: 'Packed lunch. Back by 14:00.', location: 'Botanical garden', timeZone: tz, startAt: instantAt(tz, friday, '09:00'), endAt: instantAt(tz, friday, '13:30'), rsvpEnabled: true }, { idem: true });
    await c.ok(ctx.as('t5a'), 'POST', `/schools/${sid}/events`, { eventType: 'EXAM', scope: 'CLASS', classId: ctx.classes['5A'].id, title: 'Mathematics term exam', location: 'Room 5A', timeZone: tz, startAt: instantAt(tz, addDays(friday, 7), '08:00'), endAt: instantAt(tz, addDays(friday, 7), '09:30') }, { idem: true });
    const meeting = await c.ok(ctx.as('t5a'), 'POST', `/schools/${sid}/events`, {
      eventType: 'PARENT_MEETING', title: 'Parent meeting about Abel', timeZone: tz, startAt: instantAt(tz, addDays(friday, 3), '15:00'), endAt: instantAt(tz, addDays(friday, 3), '15:20'), allDay: false, rsvpEnabled: true, regardingStudentId: ctx.students['Abel Tesfaye'].id,
    }, { idem: true });
    await c.ok(ctx.phone(21), 'PUT', `/events/${meeting.id}/rsvp`, { status: 'YES' });
    await c.ok(ctx.as('t5a'), 'POST', '/me/events', { title: 'Marking reminder', timeZone: tz, startAt: instantAt(tz, addDays(ctx.today, 2), '16:00'), endAt: instantAt(tz, addDays(ctx.today, 2), '17:00') }, { idem: true });
  });
}
