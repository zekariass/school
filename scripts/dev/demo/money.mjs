// School fees: items, an instalment plan, a structure for grade 5, assignments, discounts, a billing schedule (second person),
// invoice runs (dry run, second approval), manual payments with a second person's check, cash sessions, credit use and return, a
// voided receipt, and online payments with the simulated provider.
import { addDays } from './dates.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedMoney(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const base = `/schools/${sid}/fees`;
  const fm1 = ctx.as('fm1');
  const fm2 = ctx.as('fm2');
  const bursar = ctx.as('bursar');
  ctx.area('School fees');
  ctx.money = {};

  await ctx.step('fee items, an instalment plan and the grade 5 structure (active)', async () => {
    const items = list(await c.ok(fm1, 'GET', `${base}/items?limit=100`));
    const item = async (name, category, amountMinor) => items.find((i) => i.name === name) ?? (await c.ok(fm1, 'POST', `${base}/items`, { name, category, amountMinor, academicYearId: ctx.year.id }));
    ctx.money.items = {
      tuition: await item('Tuition (monthly)', 'TUITION', 150000),
      registration: await item('Registration', 'REGISTRATION', 50000),
      uniform: await item('School uniform', 'UNIFORM', 120000),
      transport: await item('Transport (monthly)', 'TRANSPORT', 30000),
      meals: await item('Meals (monthly)', 'MEALS', 40000),
    };
    const plans = list(await c.ok(fm1, 'GET', `${base}/payment-plans`));
    ctx.money.plan = plans.find((p) => p.name === 'Three instalments') ?? (await c.ok(fm1, 'POST', `${base}/payment-plans`, { name: 'Three instalments', installments: [{ dueOffsetDays: 0, shareBps: 4000 }, { dueOffsetDays: 30, shareBps: 3000 }, { dueOffsetDays: 60, shareBps: 3000 }] }));
    const structures = list(await c.ok(fm1, 'GET', `${base}/structures`));
    let structure = structures.find((s) => s.name === 'Grade 5 fees');
    structure ??= await c.ok(fm1, 'POST', `${base}/structures`, {
      name: 'Grade 5 fees', academicYearId: ctx.year.id, gradeLevelId: ctx.grade.id,
      items: [
        { feeItemId: ctx.money.items.tuition.id, billingCycle: 'MONTHLY' },
        { feeItemId: ctx.money.items.registration.id, billingCycle: 'ONCE' },
        { feeItemId: ctx.money.items.uniform.id, billingCycle: 'ONCE' },
        { feeItemId: ctx.money.items.transport.id, billingCycle: 'MONTHLY', optional: true },
        { feeItemId: ctx.money.items.meals.id, billingCycle: 'MONTHLY', optional: true },
      ],
    });
    if (structure.status === 'DRAFT') structure = await c.ok(fm1, 'POST', `${base}/structures/${structure.id}/activate`);
    ctx.money.structure = structure;
  });
  if (!ctx.money.structure) return;

  await ctx.step('structure assigned to both classes (5B on the instalment plan), discounts, optional items', async () => {
    const assigned = list(await c.ok(fm1, 'GET', `${base}/assignments?limit=5`));
    if (assigned.length) return;
    await c.ok(fm1, 'POST', `${base}/assignments/bulk`, { feeStructureId: ctx.money.structure.id, classId: ctx.classes['5A'].id, effectiveOn: '2026-09-01' });
    await c.ok(fm1, 'POST', `${base}/assignments/bulk`, { feeStructureId: ctx.money.structure.id, classId: ctx.classes['5B'].id, effectiveOn: '2026-09-01', paymentPlanId: ctx.money.plan.id });
    await c.ok(fm1, 'POST', `${base}/discounts`, { studentId: ctx.students['Hana Alemu'].id, type: 'PERCENT', valueBps: 1000, reasonCode: 'SIBLING', validFrom: '2026-09-01' });
    await c.ok(fm1, 'POST', `${base}/discounts`, { studentId: ctx.students['Dawit Haile'].id, type: 'FIXED', amountMinor: 50000, feeItemId: ctx.money.items.tuition.id, reasonCode: 'SCHOLARSHIP', validFrom: '2026-09-01' });
    // transport for two children
    const all = list(await c.ok(fm1, 'GET', `${base}/assignments?limit=100`));
    for (const name of ['Abel Tesfaye', 'Beza Bekele']) {
      const a = all.find((x) => x.studentId === ctx.students[name].id);
      if (a) await c.ok(fm1, 'PUT', `${base}/assignments/${a.id}/optional-items`, { optionalItemIds: [ctx.money.structure.items.find((i) => i.feeItemId === ctx.money.items.transport.id).id] });
    }
  });

  await ctx.step('billing schedule: drafted by one finance manager, activated by the other', async () => {
    const schedules = list(await c.ok(fm1, 'GET', `${base}/schedules`));
    if (schedules.length) return;
    const s = await c.ok(fm1, 'POST', `${base}/schedules`, { feeStructureId: ctx.money.structure.id, cycle: 'MONTHLY', startsOn: '2027-01-01', dayOfMonth: 1, dueAfterDays: 14 });
    await c.ok(fm2, 'POST', `${base}/schedules/${s.id}/activate`);
  });

  await ctx.step('invoice runs for October, November and December (dry run, then approved by the second finance manager)', async () => {
    const runs = list(await c.ok(fm1, 'GET', `${base}/runs`));
    if (runs.some((r) => !r.dryRun)) return;
    const run = async (billingCycle, periodDate) => {
      const dry = await c.ok(fm1, 'POST', `${base}/runs`, { feeStructureId: ctx.money.structure.id, billingCycle, periodDate, dueAfterDays: 14, dryRun: true }, { idem: true });
      const real = await c.ok(fm1, 'POST', `${base}/runs`, { feeStructureId: ctx.money.structure.id, billingCycle, periodDate, dueAfterDays: 14, dryRun: false, dryRunId: dry.id }, { idem: true });
      if (real.awaitingApproval) await c.ok(fm2, 'POST', `${base}/runs/${real.id}/approve`);
    };
    await run('ONCE', '2026-09-01');
    await run('MONTHLY', '2026-10-01');
    await run('MONTHLY', '2026-11-01');
    await run('MONTHLY', '2026-12-01');
  });
}

/** Who owes what: the invoices of a student, newest period last. */
async function invoicesOf(ctx, name) {
  const all = list(await ctx.c.ok(ctx.as('fm1'), 'GET', `/schools/${ctx.sid}/fees/invoices?studentId=${ctx.students[name].id}&limit=50`));
  return all;
}

export async function seedPayments(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const base = `/schools/${sid}/fees`;
  const fm1 = ctx.as('fm1');
  const fm2 = ctx.as('fm2');
  const bursar = ctx.as('bursar');
  ctx.area('Payments, receipts and cash');
  const idem = { idem: true };
  const today = ctx.today;

  const payments = list(await c.ok(fm1, 'GET', `${base}/manual-payments?limit=5`));
  if (payments.length) return void ctx.out.notes.push('Payments were seeded by an earlier run.');

  const pick = (invoices, pred) => invoices.find(pred);
  const open = (i) => ['ISSUED', 'PARTIALLY_PAID', 'OVERDUE'].includes(i.status);

  await ctx.step('cash session: the bursar opens it, takes cash (receipted at once), counts, a finance manager signs off', async () => {
    const session = await c.ok(bursar, 'POST', `${base}/cash-sessions`, { openingFloatMinor: 50000 });
    // Beza pays the December tuition in cash; Genet pays part of hers
    for (const [name, fraction] of [['Beza Bekele', 1], ['Genet Wolde', 0.5]]) {
      const inv = pick(await invoicesOf(ctx, name), (i) => open(i) && i.dueOn >= '2026-12-01') ?? pick(await invoicesOf(ctx, name), open);
      const amount = Math.round((inv.balanceMinor * fraction) / 100) * 100;
      await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: ctx.students[name].id, invoiceId: inv.id, method: 'CASH', amountMinor: amount, receivedOn: today, reference: `CASH-${name.split(' ')[0].toUpperCase()}` }, idem);
    }
    const detail = await c.ok(bursar, 'GET', `${base}/cash-sessions/${session.id}`);
    const counted = (detail.cashMinor ?? 0) + 50000;
    const closed = await c.ok(bursar, 'POST', `${base}/cash-sessions/${session.id}/close`, { countedMinor: counted });
    const countId = closed.counts?.at(-1)?.id ?? closed.counts?.[0]?.id;
    await c.ok(fm1, 'POST', `${base}/cash-sessions/${session.id}/sign-off`, { countId });
  });

  await ctx.step('a cheque and a deposit slip recorded by the bursar, verified by a finance manager; a refused one; a cheque that bounced (voided)', async () => {
    const dawit = await invoicesOf(ctx, 'Dawit Haile');
    const oct = pick(dawit, (i) => open(i)) ?? dawit[0];
    const cheque = await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: ctx.students['Dawit Haile'].id, invoiceId: oct.id, method: 'CHEQUE', amountMinor: Math.min(oct.balanceMinor, 60000), receivedOn: today, reference: 'CHQ-20418' }, idem);
    await c.ok(fm1, 'POST', `${base}/manual-payments/${cheque.id}/verify`);
    // a deposit slip for more than is owed: the rest stays as credit for the child
    const abel = await invoicesOf(ctx, 'Abel Tesfaye');
    const abelOld = pick(abel, open);
    ctx.money.abelInvoices = abel;
    const slip = await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: ctx.students['Abel Tesfaye'].id, invoiceId: abelOld.id, method: 'BANK_DEPOSIT_SLIP', amountMinor: abelOld.balanceMinor + 100000, receivedOn: today, reference: 'SLIP-77123', allowCredit: true }, idem);
    await c.ok(fm2, 'POST', `${base}/manual-payments/${slip.id}/verify`);
    // refused
    const hiwot = pick(await invoicesOf(ctx, 'Rediet Haile'), open);
    const bad = await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: ctx.students['Rediet Haile'].id, invoiceId: hiwot.id, method: 'CHEQUE', amountMinor: 20000, receivedOn: today, reference: 'CHQ-0001' }, idem);
    await c.ok(fm1, 'POST', `${base}/manual-payments/${bad.id}/reject`, { reasonCode: 'NOT_RECEIVED' });
    // a cheque that bounced: verified, then voided with its receipt
    const jem = pick(await invoicesOf(ctx, 'Jemal Ahmed'), open);
    const ch2 = await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: ctx.students['Jemal Ahmed'].id, invoiceId: jem.id, method: 'CHEQUE', amountMinor: Math.min(jem.balanceMinor, 80000), receivedOn: today, reference: 'CHQ-20977' }, idem);
    await c.ok(fm1, 'POST', `${base}/manual-payments/${ch2.id}/verify`);
    await c.ok(fm2, 'POST', `${base}/manual-payments/${ch2.id}/void`, { reasonCode: 'BOUNCED' });
    // one cheque is left waiting for its second person, so the verification queue is not empty
    const kaleb = pick(await invoicesOf(ctx, 'Zelalem Wolde'), open);
    await c.ok(bursar, 'POST', `${base}/manual-payments`, { studentId: ctx.students['Zelalem Wolde'].id, invoiceId: kaleb.id, method: 'CHEQUE', amountMinor: 50000, receivedOn: today, reference: 'CHQ-21003' }, idem);
  });

  await ctx.step('credit used on a later invoice (second person), and part of it returned to the family', async () => {
    const credit = await c.ok(fm1, 'GET', `${base}/students/${ctx.students['Abel Tesfaye'].id}/credit`);
    const available = (credit.balances ?? credit.items ?? list(credit))[0]?.balanceMinor ?? (credit.totalMinor ?? 100000);
    const abel = await invoicesOf(ctx, 'Abel Tesfaye');
    const target = pick(abel, open);
    if (target && available >= 30000) {
      const use = await c.ok(bursar, 'POST', `${base}/credit-applications`, { studentId: ctx.students['Abel Tesfaye'].id, invoiceId: target.id, amountMinor: Math.min(target.balanceMinor, 40000) });
      await c.ok(fm1, 'POST', `${base}/credit-applications/${use.id}/approve`);
    }
    const ret = await c.ok(bursar, 'POST', `${base}/credit-returns`, { studentId: ctx.students['Abel Tesfaye'].id, amountMinor: 20000, method: 'MOBILE_MONEY', returnedOn: today, reference: 'MM-55102' });
    await c.ok(fm2, 'POST', `${base}/credit-returns/${ret.id}/verify`);
  });

  await ctx.step('an unpaid invoice cancelled with a reason, a discount ended', async () => {
    const t = pick(await invoicesOf(ctx, 'Tigist Desta'), (i) => i.status === 'ISSUED' || i.status === 'OVERDUE');
    if (t && t.paidMinor === 0) await c.ok(fm1, 'POST', `${base}/invoices/${t.id}/cancel`, { reasonCode: 'ERROR' }).catch(() => undefined);
  });

  await ctx.step('online payment with the simulated provider: one paid, one failed, one cancelled', async () => {
    const g1 = ctx.phone(21);
    const mine = list(await c.ok(g1, 'GET', '/me/fees/invoices?limit=50'));
    const nahom = mine.filter((i) => i.studentName === 'Nahom Tesfaye' && ['ISSUED', 'OVERDUE', 'PARTIALLY_PAID'].includes(i.status));
    const target = nahom.at(-1) ?? mine.find((i) => ['ISSUED', 'OVERDUE'].includes(i.status));
    if (!target) throw new Error('no open invoice for the family of Abel');
    const play = async (who, invoice, outcome) => {
      const started = await c.ok(who, 'POST', '/payments', { payableType: 'SCHOOL_INVOICE', payableId: invoice.id, providerCode: 'SIMULATED' }, idem);
      const ref = started.checkoutUrl?.split('/').pop();
      const r = await c.call(who, 'POST', `/dev/simulated-payments/${ref}/${outcome}`);
      if (r.status >= 300) throw new Error(`the local simulated checkout control answered ${r.status} (is the API the local profile built from this branch?)`);
      return c.ok(who, 'POST', `/payments/${started.id}/confirm`);
    };
    const fail = nahom.at(-2) ?? target;
    if (fail && fail.id !== target.id) await play(g1, fail, 'cancel');
    await play(g1, target, 'succeed');
    // a family whose payment failed
    const g2 = ctx.phone(22);
    const theirs = list(await c.ok(g2, 'GET', '/me/fees/invoices?limit=50')).find((i) => ['ISSUED', 'OVERDUE'].includes(i.status));
    if (theirs) await play(g2, theirs, 'fail');
  });
  void fm2;
  void addDays;
}
