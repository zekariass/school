// Guardian invitations in every state the screens show: sent and waiting, revoked, accepted (a link waiting for the school's
// decision), accepted and approved, accepted and rejected, plus printed parent codes.
import { INVITEES } from './cast.mjs';

/** The adult opens the link (or types the printed code), gets a code on the phone and accepts: a PENDING link and a new account. */
async function accept(ctx, secret, phone, name) {
  const { c } = ctx;
  await c.ok(null, 'POST', '/invitations/preview', secret);
  const before = c.smsLines().length;
  await c.ok(null, 'POST', '/invitations/otp', { ...secret, phone, country: ctx.country.code });
  let otp;
  for (let i = 0; i < 30 && !otp; i++) {
    otp = c.smsLines().slice(before).find((l) => l.includes(phone.slice(-3)))?.match(/:\s(\d{4,8})\s/)?.[1];
    if (!otp) await new Promise((r) => setTimeout(r, 300));
  }
  if (!otp) throw new Error('no code for the invited adult');
  await c.ok(null, 'POST', '/invitations/accept', { ...secret, phone, country: ctx.country.code, otpCode: otp, displayName: name });
}

export async function seedInvitations(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Guardian invitations');

  const invitationsOf = async (st) => {
    const r = await c.ok(admin, 'GET', `/schools/${sid}/students/${st.id}/guardian-invitations`);
    return Array.isArray(r) ? r : r.items ?? [];
  };
  const invite = async (inv) => {
    const st = ctx.students[inv.child];
    const body = { guardianName: inv.name, phone: ctx.phone(inv.n), country: ctx.country.code, relationshipType: inv.rel };
    const before = ctx.c.smsLines().length;
    const made = await c.ok(admin, 'POST', `/schools/${sid}/students/${st.id}/guardian-invitations`, body);
    // The SMS link carries the token; the log masks only the phone number
    let token;
    for (let i = 0; i < 20 && !token; i++) {
      const line = ctx.c.smsLines().slice(before).find((l) => /\/invite\/[A-Za-z0-9_-]+/.test(l));
      token = line?.match(/\/invite\/([A-Za-z0-9_-]+)/)?.[1];
      if (!token) await new Promise((r) => setTimeout(r, 300));
    }
    return { made, token };
  };

  await ctx.step('invitation sent and waiting (SENT)', async () => {
    const inv = INVITEES.sent;
    const st = ctx.students[inv.child];
    if ((await invitationsOf(st)).some((i) => i.guardianName === inv.name)) return;
    await invite(inv);
  });

  await ctx.step('invitation revoked', async () => {
    const inv = INVITEES.revoked;
    const st = ctx.students[inv.child];
    if ((await invitationsOf(st)).some((i) => i.guardianName === inv.name)) return;
    const { made } = await invite(inv);
    await c.ok(admin, 'POST', `/schools/${sid}/guardian-invitations/${made.id}/revoke`);
  });

  for (const [key, decision] of [['accepted', null], ['rejected', 'reject']]) {
    await ctx.step(`invitation accepted by the adult${decision ? ', link rejected by the school' : ', link waits for the school (PENDING)'}`, async () => {
      const inv = INVITEES[key];
      const st = ctx.students[inv.child];
      if ((await invitationsOf(st)).some((i) => i.guardianName === inv.name)) return;
      const { token } = await invite(inv);
      if (!token) throw new Error('the invitation link was not found in the API log');
      await accept(ctx, { token }, ctx.phone(inv.n), inv.name);
      if (decision) {
        const queue = await ctx.list(admin, `/schools/${sid}/guardian-links?status=PENDING`);
        const link = queue.find((l) => l.guardianName === inv.name);
        if (link) await c.ok(admin, 'POST', `/schools/${sid}/guardian-links/${link.id}/reject`, { note: 'Could not confirm the relationship (demo).' });
      }
    });
  }

  await ctx.step('printed parent codes for class 5A (an adult redeems one: link waits, then is approved)', async () => {
    const cls = ctx.classes['5A'];
    const lead = ctx.as('t5a');
    const target = ctx.students['Hana Alemu'];
    const links = await c.ok(admin, 'GET', `/schools/${sid}/students/${target.id}/guardians`);
    if ((Array.isArray(links) ? links : links.items ?? []).some((l) => l.requestedVia === 'PARENT_CODE')) return;
    const printed = await c.ok(lead, 'POST', `/schools/${sid}/classes/${cls.id}/parent-codes`, { studentIds: [target.id, ctx.students['Ilham Yusuf'].id] });
    const code = printed.find((p) => p.studentId === target.id)?.code;
    // a second adult of Hana's family (an uncle) uses the printed code on /connect
    await accept(ctx, { code }, ctx.phone(35), 'Teshome Alemu');
    const queue = await ctx.list(admin, `/schools/${sid}/guardian-links?status=PENDING`);
    const link = queue.find((l) => l.requestedVia === 'PARENT_CODE');
    if (link) await c.ok(admin, 'POST', `/schools/${sid}/guardian-links/${link.id}/approve`, { note: 'Known to the school (demo).' });
    ctx.out.notes.push('Parent codes of 5A were printed for Hana Alemu and Ilham Yusuf (shown once, not kept); an uncle (+251 9111 20035) redeemed one.');
  });

  // adults who now hold an account through an invitation (the sign-in table lists them whether or not this run made them)
  ctx.out.logins.push(
    { role: 'Adult whose link waits for the school', who: INVITEES.accepted.name, phone: ctx.phone(INVITEES.accepted.n), where: `/en/family  (child: ${INVITEES.accepted.child})` },
    { role: 'Adult whose link was rejected', who: INVITEES.rejected.name, phone: ctx.phone(INVITEES.rejected.n), where: `/en/family  (child: ${INVITEES.rejected.child})` },
    { role: 'Adult who joined with a printed parent code (approved)', who: 'Teshome Alemu', phone: ctx.phone(35), where: '/en/family  (child: Hana Alemu)' },
  );
}
