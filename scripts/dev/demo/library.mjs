// Digital library (categories, resources of several kinds and audiences, a collection) and lesson plans in every review state.
import { addDays } from './dates.mjs';
import { makePdf, uploadMedia } from '../lib/files.mjs';

export async function seedLibrary(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Digital library');
  ctx.library = {};

  await ctx.step('categories, resources (PDF, notes, link, draft) and a collection', async () => {
    const cats = await c.ok(admin, 'GET', `/schools/${sid}/library/categories`);
    const catList = Array.isArray(cats) ? cats : cats.items ?? [];
    const cat = {};
    for (const [key, en, am] of [['math', 'Mathematics', 'ሒሳብ'], ['read', 'Reading', 'ንባብ'], ['sci', 'Science', 'ሳይንስ']]) {
      cat[key] = catList.find((x) => x.name?.en === en) ?? (await c.ok(admin, 'POST', `/schools/${sid}/library/categories`, { name: { en, am }, sortOrder: catList.length }));
    }
    const existing = await ctx.list(admin, `/schools/${sid}/library/resources?status=PUBLISHED`);
    const draftsAlso = await ctx.list(admin, `/schools/${sid}/library/resources?status=DRAFT`).catch(() => []);
    const have = (title) => [...existing, ...draftsAlso].find((r) => r.title === title);
    const defs = [
      { key: 'fractions', who: 'tmath', title: 'Fractions practice sheet', type: 'PDF', subject: 'MATH', cat: 'math', lines: ['Add the fractions.', '1) 1/4 + 2/4 =', '2) 3/8 + 1/8 =', '3) 2/6 + 3/6 =', 'Compare: which is bigger, 3/4 or 2/3?'], rules: [{ type: 'SCHOOL', audienceRoles: ['STUDENT', 'TEACHER', 'GUARDIAN'] }], objectives: ['M5-FRAC-1', 'M5-FRAC-2'], publish: true },
      { key: 'plants', who: 'tsci', title: 'How plants grow: class notes', type: 'NOTES', subject: 'SCI', cat: 'sci', lines: ['Plants need water, light, air and soil.', 'Parts of a plant: root, stem, leaf, flower.'], rules: [{ type: 'GRADE_LEVEL', gradeLevelId: ctx.grade.id, audienceRoles: ['STUDENT', 'TEACHER'] }], objectives: ['S5-PLANT-1', 'S5-PLANT-2'], publish: true },
      { key: 'reading', who: 'teng', title: 'Reading: The Lion and the Mouse', type: 'DOCUMENT', subject: 'ENG', cat: 'read', lines: ['A short fable with five questions.', 'Read the story and find the main idea.'], rules: [{ type: 'CLASS', classId: ctx.classes['5A'].id, audienceRoles: ['STUDENT', 'TEACHER', 'GUARDIAN'] }], objectives: ['E5-READ-1'], publish: true },
      { key: 'draft', who: 't5a', title: 'Amharic reading list (draft)', type: 'DOCUMENT', subject: 'AMH', cat: 'read', lines: ['Draft list of stories for term 2.'], rules: [], objectives: ['A5-READ-1'], publish: false },
    ];
    for (const d of defs) {
      let res = have(d.title);
      const fresh = !res;
      if (fresh) {
        const mediaId = await uploadMedia(c, ctx.as(d.who), { purpose: 'LIBRARY', contextType: 'SCHOOL', contextId: sid, filename: `${d.key}.pdf`, mimeType: 'application/pdf', bytes: makePdf(d.title, d.lines) });
        res = await c.ok(ctx.as(d.who), 'POST', `/schools/${sid}/library/resources`, {
          title: d.title, resourceType: d.type, ownerType: 'TEACHER', mediaId, licenseType: 'OWNED', languageCode: 'en', gradeLevelId: ctx.grade.id,
          subjectId: ctx.subjects[d.subject].id, categoryId: cat[d.cat].id, downloadable: true, authorName: 'Demo teacher', description: `${d.title} for Grade 5.`, rightsConfirmed: true,
        });
        const ids = d.objectives.map((o) => ctx.objectives[o]?.id).filter(Boolean);
        if (ids.length) await c.ok(ctx.as(d.who), 'PUT', `/schools/${sid}/library/resources/${res.id}/objectives`, { objectiveIds: ids });
      }
      if (d.publish && res.status !== 'PUBLISHED') {
        // a teacher shares with the classes they teach; school-wide sharing is a library manager's (the administrator's) to give
        const schoolWide = d.rules.some((r) => r.type === 'SCHOOL');
        await c.ok(schoolWide ? ctx.as('admin') : ctx.as(d.who), 'PUT', `/schools/${sid}/library/resources/${res.id}/access`, { rules: d.rules });
        res = await c.ok(ctx.as(d.who), 'POST', `/schools/${sid}/library/resources/${res.id}/publish`, { rightsConfirmed: true });
      }
      ctx.library[d.key] = res;
    }
    // an external link (no hosted video: a link)
    const linkExisting = have('Fractions explained: video link');
    if (linkExisting) ctx.library.link = linkExisting;
    else {
      const link = await c.ok(ctx.as('tmath'), 'POST', `/schools/${sid}/library/resources`, {
        title: 'Fractions explained: video link', resourceType: 'VIDEO', ownerType: 'TEACHER', externalUrl: 'https://example.org/demo/fractions', licenseType: 'PUBLIC_DOMAIN',
        languageCode: 'en', gradeLevelId: ctx.grade.id, subjectId: ctx.subjects.MATH.id, categoryId: cat.math.id, rightsConfirmed: true, description: 'A link to an invented example page.',
      });
      await c.ok(ctx.as('admin'), 'PUT', `/schools/${sid}/library/resources/${link.id}/access`, { rules: [{ type: 'SCHOOL', audienceRoles: ['STUDENT', 'TEACHER', 'GUARDIAN'] }] });
      ctx.library.link = await c.ok(ctx.as('tmath'), 'POST', `/schools/${sid}/library/resources/${link.id}/publish`, { rightsConfirmed: true });
    }
    const colls = await ctx.list(ctx.as('tmath'), `/schools/${sid}/library/collections`);
    if (!colls.some((x) => x.title === 'Term 1 revision pack')) {
      const coll = await c.ok(ctx.as('tmath'), 'POST', `/schools/${sid}/library/collections`, { title: 'Term 1 revision pack', description: 'Practice material for the end-of-term exam.', visibility: 'SCHOOL' });
      const ids = [ctx.library.fractions, ctx.library.link].filter(Boolean).map((r) => r.id);
      await c.ok(ctx.as('tmath'), 'PUT', `/schools/${sid}/library/collections/${coll.id}/items`, { resourceIds: ids });
    }
  });
}

/** A value for each section of a template: text, or a short list of activities. */
function contentFor(template, topic) {
  const out = {};
  for (const f of template.fields) {
    if (f.type === 'ACTIVITIES') out[f.key] = [{ description: 'Warm-up questions on the board', minutes: 5 }, { description: `Teach: ${topic}`, minutes: 20 }, { description: 'Pair work and checking answers', minutes: 15 }];
    else if (f.required || f.key === 'homework') out[f.key] = `${f.label.en}: ${topic}. (Demo text.)`;
  }
  return out;
}

export async function seedLessonPlans(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  ctx.area('Lesson plans');
  await ctx.step('reviewers appointed', async () => {
    const list = await c.ok(ctx.as('admin'), 'GET', `/schools/${sid}/lesson-plan-reviewers`);
    const have = (Array.isArray(list) ? list : list.items ?? []).some((r) => r.userId === ctx.staff.t5a.userId);
    if (!have) await c.ok(ctx.as('admin'), 'POST', `/schools/${sid}/lesson-plan-reviewers`, { userId: ctx.staff.t5a.userId });
  });

  await ctx.step('lesson plans: approved, changes asked, waiting for review, draft', async () => {
    const templates = await c.ok(ctx.as('tmath'), 'GET', `/schools/${sid}/lesson-plan-templates`);
    const tpl = (level) => (Array.isArray(templates) ? templates : templates.items ?? []).find((t) => t.planLevel === level && t.isDefault);
    const mine = async (key) => ctx.list(ctx.as(key), `/schools/${sid}/lesson-plans?scope=MINE`);
    const have = async (key, title) => (await mine(key)).some((p) => (p.plan ?? p).title === title);
    const tomorrow = addDays(ctx.today, 1);
    const defs = [
      { key: 'tmath', title: 'Adding fractions with like denominators', level: 'DAILY', cls: '5A', subj: 'MATH', topic: 'adding fractions', date: tomorrow, objectives: ['M5-FRAC-1'], resources: ['fractions'], flow: 'approve' },
      { key: 'tsci', title: 'The parts of a plant', level: 'DAILY', cls: '5A', subj: 'SCI', topic: 'parts of a plant', date: addDays(ctx.today, 2), objectives: ['S5-PLANT-1'], resources: ['plants'], flow: 'changes' },
      { key: 'teng', title: 'Finding the main idea', level: 'DAILY', cls: '5B', subj: 'ENG', topic: 'the main idea of a text', date: addDays(ctx.today, 3), objectives: ['E5-READ-1'], resources: ['reading'], flow: 'submit' },
      { key: 'tmath', title: 'Term 2 scheme of work: geometry and decimals', level: 'TERM', cls: '5B', subj: 'MATH', topic: 'geometry and decimals', objectives: ['M5-GEO-1', 'M5-DEC-1'], resources: [], flow: 'draft' },
    ];
    for (const d of defs) {
      if (await have(d.key, d.title)) continue;
      const tpl1 = tpl(d.level);
      if (!tpl1) throw new Error(`no default template for ${d.level}`);
      const body = { title: d.title, planLevel: d.level, classId: ctx.classes[d.cls].id, subjectId: ctx.subjects[d.subj].id, content: contentFor(tpl1, d.topic) };
      if (d.date) body.planDate = d.date;
      if (d.level === 'TERM') body.academicPeriodId = ctx.terms[1].id;
      let plan = await c.ok(ctx.as(d.key), 'POST', `/schools/${sid}/lesson-plans`, body);
      const planId = plan.plan.id;
      const ids = d.objectives.map((o) => ctx.objectives[o]?.id).filter(Boolean);
      if (ids.length) await c.ok(ctx.as(d.key), 'PUT', `/schools/${sid}/lesson-plans/${planId}/objectives`, { objectiveIds: ids });
      const res = d.resources.map((r) => ctx.library?.[r]?.id).filter(Boolean);
      if (res.length) plan = await c.ok(ctx.as(d.key), 'PUT', `/schools/${sid}/lesson-plans/${planId}/resources`, { resourceIds: res });
      if (d.flow === 'draft') continue;
      plan = await c.ok(ctx.as(d.key), 'POST', `/schools/${sid}/lesson-plans/${planId}/submit`);
      if (d.flow === 'approve') await c.ok(ctx.as('t5a'), 'POST', `/schools/${sid}/lesson-plans/${planId}/review`, { decision: 'APPROVED', revision: plan.plan.revision, comment: 'Clear and well timed. Thank you.' });
      if (d.flow === 'changes') await c.ok(ctx.as('t5a'), 'POST', `/schools/${sid}/lesson-plans/${planId}/review`, { decision: 'CHANGES_REQUESTED', revision: plan.plan.revision, comment: 'Please add how you will check that every child understood the parts.' });
    }
  });
}
