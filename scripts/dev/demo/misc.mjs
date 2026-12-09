// Student numbers and ID cards, the tutor directory (a family member who tutors: profile, documents, verification, listing,
// search), data requests, a report and a safeguarding concern.
import { makePdf, makePng, uploadMedia } from '../lib/files.mjs';
import { STUDENTS } from './cast.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedIdCards(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Student numbers and ID cards');
  await ctx.step('number format, numbers for every student, a card template and four cards', async () => {
    const formats = list(await c.ok(admin, 'GET', `/schools/${sid}/student-number-formats`));
    if (!formats.some((f) => f.active)) await c.ok(admin, 'POST', `/schools/${sid}/student-number-formats`, { prefix: 'SDA', includeYear: true, seqWidth: 4, checkDigit: true });
    const dry = await c.ok(admin, 'POST', `/schools/${sid}/student-numbers/generation`, { dryRun: true });
    if (dry.total > 0) await c.ok(admin, 'POST', `/schools/${sid}/student-numbers/generation`, { dryRun: false, expectedCount: dry.total });
    const templates = list(await c.ok(admin, 'GET', `/schools/${sid}/id-card-templates`));
    let template = templates.find((t) => t.name === 'Student card');
    template ??= await c.ok(admin, 'POST', `/schools/${sid}/id-card-templates`, {
      name: 'Student card', subjectType: 'STUDENT', showsPhoto: true, showsQr: true, validityMonths: 12,
      layout: { size: 'CR80', fields: ['NAME', 'CLASS', 'STUDENT_NUMBER', 'VALID_UNTIL', 'SCHOOL_NAME'], accent: 'PRIMARY', showLogo: true },
    });
    const have = list(await c.ok(admin, 'GET', `/schools/${sid}/id-cards?subjectType=STUDENT&limit=5`));
    if (have.length) return;
    for (const name of ['Abel Tesfaye', 'Beza Bekele', 'Hana Alemu', 'Samson Bekele']) {
      const st = ctx.students[name];
      const photo = await uploadMedia(c, admin, { purpose: 'ID_PHOTO', contextType: 'SCHOOL', contextId: sid, filename: 'id-photo.png', mimeType: 'image/png', bytes: makePng({ width: 480, height: 600, seed: name.length, sky: '#e9e3ff', hill: '#b39ddb', accent: '#7c3aed' }) });
      await c.ok(admin, 'POST', `/schools/${sid}/students/${st.id}/id-cards`, { templateId: template.id, photoMediaId: photo });
    }
  });
}

export async function seedTutor(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  const tutor = ctx.phone(29); // Meseret Alemu, mother of two pupils, also gives lessons
  ctx.area('Tutor directory');
  await ctx.step('a parent builds a tutor profile, uploads documents and is verified; the listing is approved and found by search', async () => {
    const cap = await c.ok(tutor, 'GET', '/tutors/capabilities');
    if (cap.hasProfile) {
      const me = await c.ok(tutor, 'GET', '/tutors/me');
      if (me.listingStatus === 'LISTED') return;
    }
    let me;
    if (!cap.hasProfile) {
      me = await c.ok(tutor, 'POST', '/tutors/me', { adultConfirmed: true, countryCode: ctx.country.code, headline: 'Patient mathematics and English tutor for grades 4 to 8', bio: 'Former primary teacher. I help children understand fractions, reading and writing at their own pace. Lessons at home or online.', yearsExperience: 9 });
    } else me = await c.ok(tutor, 'GET', '/tutors/me');
    await c.ok(tutor, 'PUT', '/tutors/me/subjects', { subjects: ['Mathematics', 'English'] });
    await c.ok(tutor, 'PUT', '/tutors/me/languages', { languages: [{ languageCode: 'am', proficiency: 'NATIVE' }, { languageCode: 'en', proficiency: 'FLUENT' }] });
    const areas = (await c.ok(tutor, 'GET', '/tutor-directory/areas')).areas ?? [];
    if (areas.length) await c.ok(tutor, 'PUT', '/tutors/me/locations', { locations: [{ areaId: areas[0].id, neighbourhood: 'Near the market', primary: true }] });
    await c.ok(tutor, 'PUT', '/tutors/me/availability', { slots: [1, 3, 5].map((d) => ({ dayOfWeek: d, startTime: '16:00', endTime: '19:00', active: true })) });
    await c.ok(tutor, 'PATCH', '/tutors/me/directory', { teachesOnline: true, teachesInPerson: true, serviceRadiusKm: 5, ageGroups: ['PRIMARY', 'LOWER_SECONDARY'], rateFromMinor: 25000, currencyCode: ctx.country.currencyCode, rateUnit: 'HOUR', acceptingLearners: true });
    const doc = await uploadMedia(c, tutor, { purpose: 'VERIFICATION_DOC', contextType: 'USER', contextId: me.userId ?? (await c.ok(tutor, 'GET', '/me')).id, filename: 'certificate.pdf', mimeType: 'application/pdf', bytes: makePdf('Teaching certificate (invented)', ['Issued to the holder for the demo.']) });
    await c.ok(tutor, 'POST', '/tutors/me/qualifications', { title: 'Primary teaching diploma', type: 'DIPLOMA', institution: 'Demo Teachers College', yearAwarded: 2014 });
    const verification = await c.ok(tutor, 'GET', '/tutors/me/verification');
    let first = true;
    for (const req of verification.requirements ?? []) {
      if (!req.requiresDocument) continue;
      const mediaId = first ? doc : await uploadMedia(c, tutor, { purpose: 'VERIFICATION_DOC', contextType: 'USER', contextId: me.userId ?? (await c.ok(tutor, 'GET', '/me')).id, filename: `${req.code}.pdf`, mimeType: 'application/pdf', bytes: makePdf(`${req.name} (invented)`, ['Demo document.']) });
      first = false;
      await c.ok(tutor, 'PUT', `/tutors/me/verification/documents/${req.code}`, { mediaId });
    }
    const submitted = await c.ok(tutor, 'POST', '/tutors/me/verification/submit');
    const requestId = submitted.requestId ?? verification.requestId;
    const pending = list(await c.ok(P, 'GET', '/platform/tutors/verification-requests'));
    const req = pending.find((r) => r.requestId === requestId) ?? pending[0];
    req.id = req.requestId;
    const detail = await c.ok(P, 'GET', `/platform/tutors/verification-requests/${req.id}`);
    for (const d of detail.documents ?? []) await c.ok(P, 'PUT', `/platform/tutors/verification-requests/${req.id}/documents/${d.requirementCode}`, { decision: 'ACCEPTED' });
    for (const q of detail.qualifications ?? []) await c.ok(P, 'PUT', `/platform/tutors/verification-requests/${req.id}/qualifications/${q.id}`, { decision: 'ACCEPTED' });
    await c.ok(P, 'POST', `/platform/tutors/verification-requests/${req.id}/decision`, { decision: 'VERIFY', note: 'Documents checked (demo).' });
    await c.ok(tutor, 'POST', '/tutors/me/listing/submit');
    const reviews = list(await c.ok(P, 'GET', '/platform/tutors/listing-reviews'));
    const listing = reviews[0];
    if (!listing) throw new Error('no listing waiting for review');
    await c.ok(P, 'POST', `/platform/tutors/${listing.tutorId}/listing/decision`, { decision: 'APPROVE', contentRev: listing.contentRev });
    const found = await c.ok(ctx.phone(21), 'GET', '/tutor-directory/search?q=mathematics');
    if (!list(found).length && !(found.tutors ?? []).length) ctx.out.notes.push('The tutor directory search found nobody right after approval.');
  });
}

export async function seedGovernance(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Data requests, reports and a safeguarding concern');
  await ctx.step('data requests: a family asks for an export of its data and for a child\'s erasure (waiting for the school)', async () => {
    const admin = ctx.as('admin');
    const pending = list(await c.ok(admin, 'GET', `/schools/${sid}/data-governance/requests?pending=false`));
    if (pending.length) return;
    const g2 = ctx.phone(22);
    await c.ok(g2, 'POST', '/me/data-requests', { type: 'EXPORT' });
    const g5 = ctx.phone(25);
    await c.ok(g5, 'POST', '/me/data-requests', { type: 'ERASURE', subjectUserId: ctx.students['Hiwot Yusuf'].id });
  });

  await ctx.step('a family reports a post and a comment (open cases in the moderation queue)', async () => {
    const mine = list(await c.ok(ctx.as('t5a'), 'GET', `/schools/${sid}/my-posts`));
    const post = mine.find((p) => p.status === 'PUBLISHED');
    if (!post) throw new Error('no published post to report');
    await c.ok(ctx.phone(22), 'POST', '/moderation/reports', { targetType: 'POST', targetId: post.id, reasonCode: 'PRIVACY', details: 'I am not sure my child may appear in this photo. Please check the consent (demo report).' });
    // a comment on that post is reported by another family
    const garden = mine.find((p) => p.postType === 'ACTIVITY' && p.status === 'PUBLISHED');
    const comments = list(await c.ok(ctx.phone(22), 'GET', `/schools/${sid}/posts/${garden.id}/comments`));
    const target = comments.find((x) => !x.mine) ?? comments[0];
    if (target) await c.ok(ctx.phone(22), 'POST', '/moderation/reports', { targetType: 'POST_COMMENT', targetId: target.id, reasonCode: 'SPAM', details: 'This looks unrelated to the post (demo report).' });
  });

  await ctx.step('a safeguarding concern raised by a teacher (only the lead can read it)', async () => {
    const have = await c.call(ctx.as('lead'), 'GET', `/schools/${sid}/safeguarding/incidents`);
    if (have.status === 200 && list(have.body).length) return;
    await c.ok(ctx.as('t5b'), 'POST', `/schools/${sid}/safeguarding/concerns`, {
      category: 'WELLBEING', severity: 'MEDIUM', concernedStudentId: ctx.students['Yonas Girma'].id,
      narrative: 'A teacher noticed that a pupil seemed unusually quiet for a week. The counsellor will talk with the family (invented demo text).',
    });
  });
  void STUDENTS;
}
