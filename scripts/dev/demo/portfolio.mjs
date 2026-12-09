// Portfolios: a student's own items (picture, writing), review states, a collection, teacher quick capture, feedback and a comment.
import { makePdf, makePng, uploadMedia } from '../lib/files.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedPortfolio(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Portfolios');
  const classA = ctx.classes['5A'];
  const lead = ctx.as('t5a');
  const abelCode = ctx.codes['Abel Tesfaye'];
  const abel = abelCode ? `student:${abelCode}` : undefined;
  const hana = ctx.codes['Hana Alemu'] ? `student:${ctx.codes['Hana Alemu']}` : undefined;

  await ctx.step('student items (approved, waiting for review, changes asked, draft), a collection, feedback, a comment', async () => {
    if (!abel) throw new Error('Abel\'s class code is not known on this machine');
    const mine = list(await c.ok(abel, 'GET', `/schools/${sid}/portfolio/mine`));
    if (mine.length) return;
    const subj = (code) => ctx.subjects[code].id;
    const png = (seed, extra) => uploadMedia(c, abel, { purpose: 'PORTFOLIO', contextType: 'SCHOOL', contextId: sid, filename: `abel-${seed}.png`, mimeType: 'image/png', bytes: makePng({ seed, ...extra }) });
    // 1. a picture of a bean experiment, approved
    const photo = await c.ok(abel, 'POST', `/schools/${sid}/portfolio/items`, {
      itemType: 'PHOTO', title: 'My bean seedling after seven days', description: 'I measured it with a ruler: 6 cm.', reflection: 'I learned that the plant in the dark box grew tall but pale.',
      mediaIds: [await png(4, { sky: '#d7f0ff', hill: '#7cb342', accent: '#00897b' })], classId: classA.id, subjectId: subj('SCI'), visibility: 'CLASS', mode: 'SUBMIT', workDate: ctx.today, showsOtherChildren: false, confirmNoUnconsentedStudents: true,
    });
    await c.ok(lead, 'POST', `/schools/${sid}/portfolio/items/${photo.id}/review`, { decision: 'APPROVE', note: 'Careful measuring, Abel.' });
    await c.ok(lead, 'POST', `/schools/${sid}/portfolio/items/${photo.id}/feedback`, { body: 'Your drawing and your numbers match. Next time write the date under each measurement.' });
    await c.ok(lead, 'PUT', `/schools/${sid}/portfolio/items/${photo.id}/featured?scope=CLASS`);
    await c.ok(ctx.phone(21), 'POST', `/schools/${sid}/portfolio/items/${photo.id}/comments`, { body: 'We are very proud of you.' });
    // 2. writing, submitted and waiting
    const story = await c.ok(abel, 'POST', `/schools/${sid}/portfolio/items`, {
      itemType: 'TEXT', title: 'A day at the market', textContent: 'On Saturday I went to the market with my mother. We bought tomatoes, onions and a small basket. I carried the basket home.', reflection: 'I want to add more describing words.',
      classId: classA.id, subjectId: subj('ENG'), visibility: 'GUARDIANS', mode: 'SUBMIT', workDate: ctx.today,
    });
    // 3. a document that needs changes
    const doc = await c.ok(abel, 'POST', `/schools/${sid}/portfolio/items`, {
      itemType: 'DOCUMENT', title: 'Fractions project notes', description: 'Notes for our fractions poster.', classId: classA.id, subjectId: subj('MATH'), visibility: 'GUARDIANS', mode: 'SUBMIT', confirmNoUnconsentedStudents: true,
      mediaIds: [await uploadMedia(c, abel, { purpose: 'PORTFOLIO', contextType: 'SCHOOL', contextId: sid, filename: 'notes.pdf', mimeType: 'application/pdf', bytes: makePdf('Fractions project notes', ['Halves, quarters and eighths.', 'Draft: pictures still to add.']) })],
    });
    await c.ok(lead, 'POST', `/schools/${sid}/portfolio/items/${doc.id}/review`, { decision: 'REQUEST_CHANGES', note: 'Please add the pictures you mention before we show it.' });
    // 4. a draft
    await c.ok(abel, 'POST', `/schools/${sid}/portfolio/items`, { itemType: 'TEXT', title: 'My favourite book (draft)', textContent: 'Not finished yet.', classId: classA.id, mode: 'DRAFT' });
    // a collection of the approved item, sent for approval
    const coll = await c.ok(abel, 'POST', `/schools/${sid}/portfolio/collections`, { title: 'Science term 1', collectionType: 'SUBJECT', classId: classA.id, subjectId: subj('SCI'), itemIds: [photo.id], visibility: 'GUARDIANS', description: 'Experiments I did this term.' });
    await c.ok(abel, 'POST', `/schools/${sid}/portfolio/collections/${coll.id}/submit`);
    void story;
  });

  await ctx.step('teacher quick capture, a second student item', async () => {
    const beza = ctx.students['Beza Bekele'];
    const bezaItems = list(await c.ok(lead, 'GET', `/schools/${sid}/students/${beza.id}/portfolio`));
    if (!bezaItems.some((i) => i.title.startsWith('Beza explained'))) {
      await c.ok(lead, 'POST', `/schools/${sid}/classes/${classA.id}/portfolio/quick-capture`, {
        itemType: 'TEXT', studentId: beza.id, title: 'Beza explained equal fractions to the class', textContent: 'During maths Beza drew a pizza on the board and showed that 2/4 and 1/2 are equal.', reflection: 'A clear explanation.', visibility: 'GUARDIANS', workDate: ctx.today,
        subjectId: ctx.subjects.MATH.id,
      });
    }
    if (hana && !list(await c.ok(hana, 'GET', `/schools/${sid}/portfolio/mine`)).length) {
      await c.ok(hana, 'POST', `/schools/${sid}/portfolio/items`, { itemType: 'TEXT', title: 'My drawing of a plant', textContent: 'I drew the roots, the stem and the leaves and wrote their names.', classId: classA.id, subjectId: ctx.subjects.SCI.id, visibility: 'GUARDIANS', mode: 'SUBMIT' });
    }
  });
}
