// Quizzes (all eight question types, taken by students, an essay marked, scores sent to the gradebook and published, answers
// released), a question bank with a second-person approval, and an online exam sitting with an access code.
import { addDays, instantAt } from './dates.mjs';

const list = (r) => (Array.isArray(r) ? r : r?.items ?? []);

/** The eight kinds of question, each with the answer that is right and one that is not. */
const QUESTIONS = [
  { type: 'SINGLE_CHOICE', prompt: 'What is 1/4 + 2/4?', points: 2, options: [['a', '3/8'], ['b', '3/4'], ['c', '1/2'], ['d', '2/4']], key: { optionId: 'b' }, right: { optionText: '3/4' }, wrong: { optionText: '3/8' }, explanation: 'Add the tops and keep the bottom: 1 + 2 = 3, so 3/4.' },
  { type: 'MULTI_CHOICE', prompt: 'Which of these are equal to 1/2?', points: 2, options: [['a', '2/4'], ['b', '3/6'], ['c', '2/3'], ['d', '4/10']], key: { optionIds: ['a', 'b'] }, right: { optionTexts: ['2/4', '3/6'] }, wrong: { optionTexts: ['2/4', '2/3'] }, explanation: '2/4 and 3/6 both simplify to 1/2.' },
  { type: 'TRUE_FALSE', prompt: '5/8 is bigger than 3/4.', points: 1, key: { value: false }, right: { value: false }, wrong: { value: true }, explanation: '3/4 is 6/8, which is more than 5/8.' },
  { type: 'SHORT_TEXT', prompt: 'What is the number below the line of a fraction called?', points: 2, key: { acceptedAnswers: ['denominator'], caseSensitive: false }, right: { text: 'Denominator' }, wrong: { text: 'numerator' }, explanation: 'The denominator tells how many equal parts make a whole.' },
  { type: 'NUMERIC', prompt: 'How many degrees are there in a right angle?', points: 1, key: { number: 90, tolerance: 0 }, right: { number: 90 }, wrong: { number: 180 }, explanation: 'A right angle is a quarter turn: 90 degrees.' },
  { type: 'ESSAY', prompt: 'Explain how you decide which is bigger, 2/3 or 3/5.', points: 5, key: {}, right: { text: 'I change both to fifteenths: 2/3 is 10/15 and 3/5 is 9/15, so 2/3 is bigger.' }, wrong: { text: '2/3 is bigger because it looks bigger.' }, explanation: 'Use a common denominator.' },
  { type: 'MATCHING', prompt: 'Match each fraction with its decimal.', points: 3, options: [['l1', '1/2'], ['l2', '1/4'], ['l3', '3/4']], targets: [['r1', '0.5'], ['r2', '0.25'], ['r3', '0.75']], key: { pairs: [{ leftId: 'l1', rightId: 'r1' }, { leftId: 'l2', rightId: 'r2' }, { leftId: 'l3', rightId: 'r3' }] }, right: { pairTexts: [['1/2', '0.5'], ['1/4', '0.25'], ['3/4', '0.75']] }, wrong: { pairTexts: [['1/2', '0.25'], ['1/4', '0.5'], ['3/4', '0.75']] }, explanation: 'Divide the top by the bottom.' },
  { type: 'ORDERING', prompt: 'Put these in order from smallest to largest.', points: 2, options: [['x', '1/4'], ['y', '1/2'], ['z', '3/4']], key: { order: ['x', 'y', 'z'] }, right: { orderTexts: ['1/4', '1/2', '3/4'] }, wrong: { orderTexts: ['3/4', '1/2', '1/4'] }, explanation: 'Quarters, then halves, then three quarters.' },
];

/** The server gives options their own ids, so an answer is built from the texts the student sees. */
function answerFor(serverQuestion, spec) {
  const idOf = (list, text) => (list ?? []).find((o) => o.text === text)?.id;
  if (spec.optionText) return { optionId: idOf(serverQuestion.options, spec.optionText) };
  if (spec.optionTexts) return { optionIds: spec.optionTexts.map((t) => idOf(serverQuestion.options, t)) };
  if (spec.pairTexts) return { pairs: spec.pairTexts.map(([l, r]) => ({ leftId: idOf(serverQuestion.options, l), rightId: idOf(serverQuestion.targets, r) })) };
  if (spec.orderTexts) return { order: spec.orderTexts.map((t) => idOf(serverQuestion.options, t)) };
  return spec;
}

const toQuestion = (q) => ({
  type: q.type, prompt: q.prompt, points: q.points, explanation: q.explanation, key: q.key,
  ...(q.options ? { options: q.options.map(([id, text]) => ({ id, text })) } : {}),
  ...(q.targets ? { targets: q.targets.map(([id, text]) => ({ id, text })) } : {}),
});

export async function seedQuizzes(ctx) {
  const { c } = ctx;
  const sid = ctx.sid;
  const classA = ctx.classes['5A'];
  const base = `/schools/${sid}/classes/${classA.id}`;
  const t = ctx.as('tmath');
  const studentAs = (name) => (ctx.codes[name] ? `student:${ctx.codes[name]}` : undefined);
  ctx.area('Quizzes, question bank and online exam');

  await ctx.step('quiz with eight kinds of question, taken by four students, essay marked, scores published, answers released', async () => {
    const quizzes = list(await c.ok(t, 'GET', `${base}/quizzes`));
    if (quizzes.some((q) => q.title === 'Fractions quiz')) return;
    let quiz = await c.ok(t, 'POST', `${base}/quizzes`, {
      title: 'Fractions quiz', subjectId: ctx.subjects.MATH.id, academicPeriodId: ctx.term.id, instructions: 'Answer every question. You may try twice; your best attempt counts.',
      closesAt: instantAt(ctx.zone, addDays(ctx.today, 5), '17:00'), timeLimitMinutes: 30, attemptsAllowed: 2, scoringPolicy: 'BEST', answersRelease: 'MANUAL', shuffleOptions: false, weight: 5,
    });
    quiz = await c.ok(t, 'PUT', `${base}/quizzes/${quiz.id}/questions`, { questions: QUESTIONS.map(toQuestion) });
    await c.ok(t, 'PUT', `${base}/quizzes/${quiz.id}/questions/${quiz.questions[0].id}/objectives`, { objectiveIds: [ctx.objectives['M5-FRAC-1'].id] });
    await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/open`);
    const takers = [['Abel Tesfaye', 'right'], ['Beza Bekele', 'wrong'], ['Dawit Haile', 'right'], ['Hana Alemu', 'right']];
    const attempts = [];
    for (const [name, mode] of takers) {
      const who = studentAs(name);
      if (!who) continue;
      const attempt = await c.ok(who, 'POST', `/schools/${sid}/quizzes/${quiz.id}/attempts`, { clientOpId: crypto.randomUUID() });
      const answers = attempt.questions.map((q) => {
        const def = QUESTIONS.find((d) => d.prompt === q.prompt);
        // a few answers are wrong even for a good student
        const good = mode === 'right' && !(name === 'Dawit Haile' && def.type === 'NUMERIC');
        return { questionId: q.id, answer: answerFor(q, good ? def.right : def.wrong) };
      });
      await c.ok(who, 'PUT', `/schools/${sid}/quizzes/${quiz.id}/attempts/${attempt.attemptId}/answers`, { clientOpId: crypto.randomUUID(), answers });
      if (name !== 'Hana Alemu') await c.ok(who, 'POST', `/schools/${sid}/quizzes/${quiz.id}/attempts/${attempt.attemptId}/submit`);
      attempts.push({ name, id: attempt.attemptId, submitted: name !== 'Hana Alemu' });
    }
    // Hana's attempt is left running; closing ends it with what was saved
    await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/close`);
    const essay = quiz.questions.find((q) => q.type === 'ESSAY');
    for (const a of attempts) {
      const detail = await c.ok(t, 'GET', `${base}/quizzes/${quiz.id}/attempts/${a.id}`);
      await c.ok(t, 'PUT', `${base}/quizzes/${quiz.id}/attempts/${a.id}/grades`, {
        expectedVersion: detail.attempt?.version ?? detail.version ?? 0, grades: [{ questionId: essay.id, pointsAwarded: a.name === 'Beza Bekele' ? 1 : 4, feedback: a.name === 'Beza Bekele' ? 'Use a common denominator to compare.' : 'Clear reasoning.' }],
      });
    }
    await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/results/transfer`);
    await c.ok(t, 'POST', `${base}/assessments/${quiz.assessmentId}/publish`);
    await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/release-answers`);
    ctx.quiz = quiz;
  });

  await ctx.step('a second quiz still open for the class (nobody has taken it)', async () => {
    const quizzes = list(await c.ok(t, 'GET', `${base}/quizzes`));
    if (quizzes.some((q) => q.title === 'Geometry quiz (open now)')) return;
    let quiz = await c.ok(t, 'POST', `${base}/quizzes`, {
      title: 'Geometry quiz (open now)', subjectId: ctx.subjects.MATH.id, academicPeriodId: ctx.term.id, closesAt: instantAt(ctx.zone, addDays(ctx.today, 12), '17:00'),
      timeLimitMinutes: 20, attemptsAllowed: 1, answersRelease: 'AT_CLOSE', scoringPolicy: 'BEST',
    });
    quiz = await c.ok(t, 'PUT', `${base}/quizzes/${quiz.id}/questions`, { questions: QUESTIONS.slice(0, 5).map(toQuestion) });
    await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/open`);
  });

  // question bank with a second-person approval, then an online exam made from it
  let bank;
  await ctx.step('question bank (questions written by one teacher, approved by another)', async () => {
    const banks = list(await c.ok(t, 'GET', `/schools/${sid}/question-banks`));
    bank = banks.find((b) => b.name === 'Grade 5 Mathematics bank');
    if (!bank) {
      bank = await c.ok(t, 'POST', `/schools/${sid}/question-banks`, { name: 'Grade 5 Mathematics bank', subjectId: ctx.subjects.MATH.id, gradeLevelId: ctx.grade.id, visibility: 'SCHOOL' });
      const made = [];
      for (const q of QUESTIONS) {
        const r = await c.ok(t, 'POST', `/schools/${sid}/question-banks/${bank.id}/questions`, { ...toQuestion(q), difficulty: 2, language: 'en' });
        made.push({ questionId: r.id, expectedVersion: r.questionVersion });
      }
      // The school requires another person to approve: the first of these who may (not the author) does.
      let approved = false;
      for (const key of ['admin', 'tsci', 't5a']) {
        const r = await c.call(ctx.as(key), 'POST', `/schools/${sid}/question-banks/${bank.id}/questions/approve`, { questions: made });
        if (r.status < 300) {
          approved = true;
          break;
        }
      }
      if (!approved) throw new Error('nobody could approve the questions');
      // three more, left as drafts so the approval queue is not empty
      for (const q of QUESTIONS.slice(0, 3)) {
        await c.ok(t, 'POST', `/schools/${sid}/question-banks/${bank.id}/questions`, { ...toQuestion({ ...q, prompt: `${q.prompt} (new draft)` }), difficulty: 3, language: 'en' });
      }
    }
    ctx.bank = bank;
  });

  await ctx.step('online exam from the bank (access code, two students take it)', async () => {
    const quizzes = list(await c.ok(t, 'GET', `${base}/quizzes`));
    if (quizzes.some((q) => q.title === 'Mathematics term exam (online)')) return;
    const bankQuestions = list(await c.ok(t, 'GET', `/schools/${sid}/question-banks/${ctx.bank.id}/questions`)).filter((q) => q.status === 'APPROVED').slice(0, 6);
    const quiz = await c.ok(t, 'POST', `${base}/quizzes`, { title: 'Mathematics term exam (online)', subjectId: ctx.subjects.MATH.id, academicPeriodId: ctx.term.id, weight: 10 });
    await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/questions/from-bank`, { questionIds: bankQuestions.map((q) => q.id), seed: 7 });
    const opens = new Date(Date.now() - 5 * 60_000).toISOString();
    const closes = instantAt(ctx.zone, addDays(ctx.today, 6), '17:00');
    let sitting = await c.call(t, 'POST', `${base}/quizzes/${quiz.id}/sitting`, { opensAt: opens, closesAt: closes, durationMinutes: 40, questionsPerPage: 3, resultsRelease: 'MANUAL', singleDevice: true, shuffleQuestions: true, shuffleOptions: true });
    if (sitting.status >= 300) throw new Error(`sitting -> ${sitting.status} ${JSON.stringify(sitting.body).slice(0, 200)}`);
    sitting = sitting.body;
    const code = (await c.ok(t, 'POST', `${base}/quizzes/${quiz.id}/sitting/access-code`)).code;
    ctx.out.notes.push(`Online exam "Mathematics term exam (online)" in 5A: access code ${code} (shown once; a new one can be made on the sitting page).`);
    for (const [name, submit] of [['Abel Tesfaye', true], ['Hana Alemu', false]]) {
      const who = studentAs(name);
      if (!who) continue;
      const device = crypto.randomUUID().replaceAll('-', '');
      const start = await c.ok(who, 'POST', `/schools/${sid}/exams/${sitting.id}/start`, { accessCode: code, deviceKey: device });
      const paper = await c.ok(who, 'POST', `/schools/${sid}/exams/${sitting.id}/paper`, { deviceKey: device, page: 0 });
      const answers = paper.questions.map((q) => {
        const def = QUESTIONS.find((d) => d.prompt === q.prompt);
        return { questionId: q.id, answer: def ? answerFor(q, def.right) : { text: 'n/a' } };
      });
      await c.ok(who, 'PUT', `/schools/${sid}/exams/${sitting.id}/answers`, { attemptId: start.attemptId, deviceKey: device, sequence: 1, answers });
      if (submit) await c.ok(who, 'POST', `/schools/${sid}/exams/${sitting.id}/submit`, { attemptId: start.attemptId, deviceKey: device });
    }
  });
}
