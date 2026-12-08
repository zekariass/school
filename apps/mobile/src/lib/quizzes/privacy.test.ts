import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'quizzes'), join(SRC, 'components', 'quizzes'), join(SRC, 'app', 'quizzes')];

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

/**
 * A quiz paper and a child's answers are children's data, and the teacher's side of a quiz carries the answer keys. These checks
 * read the source and fail when somebody adds a way around the rules.
 */
describe('quiz privacy and answer secrecy', () => {
  it('finds the quiz code', () => {
    expect(files.length).toBeGreaterThan(18);
  });

  it("asks only the student's own endpoints: nothing under a class (where the teacher's keys are)", () => {
    const requests = read(join(SRC, 'lib', 'quizzes', 'requests.ts'));
    const paths = [...requests.matchAll(/'(\/api\/v1\/[^']*)'/g)].map((match) => match[1]!);
    expect(paths.length).toBe(6);
    for (const path of paths) expect(path).toMatch(/^\/api\/v1\/schools\/\{schoolId\}\/quizzes(\/|$)/);
    for (const file of files) expect(read(file), rel(file)).not.toMatch(/\/classes\/\{classId\}|QuizDetail|QuizAnswerKey|QuizAttemptDetail|QuizQuestionDetail/);
  });

  it('names a released field only on the review', () => {
    const allowed = ['/components/quizzes/review-content.tsx', '/lib/quizzes/describe.ts'];
    const offenders = files.filter((file) => /correctAnswer|explanation|acceptedAnswers|tolerance|pointsAwarded|\.correct\b/.test(read(file))).map(rel);
    expect(offenders.filter((file) => !allowed.includes(file))).toEqual([]);
  });

  it('reads the review only from the review screen', () => {
    const callers = files.filter((file) => /\b(useReview|fetchReview)\(/.test(read(file))).map(rel).sort();
    expect(callers).toEqual(['/app/quizzes/review/[quizId].tsx', '/lib/quizzes/queries.ts', '/lib/quizzes/requests.ts'].filter((file) => file !== '/lib/quizzes/requests.ts').sort());
  });

  it('never writes anything to the phone: answers go to the API only', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /expo-file-system/, /@\/lib\/offline/, /@\/lib\/sync/, /@\/lib\/db/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(read(file)))).map(rel)).toEqual([]);
  });

  it('never logs', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|\bSentry\b|crashlytics/i.test(read(file))).map(rel)).toEqual([]);
  });

  it('puts only ids into route params', () => {
    const allowed = ['schoolId', 'quizId', 'attemptId', 'studentId'];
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

  it('keeps no mutation result in the cache and sends no Idempotency-Key (clientOpId makes start and save idempotent)', () => {
    for (const file of files) {
      expect(read(file), rel(file)).not.toMatch(/useMutation/);
      expect(read(file), rel(file)).not.toMatch(/Idempotency-Key['"]\s*:/);
    }
  });

  it('drops the paper and the review with their screens and never reads them offline', () => {
    const queries = read(join(SRC, 'lib', 'quizzes', 'queries.ts'));
    expect(queries.match(/gcTime: QUIZ_SCREEN_GC_MS/g)).toHaveLength(2);
    expect(queries.match(/\.\.\.ONLINE/g)).toHaveLength(3);
  });

  it("gives a guardian's screens no way to start, save or hand in", () => {
    const guardian = files.filter((candidate) => /guardian-quiz|app\/quizzes\/child/.test(candidate));
    expect(guardian).toHaveLength(2);
    for (const file of guardian) expect(read(file), rel(file)).not.toMatch(/startAttempt|saveAnswers|submitAttempt|fetchPaper|usePaper|quizzes\/attempt/);
  });

  it('shows quiz text as plain text', () => {
    expect(files.filter((file) => /LinkedText|Linking\.openURL|WebBrowser|<WebView/.test(read(file))).map(rel)).toEqual([]);
  });

  it('tells the keyboard not to learn or suggest what the student types', () => {
    const input = read(join(SRC, 'components', 'quizzes', 'question-input.tsx'));
    expect(input).toMatch(/const NO_ASSIST = \{ autoCorrect: false, spellCheck: false, autoComplete: 'off'/);
    expect(input.match(/\{\.\.\.NO_ASSIST\}/g)).toHaveLength(3);
  });
});
