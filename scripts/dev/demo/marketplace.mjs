// The tutor marketplace (M44 to M50), end to end, on top of the tutor directory of tutors.mjs:
//
//   - the platform's switches (marketplace, payments, group classes, home tutorials, reviews), the simulated classroom and payment
//     providers, an exchange rate for the default country's currency, a second platform administrator (two people for payouts and refunds)
//   - services, prices, weekly windows and a day off for Dagim, Tinsae and Meseret; a payout method of the country
//   - families (Almaz, Bekele, Mulu, Haile, Fatuma) with learners (a linked child, an added one), the family notice accepted
//   - lessons: one confirmed upcoming online lesson (paid through the simulated provider); four COMPLETED lessons of four different
//     families (three reviewed so Dagim's rating shows, one left for the dispute and review walk); a lesson ready to be booked in the browser
//   - a group class with two weekly times (published) and one paid enrolment
//   - home tutorials: one accepted request with the family's address, one waiting for the tutor
//   - a payout account (verified), a payout paid and one payout request waiting for finance
//
// THE ONE PIECE OF SQL (besides the payment provider of platform.mjs): a lesson can only be COMPLETED after its time has passed and
// the tutor was present, and nothing in the API moves time. For each "completed" demo lesson the seed books and pays it through the
// API as a family, moves its start (and the tutor's time block) to a few minutes ago, joins it through the API as tutor and family
// (the simulated classroom), then moves it back by whole weeks, writes the presence of the two seats (the rows a provider notice would
// write) and lets the platform's own settlement job decide it. Everything it touches is a demo row of this database; it refuses a
// database called "school". The same trick starts a lesson "now" for the walk: `node scripts/dev/seed-demo.mjs --live-lesson`.
//
// All names and numbers are invented.
import { psql } from './platform.mjs';

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);
const DAY = 24 * 60 * 60 * 1000;

/** The people added here (the rest of the cast is in cast.mjs / tutors.mjs). */
export const MARKETPLACE = {
  admin2: { n: 51, name: 'Hanna Gebremedhin', login: 'Second platform administrator (finance and manage permissions; the second person for payouts and refunds)' },
  almaz: 21, bekele: 22, mulu: 23, haile: 24, fatuma: 25, dagim: 41, tinsae: 42, meseret: 29,
};

/** Platform switches the marketplace needs locally (each also needs the permission of the signed-in administrator). */
const SETTINGS = [
  ['tutoring.enabled', true],
  ['tutoring.payments_enabled', true],
  ['tutoring.group_classes_enabled', true],
  ['tutoring.home_enabled', true],
  ['tutoring.reviews_enabled', true],
  ['classroom.provider', 'SIMULATED'],
  // the least that makes the demo's payouts possible (the default is 100.00 in the country's currency)
  ['tutoring.payout_min_minor', 10000],
];

/** ETB per US dollar, an invented rate: the classroom's cost estimate and the price floor of online lessons need one. */
const FX_RATE = 150;

export async function seedMarketplace(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  const ph = (n) => ctx.phone(n);
  const currency = ctx.country.currencyCode;
  const M = MARKETPLACE;
  ctx.area('Tutor marketplace (services, lessons, reviews, group class, home tutorial, payouts)');
  const s = (ctx.mk = { tutors: {}, learners: {}, bookings: {} });

  // ---------------------------------------------------------------------------------------------------- switches and people
  await ctx.step('platform: marketplace switches, simulated classroom, exchange rate, payout method', async () => {
    for (const [key, value] of SETTINGS) await c.ok(P, 'PUT', '/platform/settings', { key, value, scope: { type: 'PLATFORM' } });
    await c.ok(P, 'PUT', '/platform/settings', { key: `classroom.cost.fx.${currency}`, value: FX_RATE, scope: { type: 'PLATFORM' } });
    const methods = list(await c.ok(P, 'GET', '/platform/tutoring/payout-methods'));
    if (!methods.some((m) => m.code === 'DEMO_BANK')) {
      await c.ok(P, 'PUT', '/platform/tutoring/payout-methods/DEMO_BANK', { countryCode: ctx.country.code, kind: 'BANK', name: 'Demo Bank (invented)', accountPattern: '^[0-9]{10,13}$', enabled: true, sortOrder: 1 });
    }
    if (!methods.some((m) => m.code === 'DEMO_WALLET')) {
      await c.ok(P, 'PUT', '/platform/tutoring/payout-methods/DEMO_WALLET', { countryCode: ctx.country.code, kind: 'MOBILE_WALLET', name: 'Demo Wallet (invented)', accountPattern: '^[0-9]{9,12}$', enabled: true, sortOrder: 2 });
    }
  });

  await ctx.step(`${M.admin2.name}: second platform administrator`, async () => {
    const phone = ph(M.admin2.n);
    let found = await c.call(P, 'POST', '/platform/users/lookup', { phone });
    if (found.status === 404) {
      await c.ok(P, 'POST', '/platform/users', { phone, country: ctx.country.code, givenName: 'Hanna', familyName: 'Gebremedhin', displayName: M.admin2.name, preferredLanguage: 'en' }, { idem: true });
      found = await c.ok(P, 'POST', '/platform/users/lookup', { phone }).then((body) => ({ status: 200, body }));
    }
    const userId = found.body?.id ?? found.body?.userId ?? (await c.ok(phone, 'GET', '/me')).id;
    const mine = await c.call(P, 'GET', '/platform/role-assignments?userId=' + userId);
    const has = list(mine.body).some((a) => a.roleCode === 'PLATFORM_ADMIN' && (a.userId === undefined || a.userId === userId));
    if (!has) {
      const r = await c.call(P, 'POST', '/platform/role-assignments', { roleCode: 'PLATFORM_ADMIN', scope: { type: 'PLATFORM' }, userId });
      if (r.status >= 300 && r.status !== 409) throw new Error(`role assignment -> ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
    }
    ctx.out.logins.push({ role: M.admin2.login, who: M.admin2.name, phone, where: '/en/platform/marketplace' });
  });
  s.admin2 = ph(M.admin2.n);

  // ---------------------------------------------------------------------------------------------------- tutors
  const TUTORS = [
    { key: 'dagim', n: M.dagim, name: 'Dagim Tilahun', online: { desc: 'One-to-one online lessons in mathematics and science for grades 3 to 8, with worked examples from everyday life (invented demo text).', prices: [[30, 16000], [60, 30000]], notice: 4, horizon: 28, buffer: 10, format: 'VIDEO', ages: ['PRIMARY', 'LOWER_SECONDARY'] },
      home: { desc: 'I come to your home for mathematics and science lessons (invented demo text).', travel: 'I travel by minibus and arrive ten minutes early (invented demo text).', prices: [[60, 40000]], ages: ['PRIMARY', 'LOWER_SECONDARY'] },
      windows: [[1, '16:00', '19:00'], [2, '16:00', '19:00'], [3, '16:00', '19:00'], [4, '16:00', '19:00'], [5, '16:00', '19:00'], [6, '09:00', '13:00']] },
    { key: 'tinsae', n: M.tinsae, name: 'Tinsae Berhanu', online: { desc: 'Friendly online reading and writing lessons in English and Amharic (invented demo text).', prices: [[30, 12000], [60, 20000]], notice: 2, horizon: 28, buffer: 5, format: 'VIDEO', ages: ['PRIMARY', 'UPPER_SECONDARY', 'ADULT'] },
      windows: [[1, '15:00', '18:00'], [2, '15:00', '18:00'], [3, '15:00', '18:00'], [5, '15:00', '18:00']] },
    { key: 'meseret', n: M.meseret, name: 'Meseret Alemu', online: { desc: 'Patient online mathematics and English lessons for grades 4 to 8 (invented demo text).', prices: [[60, 25000]], notice: 12, horizon: 21, buffer: 10, format: 'VIDEO', ages: ['PRIMARY', 'LOWER_SECONDARY'] },
      windows: [[1, '16:00', '19:00'], [3, '16:00', '19:00'], [5, '16:00', '19:00']] },
  ];

  for (const t of TUTORS) {
    await ctx.step(`${t.name}: services, prices, weekly windows${t.key === 'dagim' ? ', a day off' : ''}`, async () => {
      const who = ph(t.n);
      const me = await c.ok(who, 'GET', '/tutors/me');
      s.tutors[t.key] = { id: me.tutorId, phone: who, name: t.name };
      await c.ok(who, 'PUT', '/tutors/me/availability', { slots: t.windows.map(([dayOfWeek, startTime, endTime]) => ({ dayOfWeek, startTime, endTime, active: true })) });
      let view = await c.ok(who, 'GET', '/tutors/me/services');
      const subjectIds = me.subjects.map((x) => x.id);
      const floorOf = (format, minutes) => view.floors?.find((f) => f.mediaFormat === format && f.durationMinutes === minutes)?.floorMinor ?? 0;
      if (!view.services.some((x) => x.deliveryMode === 'ONLINE')) {
        const o = t.online;
        await c.ok(who, 'POST', '/tutors/me/services', {
          deliveryMode: 'ONLINE', mediaFormat: o.format, subjectIds, ageGroups: o.ages, description: o.desc, minNoticeHours: o.notice, bookingHorizonDays: o.horizon, bufferMinutes: o.buffer,
          prices: o.prices.map(([durationMinutes, priceMinor]) => ({ durationMinutes, priceMinor: Math.max(priceMinor, floorOf(o.format, durationMinutes)) })),
        }, { idem: true });
      }
      if (t.home && !view.services.some((x) => x.deliveryMode === 'HOME')) {
        const locationIds = me.locations.map((l) => l.id);
        await c.ok(who, 'POST', '/tutors/me/services', {
          deliveryMode: 'HOME', subjectIds, ageGroups: t.home.ages, description: t.home.desc, travelDescription: t.home.travel, locationIds, minNoticeHours: 24, bookingHorizonDays: 28, bufferMinutes: 30,
          prices: t.home.prices.map(([durationMinutes, priceMinor]) => ({ durationMinutes, priceMinor })),
        }, { idem: true });
      }
      view = await c.ok(who, 'GET', '/tutors/me/services');
      s.tutors[t.key].online = view.services.find((x) => x.deliveryMode === 'ONLINE');
      s.tutors[t.key].home = view.services.find((x) => x.deliveryMode === 'HOME');
      if (t.key === 'dagim') {
        const off = list(await c.ok(who, 'GET', '/tutors/me/availability/exceptions'));
        if (off.length === 0) {
          const day = new Date(Date.now() + 9 * DAY).toISOString().slice(0, 10);
          await c.ok(who, 'POST', '/tutors/me/availability/exceptions', { startsOn: day, endsOn: day }, { idem: true });
        }
      }
    });
  }
  await ctx.step('listings reviewed again after the services (the services\' words are reviewed text)', async () => approveWaitingListings(ctx));

  // ---------------------------------------------------------------------------------------------------- families
  const FAMILIES = [
    { key: 'almaz', n: M.almaz, child: 'Abel', added: { firstName: 'Lulit', birthYear: 2017, birthMonth: 3 }, notice: true },
    { key: 'bekele', n: M.bekele, child: 'Beza', notice: true },
    { key: 'mulu', n: M.mulu, child: 'Liya Wolde', notice: true },
    { key: 'haile', n: M.haile, child: 'Dawit', notice: true },
    // Fatuma has not accepted the family notice and has no lesson: she books one in the browser (the first-time path)
    { key: 'fatuma', n: M.fatuma, child: 'Ilham', notice: false },
  ];
  for (const f of FAMILIES) {
    await ctx.step(`family ${f.key}: learners${f.notice ? ' and the family notice' : ' (the notice is left to accept in the browser)'}`, async () => {
      const who = ph(f.n);
      s.learners[f.key] = {};
      let have = list(await c.ok(who, 'GET', '/tutoring/learners'));
      if (!have.some((l) => l.kind === 'LINKED')) {
        const kids = (await c.ok(who, 'GET', '/me/children')).children ?? [];
        const kid = kids.find((k) => k.displayName.startsWith(f.child));
        if (!kid) throw new Error(`no linked child "${f.child}" for ${f.key}`);
        await c.ok(who, 'POST', '/tutoring/learners', { kind: 'LINKED', studentId: kid.studentId }, { idem: true });
      }
      if (f.added && !have.some((l) => l.kind === 'OWN')) await c.ok(who, 'POST', '/tutoring/learners', { kind: 'OWN', ...f.added }, { idem: true });
      have = list(await c.ok(who, 'GET', '/tutoring/learners'));
      s.learners[f.key] = { linked: have.find((l) => l.kind === 'LINKED'), own: have.find((l) => l.kind === 'OWN') };
      if (f.notice) {
        const notice = await c.ok(who, 'GET', '/tutoring/family-notice');
        if (!notice.accepted) await c.ok(who, 'POST', '/tutoring/family-notice/accept', { versionId: notice.versionId });
      }
    });
  }
  if (!s.tutors.dagim?.online) throw new Error('the marketplace needs Dagim\'s online service (the steps above failed)');

  // ---------------------------------------------------------------------------------------------------- lessons
  const dagim = s.tutors.dagim;
  const DONE = [
    { family: 'almaz', learner: 'linked', stars: 5, text: 'Dagim explained fractions with a pizza and my child finally understood. The lesson started on time and the video was clear (invented demo review).', reply: 'Thank you for the kind words and for choosing me (invented demo reply).' },
    { family: 'bekele', learner: 'linked', stars: 4, text: 'Patient and well prepared. Would like a little more practice work to take home (invented demo review).' },
    { family: 'mulu', learner: 'linked', stars: 5, text: 'Very kind with children. We booked again for next week (invented demo review).' },
    { family: 'haile', learner: 'linked', stars: null }, // completed, left for the browser: review it and dispute it
    { family: 'almaz', learner: 'own', stars: null }, // a second completed lesson of Almaz (Lulit): left unrated for the rating dialog
  ];
  for (const [i, d] of DONE.entries()) {
    await ctx.step(`lesson ${i + 1} of ${DONE.length}: ${d.family} books and pays Dagim, both join the simulated classroom, the lesson moves into the past`, async () => {
      d.booking = await completedLesson(ctx, { family: ph(M[d.family]), tutor: dagim, learner: s.learners[d.family][d.learner], weeksBack: 4 - i });
    });
  }
  await ctx.step('the platform\'s settlement job (every five minutes) decides the completed lessons: tutor present, so COMPLETED', async () => {
    for (const d of DONE) if (d.booking) await waitCompleted(ctx, ph(M[d.family]), d.booking);
  });
  await ctx.step('upcoming confirmed online lesson: Almaz and Dagim, paid through the simulated provider', async () => {
    const who = ph(M.almaz);
    const upcoming = list(await c.ok(who, 'GET', '/tutoring/bookings?scope=UPCOMING'));
    if (upcoming.some((b) => b.status === 'CONFIRMED' || b.status === 'IN_PROGRESS')) return;
    const b = await bookAndPay(ctx, { family: who, tutor: dagim, learner: s.learners.almaz.own ?? s.learners.almaz.linked, minDays: 3, pick: 0 });
    s.upcoming = b;
  });

  // ---------------------------------------------------------------------------------------------------- reviews
  await ctx.step('three families review Dagim (rating shows from three different adults); Dagim replies to one', async () => {
    for (const d of DONE.filter((x) => x.stars)) {
      if (!d.booking) continue;
      const who = ph(M[d.family]);
      const view = await c.ok(who, 'GET', `/tutoring/bookings/${d.booking}`);
      if (view.status !== 'COMPLETED' || view.review?.canReview === false || view.review?.review) continue;
      await c.ok(who, 'POST', `/tutoring/bookings/${d.booking}/review`, { rating: d.stars, text: d.text }, { idem: true });
    }
    const mine = await c.ok(dagim.phone, 'GET', '/tutoring/teaching/reviews');
    const first = list(mine.items).find((r) => r.text?.startsWith('Dagim explained')); // Almaz's review
    const reply = DONE[0].reply;
    if (first && !first.reply) await c.ok(dagim.phone, 'POST', `/tutoring/teaching/reviews/${first.id}/reply`, { text: reply });
  });

  // ---------------------------------------------------------------------------------------------------- group class
  await ctx.step('group class of Dagim: two weekly times, published; Bekele enrols and pays', async () => groupClass(ctx, dagim, DONE));

  // ---------------------------------------------------------------------------------------------------- home tutorials
  await ctx.step('home tutorials: Mulu\'s request accepted with her address, Haile\'s waiting for Dagim', async () => homeRequests(ctx, dagim));

  // ---------------------------------------------------------------------------------------------------- payouts
  await ctx.step('Dagim: payout account verified, one payout paid, a second request waiting for finance', async () => payouts(ctx, dagim, DONE));

  ctx.out.notes.push(
    'Tutor marketplace: Almaz (+251 9111 20021) /en/tutoring/lessons (an upcoming lesson, a completed one), /en/tutoring/children, /en/tutoring/group-classes; Bekele Girma (...20022) the group enrolment at /en/tutoring/group-enrolments; Mulu Wolde (...20023) /en/tutoring/home-requests (accepted, address given); Haile Desta (...20024) a completed lesson to review or dispute and a home request waiting; Fatuma Yusuf (...20025) books Tinsae from /en/tutor-directory (first time: she accepts the family notice); Dagim (...20041) /en/tutor (services, time off, lessons, wallet with the payout request, group classes, home requests, reviews with a reply to write); the platform administrators (0900000001 and ...20051) /en/platform/marketplace and /en/platform/tutoring/bookings. `node scripts/dev/seed-demo.mjs --live-lesson` makes Almaz\'s next lesson start in a few minutes so you can join the simulated classroom.',
  );
}

// ================================================================================================================ helpers

/** Approves every listing waiting in the platform queue (the profile's and the services' words; a group class is reviewed on its own, D67). */
async function approveWaitingListings(ctx) {
  const P = ctx.platformPhone;
  const queue = list(await ctx.c.ok(P, 'GET', '/platform/tutors/listing-reviews'));
  for (const r of queue) await ctx.c.ok(P, 'POST', `/platform/tutors/${r.tutorId}/listing/decision`, { decision: 'APPROVE', contentRev: r.contentRev });
  return queue.length;
}

/** Approves every group class waiting for review (D67), as the second platform administrator: nobody reviews their own class and the tutors are neither. */
async function approveWaitingClasses(ctx) {
  const reviewer = ctx.mk.admin2;
  let approved = 0;
  let cursor;
  do {
    const page = await ctx.c.ok(reviewer, 'GET', `/platform/tutoring/group-class-reviews?limit=50${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ''}`);
    for (const r of list(page)) {
      await ctx.c.ok(reviewer, 'POST', `/platform/tutoring/group-classes/${r.classId}/review`, { decision: 'APPROVE', contentRev: r.contentRev });
      approved += 1;
    }
    cursor = page.nextCursor ?? undefined;
  } while (cursor);
  return approved;
}

/** First slots of a service at least `minDays` ahead, as the family sees them. */
async function slotsOf(ctx, who, tutor, minutes, minDays) {
  const from = new Date(Date.now() + minDays * DAY);
  const to = new Date(from.getTime() + 13 * DAY);
  const r = await ctx.c.ok(who, 'GET', `/tutor-directory/tutors/${tutor.id}/services/${tutor.online.id}/slots?duration=${minutes}&from=${encodeURIComponent(from.toISOString())}&to=${encodeURIComponent(to.toISOString())}`);
  return r.slots ?? [];
}

/** Plays the payer with the simulated provider and waits for the payable to settle (returns the payment). */
async function payWithSimulated(ctx, who, payableType, payableId) {
  const { c } = ctx;
  const started = await c.ok(who, 'POST', '/payments', { payableType, payableId, providerCode: 'SIMULATED' }, { idem: true });
  const ref = started.checkoutUrl?.split('/').pop();
  const r = await c.call(who, 'POST', `/dev/simulated-payments/${ref}/succeed`);
  if (r.status >= 300) throw new Error(`the local simulated checkout control answered ${r.status}`);
  await c.ok(who, 'POST', `/payments/${started.id}/confirm`);
  return started;
}

/** Holds a lesson and pays it; resolves when the booking is CONFIRMED. */
async function bookAndPay(ctx, { family, tutor, learner, minDays = 3, pick = 0, minutes = 60 }) {
  const { c } = ctx;
  const slots = await slotsOf(ctx, family, tutor, minutes, minDays);
  if (slots.length <= pick) throw new Error(`no free slot of ${tutor.name} in the next two weeks`);
  const slot = slots[pick];
  const held = await c.ok(family, 'POST', '/tutoring/bookings', { tutorId: tutor.id, serviceId: tutor.online.id, learnerId: learner.id, startsAt: slot.startsAt, durationMinutes: minutes }, { idem: true });
  await payWithSimulated(ctx, family, held.payableType, held.payableId);
  for (let i = 0; i < 60; i++) {
    const r = await c.call(family, 'GET', `/tutoring/bookings/${held.id}`);
    if (r.status < 300 && r.body.status === 'CONFIRMED') return { id: held.id, startsAt: slot.startsAt, durationMinutes: minutes };
    await sleep(500);
  }
  throw new Error('the lesson did not become CONFIRMED after the payment');
}

/**
 * Books and pays a lesson, then moves it into the past and makes it taught (see the header). Idempotent: a family that already has a
 * lesson with this tutor in a state past CONFIRMED keeps it. Returns the booking id.
 */
async function completedLesson(ctx, { family, tutor, learner, weeksBack }) {
  const { c } = ctx;
  const past = list(await c.ok(family, 'GET', '/tutoring/bookings?scope=PAST'));
  // one completed lesson per learner of the family (Almaz has two: Abel's is reviewed, Lulit's is left to rate)
  const done = past.find((b) => ['COMPLETED', 'DISPUTED'].includes(b.status) && b.learner?.id === learner.id);
  if (done) return done.id;
  const live = list(await c.ok(family, 'GET', '/tutoring/bookings?scope=UPCOMING')).find((b) => b.learner?.id === learner.id && (b.status === 'IN_PROGRESS' || (b.status === 'CONFIRMED' && new Date(b.startsAt) < new Date(Date.now() - DAY))));
  let booking = live ? { id: live.id, startsAt: live.startsAt, durationMinutes: live.durationMinutes } : await bookAndPay(ctx, { family, tutor, learner, minDays: 2, pick: 0 });
  const id = booking.id;
  const minutes = booking.durationMinutes;
  const orig = new Date(booking.startsAt);
  const finalStart = new Date(orig.getTime() - (weeksBack + 3) * 7 * DAY); // whole weeks keep the weekday
  const sqlTime = (d) => `'${d.toISOString()}'::timestamptz`;
  // 1) a few minutes ago: inside the join window, so the API lets both people in
  const nowStart = new Date(Math.floor((Date.now() - 4 * 60_000) / 60_000) * 60_000);
  moveBooking(id, nowStart, minutes);
  await c.ok(tutor.phone, 'POST', `/tutoring/bookings/${id}/join`);
  await c.ok(family, 'POST', `/tutoring/bookings/${id}/join`, {});
  // 2) back into the past, with the presence the provider's notices would have written
  moveBooking(id, finalStart, minutes);
  psql(`insert into classroom_presence (id, seat_id, peer_id, joined_at, left_at, source)
        select uuidv7(), s.id, 'demo' || substr(replace(s.seat_ref, '-', ''), 1, 12),
               ${sqlTime(finalStart)} + case when s.role = 'HOST' then interval '0 minutes' else interval '2 minutes' end,
               ${sqlTime(new Date(finalStart.getTime() + minutes * 60_000))}, 'WEBHOOK'
        from classroom_seats s join classroom_rooms r on r.id = s.room_id
        where r.owner_type = 'TUTORING_BOOKING' and r.owner_id = '${id}'
          and not exists (select 1 from classroom_presence p where p.seat_id = s.id)`);
  return id;
}

/** The platform's own job (every five minutes) settles it: tutor present, so COMPLETED. */
async function waitCompleted(ctx, family, id) {
  const { c } = ctx;
  let status = '';
  for (let i = 0; i < 120; i++) {
    // a busy local machine may answer a read with a 5xx for a moment (a pool of connections that ran out): ask again
    const r = await c.call(family, 'GET', `/tutoring/bookings/${id}`);
    if (r.status < 300) {
      status = r.body.status;
      if (status === 'COMPLETED') return;
      if (['REFUNDED', 'CANCELLED'].includes(status)) throw new Error(`the lesson was settled as ${status} (the tutor was not counted as present)`);
    }
    await sleep(5000);
  }
  throw new Error(`the lesson is ${status || 'unreadable'}; the settlement job runs every five minutes`);
}

/** Moves a booking, its time block (buffer kept) and its hold deadline: one statement, one transaction. */
function moveBooking(id, start, minutes) {
  const iso = start.toISOString();
  psql(`with b as (select id, tutor_id, buffer_minutes from tutoring_bookings where id = '${id}')
    update tutor_time_blocks t set period = tstzrange('${iso}'::timestamptz - make_interval(mins => b.buffer_minutes), '${iso}'::timestamptz + make_interval(mins => ${minutes} + b.buffer_minutes), '[)')
      from b where t.source_type = 'BOOKING' and t.source_id = b.id;
    update tutoring_bookings set starts_at = '${iso}', ends_at = '${iso}'::timestamptz + make_interval(mins => duration_minutes),
           hold_expires_at = least(hold_expires_at, '${iso}'::timestamptz), started_at = case when started_at is null then null else '${iso}'::timestamptz + interval '1 minute' end
      where id = '${id}';`);
}

async function groupClass(ctx, dagim, DONE) {
  const { c } = ctx;
  const who = dagim.phone;
  const me = await c.ok(who, 'GET', '/tutors/me');
  const have = list(await c.ok(who, 'GET', '/tutoring/teaching/group-classes')).find((g) => g.title?.startsWith('Fractions without fear'));
  let cls = have;
  if (!cls) {
    const caps = await c.ok(who, 'GET', '/tutoring/teaching/group-capabilities');
    const minutes = caps.durations.includes(60) ? 60 : caps.durations[0];
    const floor = (await c.ok(who, 'GET', `/tutoring/teaching/price-floor?mediaFormat=VIDEO&minutes=${minutes}&minLearners=${caps.minLearners}`)).floorMinor ?? 0;
    const math = me.subjects.find((x) => /math/i.test(x.subjectName)) ?? me.subjects[0];
    cls = await c.ok(who, 'POST', '/tutoring/teaching/group-classes', {
      title: 'Fractions without fear (grade 4 to 6)', description: 'A small online class where children practise fractions together, with games and a short worksheet each week (invented demo class).',
      subjectId: math.id, mediaFormat: 'VIDEO', sessionMinutes: minutes, minLearners: caps.minLearners, maxLearners: Math.min(6, caps.maxLearners),
      pricePerSessionMinor: Math.max(9000, floor), ageGroups: ['PRIMARY'],
    }, { idem: true });
  }
  const full = await c.ok(who, 'GET', `/tutoring/teaching/group-classes/${cls.id}`);
  if (['DRAFT'].includes(full.status)) await c.ok(who, 'POST', `/tutoring/teaching/group-classes/${cls.id}/submit`);
  await approveWaitingListings(ctx);
  await approveWaitingClasses(ctx);
  const sections = list(full.sections ?? full.weeklyTimes ?? []);
  const nextOn = (dow, weeksAhead) => {
    const d = new Date(Date.now() + weeksAhead * 7 * DAY);
    while (((d.getUTCDay() + 6) % 7) + 1 !== dow) d.setUTCDate(d.getUTCDate() + 1);
    return d.toISOString().slice(0, 10);
  };
  const times = [{ dayOfWeek: 3, startTime: '17:00' }, { dayOfWeek: 6, startTime: '10:00' }];
  const timeZone = (await c.ok(who, 'GET', '/tutors/me')).availability?.[0]?.timeZone;
  for (const t of times) {
    if (sections.some((x) => x.dayOfWeek === t.dayOfWeek)) continue;
    const created = await c.ok(who, 'POST', `/tutoring/teaching/group-classes/${cls.id}/sections`, { dayOfWeek: t.dayOfWeek, startTime: t.startTime, firstSessionOn: nextOn(t.dayOfWeek, 2), sessionCount: 4, ...(timeZone ? { timeZone } : {}) }, { idem: true });
    const pub = await c.call(who, 'POST', `/tutoring/teaching/group-sections/${created.id}/publish`);
    if (pub.status >= 300) throw new Error(`publish of a weekly time -> ${pub.status} ${JSON.stringify(pub.body).slice(0, 200)}`);
  }
  // Bekele enrols
  const fam = ctx.phone(MARKETPLACE.bekele);
  const mine = list(await c.ok(fam, 'GET', '/tutoring/group-enrolments?scope=UPCOMING'));
  if (mine.some((e) => e.status === 'CONFIRMED')) return;
  const pub = await c.ok(fam, 'GET', `/tutoring/group-classes/${cls.id}`);
  const section = pub.weeklyTimes?.[0];
  if (!section) throw new Error('the group class has no open weekly time for families yet');
  const learner = list(await c.ok(fam, 'GET', '/tutoring/learners')).find((l) => l.kind === 'LINKED');
  const held = await c.ok(fam, 'POST', '/tutoring/group-enrolments', { learnerId: learner.id, sectionId: section.id }, { idem: true });
  await payWithSimulated(ctx, fam, held.payableType, held.payableId);
}

async function homeRequests(ctx, dagim) {
  const { c } = ctx;
  const home = dagim.home;
  if (!home) throw new Error('Dagim has no home service');
  const tutor = ctx.phone(MARKETPLACE.dagim);
  const area = home.locations?.[0];
  const areaId = area?.area?.id ?? area?.areaId ?? area?.id;
  const when = (days, hour) => {
    const d = new Date(Date.now() + days * DAY);
    d.setUTCHours(hour, 0, 0, 0);
    return d.toISOString();
  };
  const todo = [
    { family: 'mulu', accepted: true, requirements: 'Please bring a ruler and a notebook. We have a quiet room (invented demo request).', days: 5 },
    { family: 'haile', accepted: false, requirements: 'Two lessons a week if possible (invented demo request).', days: 6 },
  ];
  for (const t of todo) {
    const fam = ctx.phone(MARKETPLACE[t.family]);
    let req = list(await c.ok(fam, 'GET', '/tutoring/home-requests')).find((r) => r.tutorId === dagim.id && ['REQUESTED', 'ACCEPTED', 'PROPOSED'].includes(r.status));
    if (!req) {
      const learner = list(await c.ok(fam, 'GET', '/tutoring/learners')).find((l) => l.kind === 'LINKED');
      const made = await c.ok(fam, 'POST', '/tutoring/home-requests', {
        tutorId: dagim.id, serviceId: home.id, learnerId: learner.id, areaId, requirements: t.requirements,
        preferredTimes: [{ startsAt: when(t.days, 13), durationMinutes: 60 }, { startsAt: when(t.days + 2, 13), durationMinutes: 60 }],
      }, { idem: true });
      req = { id: made.id ?? made.requestId, status: 'REQUESTED' };
    }
    if (t.accepted && req.status === 'REQUESTED') {
      await c.ok(tutor, 'POST', `/tutors/me/home-requests/${req.id}/accept`, {});
      req.status = 'ACCEPTED';
    }
    if (t.accepted && req.status === 'ACCEPTED' && !req.addressGiven) {
      await c.ok(fam, 'PUT', `/tutoring/home-requests/${req.id}/address`, { address: 'House 14, Bole Road, near the blue gate (invented demo address)' });
    }
  }
}

async function payouts(ctx, dagim, DONE) {
  const { c } = ctx;
  const who = dagim.phone;
  const P = ctx.platformPhone;
  // the three earlier lessons are older than the dispute window; the fourth (Haile's) stays pending so its dispute can be walked
  psql(`update tutoring_bookings set completed_at = completed_at - interval '5 days'
        where id in (${DONE.filter((d) => d.stars && d.booking).map((d) => `'${d.booking}'`).join(',') || "'00000000-0000-0000-0000-000000000000'"})
          and completed_at > now() - interval '1 day'`);
  let accounts = list(await c.ok(who, 'GET', '/tutoring/wallet/payout-accounts'));
  if (!accounts.length) {
    await c.ok(who, 'POST', '/tutoring/wallet/payout-accounts', { methodCode: 'DEMO_BANK', holderName: 'Dagim Tilahun', accountNumber: '1000123456789' });
    accounts = list(await c.ok(who, 'GET', '/tutoring/wallet/payout-accounts'));
  }
  const account = accounts[0];
  if (account.status === 'UNVERIFIED') await c.ok(P, 'POST', `/platform/tutoring/payout-accounts/${account.id}/verify`, {});
  // the earnings of the three older lessons are released by the job (every five minutes)
  const terms = () => c.ok(who, 'GET', '/tutoring/wallet/payout-terms');
  const requests = list(await c.ok(who, 'GET', '/tutoring/wallet/payouts'));
  if (requests.length === 0) {
    for (let i = 0; i < 100 && (await terms()).availableMinor < 50000; i++) await sleep(5000);
    const available = (await terms()).availableMinor;
    if (available < 50000) throw new Error(`only ${available} is available to pay out yet (the release job runs every five minutes)`);
    const first = await c.ok(who, 'POST', '/tutoring/wallet/payouts', { accountId: account.id, amountMinor: 20000, currencyCode: ctx.country.currencyCode });
    await c.ok(P, 'POST', `/platform/tutoring/payouts/${first.id}/approve`, {});
    await c.ok(ctx.mk.admin2, 'POST', `/platform/tutoring/payouts/${first.id}/paid`, { transferReference: 'DEMO-TRANSFER-0001' });
  }
  if (!list(await c.ok(who, 'GET', '/tutoring/wallet/payouts')).some((r) => ['REQUESTED', 'UNDER_REVIEW', 'APPROVED'].includes(r.status))) {
    const left = (await terms()).availableMinor;
    if (left >= 10000) await c.ok(who, 'POST', '/tutoring/wallet/payouts', { accountId: account.id, amountMinor: Math.min(left, 20000), currencyCode: ctx.country.currencyCode });
  }
}

/** `--live-lesson`: Almaz's next paid lesson starts in five minutes (the simulated classroom opens ten minutes before). */
export async function startLessonNow(ctx) {
  const who = ctx.phone(MARKETPLACE.almaz);
  const next = list(await ctx.c.ok(who, 'GET', '/tutoring/bookings?scope=UPCOMING')).find((b) => b.status === 'CONFIRMED');
  if (!next) throw new Error('Almaz has no confirmed lesson to move: run the demo seed first');
  const start = new Date(Math.ceil((Date.now() + 5 * 60_000) / 60_000) * 60_000);
  moveBooking(next.id, start, next.durationMinutes);
  console.log(`Almaz's lesson ${next.id} now starts at ${start.toISOString()}: sign in as ${who} and open /en/tutoring/lessons/${next.id}`);
}

/** `--live-class`: the first class of Bekele's group enrolment starts in six minutes (the classroom opens ten minutes before). */
export async function startClassNow(ctx) {
  const who = ctx.phone(MARKETPLACE.bekele);
  const enrolment = list(await ctx.c.ok(who, 'GET', '/tutoring/group-enrolments?scope=UPCOMING')).find((e) => e.status === 'CONFIRMED');
  const session = enrolment?.sessions?.find((x) => x.seq === 1) ?? enrolment?.sessions?.[0];
  if (!enrolment || !session) throw new Error('Bekele has no paid group enrolment with a class to move: run the demo seed first');
  const start = new Date(Math.ceil((Date.now() + 6 * 60_000) / 60_000) * 60_000).toISOString();
  psql(`with s as (select id, starts_at, ends_at from tutoring_group_sessions where id = '${session.id}')
        update tutor_time_blocks t set period = tstzrange(lower(t.period) + ('${start}'::timestamptz - s.starts_at), upper(t.period) + ('${start}'::timestamptz - s.starts_at), '[)')
          from s where t.source_type = 'GROUP_SESSION' and t.source_id = s.id;
        update tutoring_group_sessions set ends_at = '${start}'::timestamptz + (ends_at - starts_at), starts_at = '${start}'::timestamptz where id = '${session.id}';`);
  console.log(`Class ${session.id} of Bekele's group enrolment ${enrolment.id} now starts at ${start}: Bekele opens /en/tutoring/group-enrolments/${enrolment.id}, Dagim /en/tutor/group-sections/${enrolment.sectionId}`);
}
