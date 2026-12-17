// Grading: a scheme from the country's template, a rubric, assessment plans, assessments with marks, marklists (published, waiting
// for approval, draft, with an amendment), period grades and class results with ranks.
import { STUDENTS } from './cast.mjs';

/** A repeatable score of student number i, between 38 and 97. */
export const scoreOf = (i, seed, max = 100) => Math.round(((38 + ((i * 37 + seed * 11) % 60)) / 100) * max * 10) / 10;

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

export async function seedGrading(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const admin = ctx.as('admin');
  ctx.area('Grading');
  ctx.grading = { plans: {}, assessments: {}, marklists: {} };

  await ctx.step('grading scheme from the country template, a rubric', async () => {
    const schemes = list(await c.ok(admin, 'GET', `/schools/${sid}/grading/schemes`));
    let own = schemes.find((s) => !s.template && s.name.startsWith('Demo'));
    if (!own) {
      const template = schemes.find((s) => s.template && s.schemeType === 'LETTER') ?? schemes.find((s) => s.template);
      own = await c.ok(admin, 'POST', `/schools/${sid}/grading/schemes/from-template/${template.id}`);
      own = await c.ok(admin, 'PUT', `/schools/${sid}/grading/schemes/${own.id}`, { ...own, name: 'Demo letter grades (A to F)' });
      await c.ok(admin, 'POST', `/schools/${sid}/grading/schemes/${own.id}/default`);
    }
    ctx.grading.scheme = own;
    const rubrics = list(await c.ok(ctx.as('teng'), 'GET', `/schools/${sid}/grading/rubrics`));
    let rubric = rubrics.find((r) => r.title === 'Writing project rubric');
    rubric ??= await c.ok(ctx.as('teng'), 'POST', `/schools/${sid}/grading/rubrics`, {
      title: 'Writing project rubric', description: 'Four criteria, four levels.', visibility: 'SCHOOL',
      criteria: ['Ideas', 'Organisation', 'Language', 'Presentation'].map((t) => ({
        title: t, weight: 1, levels: [['Excellent', 5], ['Good', 4], ['Fair', 3], ['Needs work', 1]].map(([label, points]) => ({ label, points, description: `${t}: ${label.toLowerCase()}` })),
      })),
    });
    ctx.grading.rubric = rubric;
  });

  const subjects = [
    // class, subject code, teacher key, seed, how far the marklist goes
    ['5A', 'MATH', 'tmath', 1, 'published'],
    ['5A', 'ENG', 'teng', 2, 'published'],
    ['5A', 'SCI', 'tsci', 3, 'published'],
    ['5A', 'AMH', 't5a', 4, 'published'],
    ['5B', 'MATH', 'tmath', 5, 'submitted'],
    ['5B', 'SCI', 'tsci', 6, 'draft'],
  ];

  for (const [className, code, teacherKey, seed, upTo] of subjects) {
    await ctx.step(`${className} ${code}: plan, marks, marklist (${upTo})`, async () => {
      const t = ctx.as(teacherKey);
      const classId = ctx.classes[className].id;
      const subjectId = ctx.subjects[code].id;
      const base = `/schools/${sid}/classes/${classId}`;
      const period = ctx.term;
      let plan = list(await c.ok(t, 'GET', `${base}/assessment-plans`)).find((p) => p.subjectId === subjectId && p.academicPeriodId === period.id);
      plan ??= await c.ok(t, 'POST', `${base}/assessment-plans`, {
        subjectId, academicPeriodId: period.id, gradingSchemeId: ctx.grading.scheme.id,
        components: [{ name: 'Coursework', componentType: 'TEST', maxScore: 100, weightPct: 40 }, { name: 'Final exam', componentType: 'FINAL', maxScore: 100, weightPct: 60 }],
      });
      if (plan.status === 'DRAFT') plan = await c.ok(t, 'POST', `${base}/assessment-plans/${plan.id}/activate`);
      const comps = Object.fromEntries(plan.components.map((x) => [x.name, x]));
      ctx.grading.plans[`${className}:${code}`] = plan;

      const students = ctx.students;
      const roster = STUDENTS[className].map(([g, f]) => students[`${g} ${f}`]);
      const existing = list(await c.ok(t, 'GET', `${base}/assessments`)).filter((a) => a.subjectId === subjectId);
      const mk = async (title, type, component, max, offset, extra = {}) => {
        let a = existing.find((x) => x.title === title);
        const fresh = !a;
        a ??= await c.ok(t, 'POST', `${base}/assessments`, { title, assessmentType: type, subjectId, academicPeriodId: period.id, maxScore: max, assessedOn: ctx.today, ...extra });
        if (!a.assessmentPlanComponentId) {
          let link = await c.call(t, 'PUT', `${base}/assessments/${a.id}/component`, { componentId: component.id });
          if (link.status === 400 && link.body?.code === 'grading.reason_required') {
            link = await c.call(t, 'PUT', `${base}/assessments/${a.id}/component`, { componentId: component.id, reasonCode: 'SCHOOL_POLICY' });
          }
          if (link.status >= 300) throw new Error(`component -> ${link.status} ${JSON.stringify(link.body).slice(0, 200)}`);
        }
        if (fresh || !a.counts?.marked) {
          const entries = roster.map((st, i) => {
            if (i === 7) return { studentId: st.id, excused: true };
            if (i === 10 && offset === 0) return { studentId: st.id, absent: true };
            return { studentId: st.id, score: scoreOf(i, seed + offset, max) };
          });
          const res = await c.ok(t, 'PUT', `${base}/assessments/${a.id}/results`, { entries });
          const bad = (res.results ?? res.entries ?? []).filter((r) => r.status === 'REJECTED');
          if (bad.length) throw new Error(`marks rejected: ${JSON.stringify(bad[0]).slice(0, 200)}`);
        }
        ctx.grading.assessments[`${className}:${code}:${title}`] = a;
        return a;
      };
      await mk(`${ctx.subjects[code].name} unit test`, 'EXAM', comps.Coursework, 100, 0);
      const exam = await mk(`${ctx.subjects[code].name} term 1 exam`, 'EXAM', comps['Final exam'], 100, 3);
      if (upTo === 'draft') return;

      let marklist = list(await c.ok(t, 'GET', `${base}/marklists`)).find((m) => m.subjectId === subjectId && m.academicPeriodId === period.id);
      marklist ??= await c.ok(t, 'POST', `${base}/marklists`, { subjectId, academicPeriodId: period.id });
      if (marklist.status === 'DRAFT' || marklist.status === 'REOPENED') marklist = await c.ok(t, 'POST', `${base}/marklists/${marklist.id}/submit`);
      if (upTo === 'submitted') {
        ctx.grading.marklists[`${className}:${code}`] = marklist;
        return;
      }
      if (marklist.status === 'SUBMITTED' && marklist.approvalRequired) marklist = await c.ok(admin, 'POST', `${base}/marklists/${marklist.id}/approve`);
      if (marklist.status !== 'PUBLISHED') marklist = await c.ok(admin, 'POST', `${base}/marklists/${marklist.id}/publish`);
      ctx.grading.marklists[`${className}:${code}`] = marklist;
      ctx.grading.exam = ctx.grading.exam ?? {};
      ctx.grading.exam[`${className}:${code}`] = exam;
    });
  }

  await ctx.step('an amendment waiting for a decision on a published marklist', async () => {
    const ml = ctx.grading.marklists['5A:MATH'];
    if (!ml) return;
    const base = `/schools/${sid}/classes/${ctx.classes['5A'].id}`;
    const pending = list(await c.ok(ctx.as('tmath'), 'GET', `${base}/marklists/${ml.id}/amendments`));
    if (pending.length) return;
    const assessment = ctx.grading.assessments['5A:MATH:Mathematics term 1 exam'];
    const student = ctx.students['Beza Bekele'];
    const current = scoreOf(1, 1 + 3, 100);
    await c.ok(ctx.as('tmath'), 'POST', `${base}/marklists/${ml.id}/amendments`, {
      target: 'RESULT', assessmentId: assessment.id, studentId: student.id, newScore: Math.min(100, current + 4), reasonCode: 'RECHECK', note: 'Re-marked question 7 (demo).',
    });
  });

  await ctx.step('period grades commented, class results computed with ranks, conduct and comments, published (5A)', async () => {
    const className = '5A';
    const base = `/schools/${sid}/classes/${ctx.classes[className].id}`;
    const lead = ctx.as('t5a');
    const grades = await c.ok(lead, 'GET', `${base}/period-grades?subjectId=${ctx.subjects.MATH.id}&academicPeriodId=${ctx.term.id}`);
    const lines = (grades.periodGrades ?? grades.items ?? list(grades)).filter((g) => g.status !== 'PUBLISHED');
    const before = await c.ok(lead, 'GET', `${base}/period-results?academicPeriodId=${ctx.term.id}`);
    if ((before.results ?? []).some((r) => r.status === 'PUBLISHED')) return;
    const results = await c.ok(lead, 'POST', `${base}/period-results/compute`, { academicPeriodId: ctx.term.id });
    const rows = results.results ?? [];
    if (rows.every((r) => r.status === 'PUBLISHED')) return;
    for (const [i, r] of rows.entries()) {
      await c.ok(lead, 'PUT', `${base}/period-results/${r.id}`, {
        conductLabel: i % 5 === 4 ? 'Good' : 'Very good',
        homeroomComment: i % 3 === 0 ? 'A thoughtful, hard-working pupil.' : i % 3 === 1 ? 'Keeps improving; reads more at home.' : 'Helps classmates and takes part well.',
      });
    }
    await c.ok(lead, 'POST', `${base}/period-results/publish`, { academicPeriodId: ctx.term.id });
    void lines;
  });

  await ctx.step('a rubric-marked writing project in 5B (not part of a plan)', async () => {
    const t = ctx.as('teng');
    const base = `/schools/${sid}/classes/${ctx.classes['5B'].id}`;
    const existing = list(await c.ok(t, 'GET', `${base}/assessments`));
    if (existing.some((a) => a.title === 'Writing project (rubric)')) return;
    const rubric = await c.ok(t, 'GET', `/schools/${sid}/grading/rubrics/${ctx.grading.rubric.id}`);
    const a = await c.ok(t, 'POST', `${base}/assessments`, {
      title: 'Writing project (rubric)', assessmentType: 'PROJECT', subjectId: ctx.subjects.ENG.id, academicPeriodId: ctx.term.id, rubricId: rubric.id, maxScore: rubric.maxPoints, assessedOn: ctx.today,
    });
    const names = ['Mekdes Alemu', 'Nahom Tesfaye', 'Rediet Haile', 'Samson Bekele'];
    const entries = names.map((n, i) => ({
      studentId: ctx.students[n].id,
      rubricScores: rubric.criteria.map((cr, j) => ({ criterionId: cr.id, levelId: cr.levels[(i + j) % 3].id, comment: j === 0 ? 'Good ideas.' : undefined })),
    }));
    await c.ok(t, 'PUT', `${base}/assessments/${a.id}/results`, { entries });
  });

  await ctx.step('mastery recorded by teachers on curriculum objectives', async () => {
    const levels = ['PROFICIENT', 'DEVELOPING', 'MASTERED', 'EMERGING'];
    const mastery = await c.call(ctx.as('tmath'), 'GET', `/schools/${sid}/curriculum/students/${ctx.students['Abel Tesfaye'].id}/mastery`);
    if (mastery.status === 200 && list(mastery.body).length) return;
    const rows = [
      ['tmath', 'Abel Tesfaye', 'M5-FRAC-1'], ['tmath', 'Abel Tesfaye', 'M5-FRAC-2'], ['tmath', 'Beza Bekele', 'M5-FRAC-1'], ['tmath', 'Hana Alemu', 'M5-FRAC-1'], ['tmath', 'Dawit Haile', 'M5-GEO-1'],
      ['tsci', 'Abel Tesfaye', 'S5-PLANT-1'], ['tsci', 'Hana Alemu', 'S5-PLANT-2'], ['teng', 'Abel Tesfaye', 'E5-READ-1'], ['teng', 'Beza Bekele', 'E5-READ-2'],
    ];
    for (const [i, [who, name, code]] of rows.entries()) {
      await c.ok(ctx.as(who), 'POST', `/schools/${sid}/curriculum/mastery`, { studentId: ctx.students[name].id, objectiveId: ctx.objectives[code].id, level: levels[i % levels.length], basisNote: 'Observed in class work (demo).' });
    }
  });
}
