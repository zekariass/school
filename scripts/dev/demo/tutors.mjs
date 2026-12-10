// The tutor directory, end to end (M25 to M27c): the platform's configuration for it (switches, the TUTOR_PRO price of the default
// country, the trial), three demo tutors with their own accounts in the three states a visitor meets, the family notice and a first
// inquiry with a reply. Everything goes through the public API (the one payment step uses the local-only simulated checkout control).
//
//   - Dagim Tilahun   ACTIVE      verified, listing approved, terms accepted, first period PAID through the simulated provider
//   - Tinsae Berhanu  TRIALING    verified, listing approved, terms accepted, free trial started
//   - Meseret Alemu   not listed  a guardian of two pupils who also tutors: verified and approved, but she has not subscribed yet, so
//                                 she is not in the directory: try the trial or the payment yourself from her account
//
// All names and numbers are invented (local test range). The demo database is its own platform, so the switches below are the demo's only.
import { makePdf, uploadMedia } from '../lib/files.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

/** Platform settings for the directory (the demo database is its own platform). `tutor_directory.enabled` is also set by setupPlatform. */
const SETTINGS = [
  ['tutor_directory.enabled', true],
  // a trial long enough to explore the screens (the default is 14 days; 1 to 90 allowed)
  ['tutor_listing.trial_days', 30],
];

/** The monthly TUTOR_PRO price of the default country, in its own currency (a platform administrator edits it in the console). */
const PRICE_MINOR = 29900;

/** Phone numbers of the tutors are 41, 42 (the cast keeps 29 for the guardian who also tutors). */
export const TUTORS = {
  active: {
    n: 41, name: 'Dagim Tilahun', login: 'Tutor, subscription ACTIVE (paid)',
    headline: 'Mathematics and science tutor for grades 3 to 8', bio: 'Former secondary school teacher. I explain fractions, ratios and basic science with everyday examples. Lessons at your home or online; a parent is always present for children (invented demo profile).',
    years: 7, subjects: ['Mathematics', 'Science'], languages: [['am', 'NATIVE'], ['en', 'FLUENT']], ages: ['PRIMARY', 'LOWER_SECONDARY'],
    online: true, inPerson: true, radius: 8, rate: 30000, qualification: { title: 'Bachelor of Education (Mathematics)', type: 'DEGREE', institution: 'Demo Teachers University', yearAwarded: 2017 },
    days: [2, 4, 6], plan: 'PAID',
  },
  trial: {
    n: 42, name: 'Tinsae Berhanu', login: 'Tutor, subscription TRIALING (free trial)',
    headline: 'English and Amharic reading and writing coach', bio: 'I help children and adults read with confidence and write clear sentences. Short, friendly online lessons (invented demo profile).',
    years: 4, subjects: ['English', 'Amharic'], languages: [['am', 'NATIVE'], ['en', 'FLUENT']], ages: ['PRIMARY', 'UPPER_SECONDARY', 'ADULT'],
    online: true, inPerson: false, radius: null, rate: 20000, qualification: { title: 'Certificate in teaching English', type: 'CERTIFICATE', institution: 'Demo Language Institute', yearAwarded: 2021 },
    days: [1, 3], plan: 'TRIAL',
  },
  guardian: {
    n: 29, name: null, login: 'Guardian who also tutors (listed, no subscription yet: hidden from the directory)',
    headline: 'Patient mathematics and English tutor for grades 4 to 8', bio: 'Former primary teacher. I help children understand fractions, reading and writing at their own pace. Lessons at home or online (invented demo profile).',
    years: 9, subjects: ['Mathematics', 'English'], languages: [['am', 'NATIVE'], ['en', 'FLUENT']], ages: ['PRIMARY', 'LOWER_SECONDARY'],
    online: true, inPerson: true, radius: 5, rate: 25000, qualification: { title: 'Primary teaching diploma', type: 'DIPLOMA', institution: 'Demo Teachers College', yearAwarded: 2014 },
    days: [1, 3, 5], plan: 'NONE',
  },
};

export async function seedTutors(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  ctx.area('Tutor directory (listing price, three tutors, an inquiry)');

  await ctx.step('platform: tutor directory switched on, trial length, TUTOR_PRO price of the default country', async () => {
    for (const [key, value] of SETTINGS) await c.ok(P, 'PUT', '/platform/settings', { key, value, scope: { type: 'PLATFORM' } });
    const country = ctx.country.code;
    const prices = (await c.ok(P, 'GET', `/platform/billing/plans/TUTOR_PRO/prices?countryCode=${country}`)).prices ?? [];
    if (prices.some((p) => p.kind === 'STANDARD' && p.state === 'CURRENT')) return;
    await c.ok(P, 'POST', '/platform/billing/plans/TUTOR_PRO/prices', { countryCode: country, currencyCode: ctx.country.currencyCode, amountMinor: PRICE_MINOR, kind: 'STANDARD' }, { idem: true });
  });

  const ids = {};
  for (const key of ['active', 'trial', 'guardian']) {
    const t = TUTORS[key];
    const phone = ctx.phone(t.n);
    ctx.out.logins.push({
      role: t.login, who: t.name ?? 'Meseret Alemu', phone, where: key === 'guardian' ? '/en/tutor and /en/family' : '/en/tutor',
    });
    await ctx.step(`${t.name ?? 'Meseret Alemu'}: profile, documents, verification, terms, listing approved`, async () => {
      ids[key] = await buildTutor(ctx, phone, t);
    });
  }

  await ctx.step('Dagim Tilahun: first listing period paid with the simulated provider (subscription ACTIVE)', async () => {
    const who = ctx.phone(TUTORS.active.n);
    let sub = await c.ok(who, 'GET', '/tutors/me/listing-subscription');
    if (sub.state === 'ACTIVE') return;
    const invoice = await c.ok(who, 'POST', '/tutors/me/listing-subscription/invoices', undefined, { idem: true });
    const started = await c.ok(who, 'POST', '/payments', { payableType: 'PLATFORM_INVOICE', payableId: invoice.id, providerCode: 'SIMULATED' }, { idem: true });
    const ref = started.checkoutUrl?.split('/').pop();
    const r = await c.call(who, 'POST', `/dev/simulated-payments/${ref}/succeed`);
    if (r.status >= 300) throw new Error(`the local simulated checkout control answered ${r.status} (is the API the local profile built from this branch?)`);
    await c.ok(who, 'POST', `/payments/${started.id}/confirm`);
    // the payment is applied by a listener of the payment event, a moment after the confirmation
    for (let i = 0; i < 30 && sub.state !== 'ACTIVE'; i++) {
      await new Promise((r) => setTimeout(r, 500));
      sub = await c.ok(who, 'GET', '/tutors/me/listing-subscription');
    }
    if (sub.state !== 'ACTIVE') throw new Error(`the listing subscription is ${sub.state} after the payment, not ACTIVE`);
  });

  await ctx.step('Tinsae Berhanu: free trial started (subscription TRIALING)', async () => {
    const who = ctx.phone(TUTORS.trial.n);
    const sub = await c.ok(who, 'GET', '/tutors/me/listing-subscription');
    if (sub.state === 'TRIALING') return;
    await c.ok(who, 'POST', '/tutors/me/listing-subscription/trial');
  });

  await ctx.step('a family finds Dagim in the directory and starts an inquiry; he replies (two messages)', async () => {
    const family = ctx.phone(21); // Almaz Tesfaye, mother of two pupils of Sunrise Demo Academy: a verified adult through her school link
    const found = list(await c.ok(family, 'GET', '/tutor-directory/search?q=mathematics'));
    const card = found.find((x) => x.tutorId === ids.active);
    if (!card) throw new Error('the active tutor is not in the directory search of a family');
    if (!found.every((x) => x.tutorId !== ids.guardian)) throw new Error('a tutor without a subscription is in the directory');
    const mine = list(await c.ok(family, 'GET', '/tutor-inquiries?role=INQUIRER'));
    if (mine.some((i) => i.counterpart?.tutorId === ids.active && ['OPEN', 'REPLIED'].includes(i.status))) return;
    const caps = await c.ok(family, 'GET', '/tutor-inquiries/capabilities');
    if (!caps.mayInquire || !caps.familyNotice) throw new Error(`the family may not inquire (capabilities: ${JSON.stringify({ mayInquire: caps.mayInquire, notice: !!caps.familyNotice })})`);
    const started = await c.ok(family, 'POST', '/tutor-inquiries', {
      tutorId: ids.active, inquirerRole: 'PARENT', ageBand: 'PRIMARY', subjectName: 'Mathematics',
      body: 'Hello, my child is in grade 5 and finds fractions difficult. Do you have time on Tuesday or Thursday afternoons for a first lesson at our home? (invented demo message)',
      clientRequestId: crypto.randomUUID(), familyNoticeVersionId: caps.familyNotice.versionId,
    }, { idem: true });
    const inquiryId = started.summary?.id ?? started.id;
    await c.ok(ctx.phone(TUTORS.active.n), 'POST', `/tutor-inquiries/${inquiryId}/messages`, {
      body: 'Hello, thank you for writing. Tuesday at 4 pm works for me. I would like to meet you and your child first, then we can plan the lessons (invented demo message).',
      clientMessageId: crypto.randomUUID(),
    });
  });

  ctx.out.notes.push(
    'Tutor directory: sign in as Almaz Tesfaye (guardian) and open /en/tutor-directory (Dagim and Tinsae are listed, Meseret is not) and /en/tutor-inquiries (one open inquiry with a reply); as Dagim or Tinsae open /en/tutor (subscription, invoices) and /en/tutor-inquiries; as the platform administrator open /en/platform/tutors and /en/platform/billing.',
  );
}

/** Creates or completes one tutor (idempotent) and returns the tutor's user id. */
async function buildTutor(ctx, phone, t) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  // A tutor's own account has no school behind it, and the API has no self sign-up (a one-time code is only sent to a known
  // phone): the platform administrator creates it, as for any person who is not invited by a school (POST /platform/users: an
  // ACTIVE account whose phone the administrator vouches for, so the phone counts as verified, as the tutor profile requires).
  if (t.name) {
    const found = await c.call(P, 'POST', '/platform/users/lookup', { phone });
    if (found.status === 404) {
      const [givenName, ...rest] = t.name.split(' ');
      await c.ok(P, 'POST', '/platform/users', { phone, country: ctx.country.code, givenName, familyName: rest.join(' '), displayName: t.name, preferredLanguage: 'en' }, { idem: true });
    } else if (found.status >= 300) throw new Error(`lookup of ${t.name} -> ${found.status}`);
  }
  const me0 = await c.ok(phone, 'GET', '/me');
  const userId = me0.id ?? me0.userId;

  const cap = await c.ok(phone, 'GET', '/tutors/capabilities');
  if (!cap.enabled) throw new Error('the tutor directory is off for this account (tutors/capabilities.enabled is false)');
  let profile;
  if (!cap.hasProfile) {
    profile = await c.ok(phone, 'POST', '/tutors/me', { adultConfirmed: true, countryCode: ctx.country.code, headline: t.headline, bio: t.bio, yearsExperience: t.years });
  } else profile = await c.ok(phone, 'GET', '/tutors/me');

  // the tutor terms of the country in force: accepted before the listing can be submitted (and to stay contactable)
  const terms = await c.ok(phone, 'GET', '/tutors/me/terms');
  if (!terms.accepted) await c.ok(phone, 'POST', '/tutors/me/terms/accept', { versionId: terms.versionId });

  if (profile.listingStatus === 'LISTED') return userId;

  await c.ok(phone, 'PUT', '/tutors/me/subjects', { subjects: t.subjects });
  await c.ok(phone, 'PUT', '/tutors/me/languages', { languages: t.languages.map(([languageCode, proficiency]) => ({ languageCode, proficiency })) });
  const areas = (await c.ok(phone, 'GET', '/tutor-directory/areas')).areas ?? [];
  if (areas.length) await c.ok(phone, 'PUT', '/tutors/me/locations', { locations: [{ areaId: areas[0].id, neighbourhood: 'Near the market', primary: true }] });
  await c.ok(phone, 'PUT', '/tutors/me/availability', { slots: t.days.map((d) => ({ dayOfWeek: d, startTime: '16:00', endTime: '19:00', active: true })) });
  await c.ok(phone, 'PATCH', '/tutors/me/directory', {
    teachesOnline: t.online, teachesInPerson: t.inPerson, ...(t.radius ? { serviceRadiusKm: t.radius } : {}), ageGroups: t.ages,
    rateFromMinor: t.rate, currencyCode: ctx.country.currencyCode, rateUnit: 'HOUR', acceptingLearners: true,
  });

  if (profile.verificationStatus !== 'VERIFIED') {
    const doc = () => uploadMedia(c, phone, { purpose: 'VERIFICATION_DOC', contextType: 'USER', contextId: userId, filename: 'certificate.pdf', mimeType: 'application/pdf', bytes: makePdf('Teaching certificate (invented)', ['Issued to the holder for the demo.']) });
    const state = await c.ok(phone, 'GET', '/tutors/me/verification');
    if ((state.qualifications ?? []).length === 0) await c.ok(phone, 'POST', '/tutors/me/qualifications', t.qualification);
    const verification = await c.ok(phone, 'GET', '/tutors/me/verification');
    for (const req of verification.requirements ?? []) {
      if (!req.requiresDocument) continue;
      await c.ok(phone, 'PUT', `/tutors/me/verification/documents/${req.code}`, { mediaId: await doc() });
    }
    const submitted = await c.ok(phone, 'POST', '/tutors/me/verification/submit');
    const requestId = submitted.requestId ?? verification.requestId;
    const pending = list(await c.ok(P, 'GET', '/platform/tutors/verification-requests'));
    const req = pending.find((r) => r.requestId === requestId);
    if (!req) throw new Error('the verification request of the tutor is not in the platform queue');
    const detail = await c.ok(P, 'GET', `/platform/tutors/verification-requests/${req.requestId}`);
    for (const d of detail.documents ?? []) await c.ok(P, 'PUT', `/platform/tutors/verification-requests/${req.requestId}/documents/${d.requirementCode}`, { decision: 'ACCEPTED' });
    for (const q of detail.qualifications ?? []) await c.ok(P, 'PUT', `/platform/tutors/verification-requests/${req.requestId}/qualifications/${q.id}`, { decision: 'ACCEPTED' });
    await c.ok(P, 'POST', `/platform/tutors/verification-requests/${req.requestId}/decision`, { decision: 'VERIFY', note: 'Documents checked (demo).' });
  }

  await c.ok(phone, 'POST', '/tutors/me/listing/submit');
  const reviews = list(await c.ok(P, 'GET', '/platform/tutors/listing-reviews'));
  const listing = reviews.find((r) => r.tutorId === userId);
  if (!listing) throw new Error('the listing of the tutor is not waiting for review');
  await c.ok(P, 'POST', `/platform/tutors/${listing.tutorId}/listing/decision`, { decision: 'APPROVE', contentRev: listing.contentRev });
  return userId;
}
