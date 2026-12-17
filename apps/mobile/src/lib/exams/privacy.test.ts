import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'exams'), join(SRC, 'components', 'exams'), join(SRC, 'app', 'exams')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const rel = (file: string) => file.slice(SRC.length).replaceAll('\\', '/');
const read = (file: string) => readFileSync(file, 'utf8');
const only = (...names: string[]) => files.filter((file) => names.includes(rel(file)));

/**
 * An exam paper, a child's answers, the access code and the device key are children's data and secrets. These checks read the
 * source and fail when somebody adds a way around the rules: the paper lives on its own screen and nowhere else, the key only in
 * secure storage, and nothing of the teacher's side or of an answer key is ever asked.
 */
describe('exam privacy and answer secrecy', () => {
  it('finds the exam code', () => {
    expect(files.length).toBeGreaterThan(18);
  });

  it("asks only the student's own six endpoints: none of the teacher's (under a class), none that carries a solution", () => {
    const requests = read(join(SRC, 'lib', 'exams', 'requests.ts'));
    const paths = [...requests.matchAll(/'(\/api\/v1\/[^']*)'/g)].map((match) => match[1]!);
    expect(paths).toHaveLength(6);
    for (const path of paths) expect(path).toMatch(/^\/api\/v1\/schools\/\{schoolId\}\/exams(\/|$)/);
    for (const file of files) {
      expect(read(file), rel(file)).not.toMatch(/\/classes\/|\/sitting\/(access-code|accommodations|attempts|cancel|grading-queue|status)|\/question-banks|QuizDetail|QuizAnswerKey|QuizAttemptDetail|QuizQuestionDetail|ExamSittingView/);
    }
  });

  it('names no solution, no verdict and no points anywhere', () => {
    const offenders = files.filter((file) => /correctAnswer|explanation|acceptedAnswers|tolerance|pointsAwarded|isCorrect|\.correct\b|answerKey/.test(read(file))).map(rel);
    expect(offenders).toEqual([]);
  });

  it('asks no review itself: the released review is the quiz screen, and only the API releases it', () => {
    expect(files.filter((file) => /\b(useReview|fetchReview)\b|\/review\b(?!\/\[quizId\])/.test(read(file))).map(rel)).toEqual([]);
    expect(read(join(SRC, 'components', 'exams', 'after-exam.tsx'))).toMatch(/reviewAvailable|cardActions/);
  });

  it('keeps the device key in secure storage only, and the paper nowhere on the phone', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-file-system/, /@\/lib\/offline/, /@\/lib\/sync/, /@\/lib\/db\b/, /localStorage/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(read(file)))).map(rel)).toEqual([]);
    expect(files.filter((file) => /expo-secure-store/.test(read(file))).map(rel)).toEqual(['/lib/exams/device-keys.ts']);
    expect(read(join(SRC, 'lib', 'exams', 'device-keys.ts'))).toMatch(/WHEN_UNLOCKED_THIS_DEVICE_ONLY/);
  });

  it('deletes the device key when the attempt ends', () => {
    for (const name of ['/components/exams/exam-screen.tsx', '/components/exams/exam-intro.tsx', '/components/exams/exam-cards.tsx']) {
      expect(read(join(SRC, name)), name).toMatch(/deviceKeys\.discard\(/);
    }
  });

  it('never puts the device key or the access code in an address, a route or a query string', () => {
    const requests = read(join(SRC, 'lib', 'exams', 'requests.ts'));
    expect(requests).not.toMatch(/query:\s*\{[^}]*(deviceKey|accessCode)/);
    expect(requests.match(/body:\s*\{[^}]*deviceKey/g)).toHaveLength(5);
    for (const file of files) {
      const source = read(file);
      expect(source, rel(file)).not.toMatch(/(pathname|href)[^\n]*(deviceKey|accessCode)/);
      expect(source, rel(file)).not.toMatch(/params:\s*\{[^}]*(deviceKey|accessCode|code\b)/);
    }
  });

  it('keeps the paper out of every query: only the list of exams (no question) is a query', () => {
    const paperCalls = /\b(fetchExamPage|startExam|saveExamAnswers|submitExam|reportExamSignals)\b/;
    expect(files.filter((file) => paperCalls.test(read(file))).map(rel).sort()).toEqual([
      '/components/exams/exam-intro.tsx',
      '/components/exams/exam-runner.tsx',
      '/lib/exams/requests.ts',
    ]);
    for (const file of only('/components/exams/exam-intro.tsx', '/components/exams/exam-runner.tsx')) {
      expect(read(file), rel(file)).not.toMatch(/useQuery|useInfiniteQuery|queryFn|setQueryData|useMutation|prefetch/);
    }
    const queries = read(join(SRC, 'lib', 'exams', 'queries.ts'));
    expect(queries).not.toMatch(/fetchExamPage|startExam|saveExamAnswers|submitExam/);
    expect(queries.match(/\.\.\.ONLINE/g)).toHaveLength(2);
    expect(queries).toMatch(/gcTime: EXAM_CARDS_GC_MS/);
  });

  it('never logs and sends no analytics', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|\bSentry\b|crashlytics/i.test(read(file))).map(rel)).toEqual([]);
  });

  it("never reads the phone's own date: the clock is the server's", () => {
    expect(files.filter((file) => /Date\.now\(|new Date\(\)|\bDate\(\)/.test(read(file))).map(rel)).toEqual([]);
  });

  it('puts only ids into route params', () => {
    const allowed = ['schoolId', 'sittingId', 'quizId'];
    const offenders: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of read(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.includes(name)) offenders.push(`${rel(file)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
  });

  it('sends no Idempotency-Key and keeps no mutation in the cache', () => {
    for (const file of files) {
      expect(read(file), rel(file)).not.toMatch(/Idempotency-Key['"]\s*:/);
      expect(read(file), rel(file)).not.toMatch(/useMutation/);
    }
  });

  it('shows exam text as plain text', () => {
    expect(files.filter((file) => /LinkedText|Linking\.openURL|WebBrowser|<WebView/.test(read(file))).map(rel)).toEqual([]);
  });

  it('keeps no signal and no answer anywhere but in memory', () => {
    // signals and the saver are plain in-memory objects: no storage module is imported (checked above) and no timer outlives them
    expect(read(join(SRC, 'lib', 'exams', 'signals.ts'))).toMatch(/stop\(\)/);
    expect(read(join(SRC, 'lib', 'exams', 'autosave.ts'))).toMatch(/never on disk/);
  });

  it('keeps the screen awake only while the exam runs and offers no scores, sounds or streaks', () => {
    const runner = read(join(SRC, 'components', 'exams', 'exam-runner.tsx'));
    expect(runner).toMatch(/deactivateKeepAwake/);
    expect(files.filter((file) => /expo-av|expo-audio|expo-haptics|confetti|streak|@\/lib\/points|@\/lib\/sound/i.test(read(file))).map(rel)).toEqual([]);
  });
});
