// Assignments: individual work (with a file, hand-ins in every state, an extension, counted in the gradebook), group work with a
// group mark, and one that is still a draft or scheduled.
import { addDays, instantAt } from './dates.mjs';
import { makePdf, makePng, uploadMedia } from '../lib/files.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedAssignments(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Assignments');
  ctx.assignments = {};
  const classA = ctx.classes['5A'];
  const due = (days) => instantAt(ctx.zone, addDays(ctx.today, days), '17:00');
  const studentAs = (name) => (ctx.codes[name] ? `student:${ctx.codes[name]}` : undefined);

  const existing = async (key) => list(await c.ok(ctx.as(key), 'GET', `/schools/${sid}/classes/${classA.id}/assignments`));
  const find = (all, title) => all.find((a) => a.title === title);

  await ctx.step('individual homework with a worksheet, hand-ins and returns, an extension, counted in the gradebook', async () => {
    const t = ctx.as('tmath');
    let a = find(await existing('tmath'), 'Fractions homework');
    if (!a) {
      const worksheet = await uploadMedia(c, t, { purpose: 'ASSIGNMENT', contextType: 'SCHOOL', contextId: sid, filename: 'fractions-homework.pdf', mimeType: 'application/pdf', bytes: makePdf('Fractions homework', ['Do exercises 1 to 6.', 'Show how you worked each answer.']) });
      a = await c.ok(t, 'POST', `/schools/${sid}/assignments`, {
        title: 'Fractions homework', assignmentType: 'HOMEWORK', classId: classA.id, subjectId: ctx.subjects.MATH.id, academicPeriodId: ctx.term.id,
        instructions: 'Do the six exercises in the worksheet and write your answers. You may hand in a photo of your page.', dueAt: due(4), allowLate: true, lateUntil: due(7),
        maxAttempts: 2, submissionTypes: ['TEXT', 'PHOTO', 'FILE'], mediaIds: [worksheet], mode: 'PUBLISH',
      });
      await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/objectives`, { objectiveIds: [ctx.objectives['M5-FRAC-1'].id, ctx.objectives['M5-FRAC-2'].id].filter(Boolean) });
      ctx.assignments.homework = a;
      const hand = async (name, text, mode, withPhoto) => {
        const who = studentAs(name);
        if (!who) return undefined;
        const mediaIds = [];
        if (withPhoto) {
          const st = ctx.students[name];
          mediaIds.push(await uploadMedia(c, who, { purpose: 'SUBMISSION', contextType: 'SCHOOL', contextId: sid, filename: 'my-page.png', mimeType: 'image/png', bytes: makePng({ seed: 7, sky: '#fff3d6', hill: '#8bc34a', accent: '#0ea5e9' }) }));
          void st;
        }
        return c.ok(who, 'POST', `/schools/${sid}/assignments/${a.id}/submissions`, { clientOpId: crypto.randomUUID(), mode, textContent: text, mediaIds });
      };
      const abel = await hand('Abel Tesfaye', 'I added the fractions and wrote the answers: 3/4, 4/8 and 5/6.', 'SUBMIT', true);
      const beza = await hand('Beza Bekele', 'I have started question 1 and 2.', 'DRAFT', false);
      const dawit = await hand('Dawit Haile', '1/2 + 1/4 = 3/4. I am not sure about the rest.', 'SUBMIT', false);
      const hana = await hand('Hana Alemu', 'All six done. Question 5 was the hardest.', 'SUBMIT', false);
      if (abel) await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/submissions/${abel.id}/review`, { action: 'RETURN', feedback: 'Well done, Abel. Check question 3 again.' });
      if (dawit) await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/submissions/${dawit.id}/review`, { action: 'REQUEST_RESUBMISSION', feedback: 'Please show your working for question 2 and send it again.' });
      void beza;
      void hana;
      // a student who handed nothing in is marked as missing, another is excused
      await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/students/${ctx.students['Chala Girma'].id}/mark`, { status: 'MISSING' }).catch(() => undefined);
      await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/students/${ctx.students['Eden Desta'].id}/mark`, { status: 'EXCUSED' }).catch(() => undefined);
      // more time for one student
      await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/extensions`, { studentId: ctx.students['Fikru Mulugeta'].id, dueAt: due(6), lateUntil: due(9), reasonCode: 'ILLNESS' });
      // counts in the gradebook (a new ASSIGNMENT assessment of the class)
      const linked = await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/gradebook`, { maxScore: 20, weight: 10, academicPeriodId: ctx.term.id, subjectId: ctx.subjects.MATH.id });
      const assessmentId = (linked.assessment ?? linked).id;
      const marks = { 'Abel Tesfaye': 17, 'Dawit Haile': 12, 'Hana Alemu': 19, 'Beza Bekele': 9 };
      await c.ok(t, 'PUT', `/schools/${sid}/classes/${classA.id}/assessments/${assessmentId}/results`, {
        entries: Object.entries(marks).map(([n, score]) => ({ studentId: ctx.students[n].id, score })),
      });
      // the marks of a homework are published on their own (the term marklist is a later step)
      await c.ok(t, 'POST', `/schools/${sid}/classes/${classA.id}/assessments/${assessmentId}/publish`);
    } else {
      ctx.assignments.homework = a;
    }
  });

  await ctx.step('group project (two groups, a group mark with one adjustment)', async () => {
    const t = ctx.as('tsci');
    let a = find(await existing('tsci'), 'Plant growth experiment');
    if (a) return void (ctx.assignments.group = a);
    a = await c.ok(t, 'POST', `/schools/${sid}/assignments`, {
      title: 'Plant growth experiment', assignmentType: 'PROJECT', classId: classA.id, subjectId: ctx.subjects.SCI.id, academicPeriodId: ctx.term.id,
      instructions: 'In your group, plant a bean seed in two ways (with light and in a dark box). Write what you see after one week.', dueAt: due(10), allowLate: false, groupWork: true,
      maxAttempts: 1, submissionTypes: ['TEXT', 'PHOTO'], mode: 'PUBLISH',
    });
    ctx.assignments.group = a;
    const names = ['Abel Tesfaye', 'Beza Bekele', 'Chala Girma', 'Dawit Haile', 'Eden Desta', 'Fikru Mulugeta'];
    const g1 = await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/groups`, { name: 'Sunflowers', memberIds: names.slice(0, 3).map((n) => ctx.students[n].id) });
    const g2 = await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/groups`, { name: 'Beans', memberIds: names.slice(3).map((n) => ctx.students[n].id) });
    const who = studentAs('Abel Tesfaye');
    if (who) {
      const sub = await c.ok(who, 'POST', `/schools/${sid}/assignments/${a.id}/submissions`, { clientOpId: crypto.randomUUID(), groupId: g1.id, mode: 'SUBMIT', textContent: 'The seed in the light grew a green shoot after four days. The seed in the box was pale and tall.' });
      await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/submissions/${sub.id}/review`, { action: 'RETURN', feedback: 'A careful report. Add a drawing next time.' });
      await c.ok(t, 'PUT', `/schools/${sid}/assignments/${a.id}/groups/${g1.id}/mark`, { score: 17, adjustments: [{ studentId: ctx.students['Chala Girma'].id, score: 15 }] });
    }
    void g2;
  });

  await ctx.step('a draft and a scheduled assignment, a closed one', async () => {
    const all = await existing('teng');
    const t = ctx.as('teng');
    if (!find(all, 'Reading log for the holidays (draft)')) {
      await c.ok(t, 'POST', `/schools/${sid}/assignments`, { title: 'Reading log for the holidays (draft)', assignmentType: 'HOMEWORK', classId: classA.id, subjectId: ctx.subjects.ENG.id, instructions: 'Write the title of each book you read.', dueAt: due(30), mode: 'DRAFT' });
    }
    if (!find(all, 'Poem: My school')) {
      await c.ok(t, 'POST', `/schools/${sid}/assignments`, { title: 'Poem: My school', assignmentType: 'CLASSWORK', classId: classA.id, subjectId: ctx.subjects.ENG.id, instructions: 'Write a four-line poem about your school.', dueAt: due(14), publishAt: instantAt(ctx.zone, addDays(ctx.today, 5), '08:00'), mode: 'PUBLISH' });
    }
    if (!find(all, 'Spelling list 3 (closed)')) {
      const a = await c.ok(t, 'POST', `/schools/${sid}/assignments`, { title: 'Spelling list 3 (closed)', assignmentType: 'REVISION', classId: classA.id, subjectId: ctx.subjects.ENG.id, instructions: 'Learn the ten words.', dueAt: due(1), mode: 'PUBLISH' });
      await c.ok(t, 'POST', `/schools/${sid}/assignments/${a.id}/close`);
    }
  });
}
