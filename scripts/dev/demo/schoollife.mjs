// Consent decisions, points and badges, the class feed (posts with pictures, a story, comments, reactions, contributions waiting
// for approval).
import { addDays, instantAt } from './dates.mjs';
import { makePng, uploadMedia } from '../lib/files.mjs';
import { STUDENTS } from './cast.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedConsent(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Consent');
  await ctx.step('picture and participation consent: granted for most, one refused, one withdrawn', async () => {
    const media = await c.ok(null, 'GET', `/policies/MEDIA_PUBLICATION?schoolId=${sid}&lang=en`);
    const part = await c.ok(null, 'GET', `/policies/ACCOUNT_PARTICIPATION?schoolId=${sid}&lang=en`);
    ctx.policies = { media, participation: part };
    const probe = ctx.students['Beza Bekele'];
    const done = await c.ok(admin, 'GET', `/schools/${sid}/students/${probe.id}/consents`);
    if ((done.records ?? list(done)).length) return;
    // a family gives one decision itself, in the app
    const abel = ctx.students['Abel Tesfaye'];
    await c.ok(ctx.phone(21), 'POST', '/me/consents', { consentType: 'MEDIA_PUBLICATION', decision: 'GRANTED', policyVersionId: media.versionId, studentId: abel.id, schoolId: sid });
    await c.ok(ctx.phone(21), 'POST', '/me/consents', { consentType: 'ACCOUNT_PARTICIPATION', decision: 'GRANTED', policyVersionId: part.versionId, studentId: abel.id, schoolId: sid });
    const refused = new Set(['Chala Girma']);
    const withdrawn = new Set(['Fikru Mulugeta']);
    for (const [name, st] of Object.entries(ctx.students)) {
      if (name === 'Abel Tesfaye') continue;
      const record = (consentType, decision, versionId) =>
        c.ok(admin, 'POST', `/schools/${sid}/students/${st.id}/consents`, { consentType, decision, method: 'PAPER_RECORDED_BY_SCHOOL', guardianName: 'Parent or guardian (signed form)', policyVersionId: versionId });
      await record('ACCOUNT_PARTICIPATION', 'GRANTED', part.versionId);
      if (withdrawn.has(name)) {
        await record('MEDIA_PUBLICATION', 'GRANTED', media.versionId);
        await record('MEDIA_PUBLICATION', 'WITHDRAWN', media.versionId);
      } else await record('MEDIA_PUBLICATION', refused.has(name) ? 'DENIED' : 'GRANTED', media.versionId);
    }
  });
}

export async function seedPoints(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Points and badges');
  await ctx.step('points: the whole class, single students, a needs-work point, one undone, a manual badge, home points', async () => {
    const t = ctx.as('t5a');
    const classA = ctx.classes['5A'];
    const board = await c.ok(t, 'GET', `/schools/${sid}/students/${ctx.students['Abel Tesfaye'].id}/points`);
    if (JSON.stringify(board).includes('"points"') && (board.school?.totalPoints ?? board.school?.total ?? 0) > 0) return;
    const cats = list(await c.ok(t, 'GET', `/schools/${sid}/point-categories?classId=${classA.id}`));
    const positive = cats.filter((x) => x.active !== false && x.polarity === 'POSITIVE');
    const needs = cats.find((x) => x.active !== false && x.polarity === 'NEEDS_WORK');
    const names = STUDENTS['5A'].map(([g, f]) => ctx.students[`${g} ${f}`]);
    await c.ok(t, 'POST', `/schools/${sid}/classes/${classA.id}/points/awards`, { categoryId: positive[0].id, wholeClass: true, clientOpId: crypto.randomUUID(), note: 'Quiet and ready after break.' });
    for (let i = 0; i < 18; i++) {
      await c.ok(t, 'POST', `/schools/${sid}/classes/${classA.id}/points/awards`, { categoryId: positive[i % positive.length].id, studentIds: [names[(i * 5) % names.length].id], clientOpId: crypto.randomUUID() });
    }
    if (needs) await c.ok(t, 'POST', `/schools/${sid}/classes/${classA.id}/points/awards`, { categoryId: needs.id, studentIds: [names[2].id], clientOpId: crypto.randomUUID(), note: 'Talking during the reading time.' });
    const undone = await c.ok(t, 'POST', `/schools/${sid}/classes/${classA.id}/points/awards`, { categoryId: positive[1].id, studentIds: [names[3].id], clientOpId: crypto.randomUUID() });
    const tx = undone.transactions?.[0]?.id;
    if (tx) await c.call(t, 'POST', `/schools/${sid}/points/transactions/${tx}/reverse`, {});
    // class B too
    const classB = ctx.classes['5B'];
    const catsB = list(await c.ok(ctx.as('t5b'), 'GET', `/schools/${sid}/point-categories?classId=${classB.id}`)).filter((x) => x.polarity === 'POSITIVE' && x.active !== false);
    const namesB = STUDENTS['5B'].map(([g, f]) => ctx.students[`${g} ${f}`]);
    for (let i = 0; i < 8; i++) await c.ok(ctx.as('t5b'), 'POST', `/schools/${sid}/classes/${classB.id}/points/awards`, { categoryId: catsB[i % catsB.length].id, studentIds: [namesB[i].id], clientOpId: crypto.randomUUID() });
    // a manual badge for one student
    const badges = list(await c.ok(t, 'GET', `/schools/${sid}/badges`));
    const manual = badges.find((b) => b.criteriaType === 'MANUAL');
    if (manual) await c.call(t, 'POST', `/schools/${sid}/students/${names[0].id}/badges`, { badgeId: manual.id });
    // a family awards home points to its own child (kept apart from school points)
    const homeCats = await c.call(ctx.phone(21), 'GET', `/schools/${sid}/students/${names[0].id}/home-point-categories`);
    if (homeCats.status === 200 && list(homeCats.body).length) {
      await c.call(ctx.phone(21), 'POST', `/schools/${sid}/students/${names[0].id}/home-points`, { categoryId: list(homeCats.body)[0].id, clientOpId: crypto.randomUUID(), note: 'Helped with the little ones.' });
    }
  });
}

export async function seedFeed(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Feed and story');
  const classA = ctx.classes['5A'];
  const lead = ctx.as('t5a');
  const consented = ['Abel Tesfaye', 'Beza Bekele', 'Dawit Haile', 'Hana Alemu'];
  const idsOf = (names) => names.map((n) => ctx.students[n].id);
  const picture = (seed, extra) => makePng({ seed, ...extra });

  await ctx.step('class posts: an activity with pictures, an achievement, a draft, a scheduled post; comments and reactions', async () => {
    const mine = list(await c.ok(lead, 'GET', `/schools/${sid}/my-posts`));
    if (mine.length) return;
    const up = (seed, extra) => uploadMedia(c, lead, { purpose: 'POST', contextType: 'CLASS', contextId: classA.id, filename: `class-${seed}.png`, mimeType: 'image/png', bytes: picture(seed, extra) });
    const m1 = await up(1, { sky: '#cfe8ff', hill: '#5cb85c', accent: '#7c3aed' });
    const m2 = await up(2, { sky: '#ffe9c7', hill: '#8bc34a', accent: '#ef6c00' });
    const garden = await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/posts`, {
      body: 'Our scientists planted bean seeds today. We will measure them every Friday for two weeks.', postType: 'ACTIVITY', mode: 'PUBLISH', commentsEnabled: true,
      media: [{ mediaId: m1, caption: 'Seeds in the classroom garden' }, { mediaId: m2, caption: 'Watering day' }], studentIds: idsOf(consented),
    });
    await c.ok(lead, 'PUT', `/schools/${sid}/posts/${garden.id}/pin`);
    const win = await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/posts`, { body: 'Well done to everybody for finishing the reading challenge!', postType: 'ACHIEVEMENT', mode: 'PUBLISH', commentsEnabled: true });
    await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/posts`, { body: 'Reminder: bring a reading book on Monday.', postType: 'POST', mode: 'PUBLISH', commentsEnabled: false });
    await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/posts`, { body: 'Draft: photos from the library visit.', postType: 'ACTIVITY', mode: 'DRAFT' });
    await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/posts`, { body: 'Science fair next week: every child shows one experiment.', postType: 'POST', mode: 'SCHEDULE', scheduledFor: instantAt(ctx.zone, addDays(ctx.today, 4), '07:30') });
    await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/posts/${garden.id}/comments`, { body: 'Abel talked about nothing else at dinner. Thank you!' });
    await c.ok(ctx.phone(25), 'POST', `/schools/${sid}/posts/${garden.id}/comments`, { body: 'Lovely photos.' });
    await c.ok(ctx.phone(21), 'PUT', `/schools/${sid}/posts/${garden.id}/reaction`, { reaction: 'HEART' });
    await c.ok(ctx.phone(22), 'PUT', `/schools/${sid}/posts/${win.id}/reaction`, { reaction: 'CLAP' });
    await c.ok(ctx.as('t5a'), 'PUT', `/schools/${sid}/posts/${win.id}/reaction`, { reaction: 'STAR' });
    if (ctx.codes['Abel Tesfaye']) await c.ok(`student:${ctx.codes['Abel Tesfaye']}`, 'POST', `/schools/${sid}/posts/${garden.id}/comments`, { body: 'My bean has a tiny root!' });
  });

  await ctx.step('a class story', async () => {
    const stories = await c.call(lead, 'GET', `/schools/${sid}/classes/${classA.id}/stories`);
    if (stories.status === 200 && list(stories.body).length) return;
    const m = await uploadMedia(c, lead, { purpose: 'STORY', contextType: 'CLASS', contextId: classA.id, filename: 'story.png', mimeType: 'image/png', bytes: picture(3, { sky: '#e8d5ff', hill: '#66bb6a', accent: '#0ea5e9' }) });
    await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/stories`, { caption: 'Reading corner this morning', mediaId: m, studentIds: idsOf(['Abel Tesfaye', 'Hana Alemu']) });
  });

  await ctx.step('contributions from a family (one approved, one waiting) and a student (waiting)', async () => {
    const pending = list(await c.ok(lead, 'GET', `/schools/${sid}/contributions/pending`));
    if (pending.length) return;
    const first = await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/classes/${classA.id}/contributions`, { body: 'Abel showing his bean seedling at home.', studentIds: [ctx.students['Abel Tesfaye'].id] });
    await c.ok(lead, 'POST', `/schools/${sid}/contributions/${first.id}/approve`);
    await c.ok(ctx.phone(25), 'POST', `/schools/${sid}/classes/${classA.id}/contributions`, { body: 'Ilham brought a plant from our garden for the class.', studentIds: [ctx.students['Ilham Yusuf'].id] });
    if (ctx.codes['Dawit Haile']) {
      await c.ok(`student:${ctx.codes['Dawit Haile']}`, 'POST', `/schools/${sid}/classes/${classA.id}/contributions`, { body: 'I made a poster about the water cycle.' });
    }
  });

  await ctx.step('a school-wide post with a picture and a school story', async () => {
    const admin = ctx.as('admin');
    const have = list(await c.ok(admin, 'GET', `/schools/${sid}/feed?limit=5`));
    if (have.length) return;
    const m = await uploadMedia(c, admin, { purpose: 'POST', contextType: 'SCHOOL', contextId: sid, filename: 'school.png', mimeType: 'image/png', bytes: picture(5, { sky: '#d8ecff', hill: '#43a047', accent: '#7c3aed' }) });
    await c.ok(admin, 'POST', `/schools/${sid}/posts`, { body: 'Welcome back to Sunrise Demo Academy! Term 1 exams start in January. Please read the announcements and the timetable.', postType: 'POST', mode: 'PUBLISH', commentsEnabled: true, media: [{ mediaId: m, caption: 'Our school building' }], confirmNoUnconsentedStudents: true });
    const sm = await uploadMedia(c, admin, { purpose: 'STORY', contextType: 'SCHOOL', contextId: sid, filename: 'school-story.png', mimeType: 'image/png', bytes: picture(6, { sky: '#ffe3c2', hill: '#7cb342', accent: '#ef6c00' }) });
    await c.ok(admin, 'POST', `/schools/${sid}/stories`, { caption: 'Sports day is coming', mediaId: sm, confirmNoUnconsentedStudents: true });
  });
}
