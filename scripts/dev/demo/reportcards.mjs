// Report cards of class 5A (prepared, signed by a second person, some waiting, one revoked) and a transcript for a family's request.
import { STUDENTS } from './cast.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedReportCards(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Report cards and transcript');
  const issuer = ctx.as('admin');

  /** The deputy administrator signs what the administrator prepared (only school administrators hold the signing right). */
  const sign = async (documentId) => {
    for (const key of ['admin2']) {
      const r = await c.call(ctx.as(key), 'POST', `/schools/${sid}/documents/${documentId}/sign`);
      if (r.status < 300) return r.body;
    }
    throw new Error('nobody could sign the document');
  };

  await ctx.step('report cards of 5A for term 1: issued with a second signature, two left waiting, one revoked', async () => {
    const docs = list(await c.ok(issuer, 'GET', `/schools/${sid}/documents?limit=100`));
    if (docs.some((d) => d.documentType === 'REPORT_CARD')) return;
    const classId = ctx.classes['5A'].id;
    const made = await c.ok(issuer, 'POST', `/schools/${sid}/classes/${classId}/report-cards`, { academicPeriodId: ctx.term.id, language: 'en' });
    const pending = made.items.filter((i) => i.outcome === 'AWAITING_SIGNATURE' && i.documentId);
    const failed = made.items.filter((i) => !['ISSUED', 'AWAITING_SIGNATURE'].includes(i.outcome));
    if (failed.length === made.items.length) throw new Error(`no report card could be made: ${failed[0].outcome}`);
    const signed = [];
    for (const [i, item] of pending.entries()) {
      if (i >= pending.length - 2) continue; // the last two wait for their signature
      signed.push(await sign(item.documentId));
    }
    // one issued card is taken back (for example it was printed with a mistake)
    const target = signed.find((d) => d.studentName === 'Beza Bekele') ?? signed[1] ?? signed[0];
    if (target) await c.ok(issuer, 'POST', `/schools/${sid}/documents/${target.id}/revoke`, { reasonCode: 'ISSUED_IN_ERROR' });
  });

  await ctx.step('transcript requested by a guardian and prepared, signed by a second person', async () => {
    const abel = ctx.students['Abel Tesfaye'];
    const existing = list(await c.ok(issuer, 'GET', `/schools/${sid}/transcript-requests`));
    if (existing.length) return;
    const request = await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/transcript-requests`, { purpose: 'STUDENT_COPY', studentId: abel.id });
    const doc = await c.ok(issuer, 'POST', `/schools/${sid}/students/${abel.id}/transcripts`, { purpose: 'STUDENT_COPY', academicYearIds: [ctx.year.id], language: 'en', requestId: request.id });
    await sign(doc.id);
    // a second request, from a student's own family, is declined
    const dawit = ctx.students['Dawit Haile'];
    const second = await c.ok(ctx.phone(24), 'POST', `/schools/${sid}/transcript-requests`, { purpose: 'SCHOLARSHIP', studentId: dawit.id });
    await c.ok(issuer, 'POST', `/schools/${sid}/transcript-requests/${second.id}/decline`, { reasonCode: 'CONTACT_SCHOOL' });
  });
  void STUDENTS;
}
