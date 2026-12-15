import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { isPersistableExamQuery } from '@/lib/exams/keys';
import { isPersistableQuery } from '@/lib/query/persistence';

import { ATTEMPT_NOTE_LABEL, EXAM_STATE_LABEL, attemptNote, familyExamActions, splitExams } from './model';
import { familyExamsKey, familyExamsProbeKey } from './keys';

type Tree = { [key: string]: string | Tree };

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'family-exams'), join(SRC, 'components', 'family-exams'), join(SRC, 'app', 'family-exams')];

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

function node(tree: Tree, key: string): string | Tree | undefined {
  let current: string | Tree | undefined = tree;
  for (const part of key.split('.')) {
    if (typeof current !== 'object' || !(part in current)) return undefined;
    current = current[part];
  }
  return current;
}

function leaves(tree: Tree, path = ''): [string, string][] {
  return Object.entries(tree).flatMap(([key, value]) => (typeof value === 'string' ? [[`${path}${key}`, value] as [string, string]] : leaves(value, `${path}${key}.`)));
}

const card = (state: 'SCHEDULED' | 'OPEN' | 'CLOSED', opensAt: string) => ({ state, opensAt });

describe("a guardian's view of a child's exams: the rules", () => {
  it('puts what is still to come first (soonest first) and the past after it (latest first), by the API state', () => {
    const { upcoming, past } = splitExams([
      card('CLOSED', '2026-12-01T08:00:00Z'),
      card('SCHEDULED', '2026-12-20T08:00:00Z'),
      card('CLOSED', '2026-12-05T08:00:00Z'),
      card('OPEN', '2026-12-15T08:00:00Z'),
    ]);
    expect(upcoming.map((c) => c.opensAt)).toEqual(['2026-12-15T08:00:00Z', '2026-12-20T08:00:00Z']);
    expect(past.map((c) => c.opensAt)).toEqual(['2026-12-05T08:00:00Z', '2026-12-01T08:00:00Z']);
  });

  it('says that an exam that is over and was never started was not taken', () => {
    expect(attemptNote({ attempt: 'NOT_STARTED', state: 'CLOSED' })).toBe('MISSED');
    expect(attemptNote({ attempt: 'NOT_STARTED', state: 'OPEN' })).toBe('NOT_STARTED');
    expect(attemptNote({ attempt: 'HANDED_IN', state: 'CLOSED' })).toBe('HANDED_IN');
  });

  it("offers the results and the answers only where the API's flags say so", () => {
    expect(familyExamActions({ resultsPublished: false, reviewAvailable: false })).toEqual({ results: false, review: false });
    expect(familyExamActions({ resultsPublished: true, reviewAvailable: false })).toEqual({ results: true, review: false });
    expect(familyExamActions({ resultsPublished: true, reviewAvailable: true })).toEqual({ results: true, review: true });
  });

  it('keeps every list in memory only', () => {
    for (const key of [familyExamsKey('s', 'c'), familyExamsProbeKey('s', 'c')]) {
      expect(isPersistableExamQuery(key)).toBe(false);
      expect(isPersistableQuery(key)).toBe(false);
    }
  });
});

describe('the catalog of the guardian exam screens', () => {
  const used = new Set<string>();
  for (const file of files) {
    for (const match of read(file).matchAll(/'((?:mobile\.familyExams|common)\.[A-Za-z0-9_.]*[A-Za-z0-9_])'/g)) used.add(match[1]!);
  }
  for (const key of [...Object.values(ATTEMPT_NOTE_LABEL), ...Object.values(EXAM_STATE_LABEL)]) used.add(key);

  it('finds the keys of the code', () => {
    expect(used.size).toBeGreaterThan(15);
  });
  it.each(['en', 'am'] as const)('has every key the code uses, in %s', (locale) => {
    expect([...used].filter((key) => typeof node(messages[locale] as Tree, key) !== 'string')).toEqual([]);
  });
  it.each(['en', 'am'] as const)('has no key nobody uses, no plural and no empty text in %s', (locale) => {
    const own = node(messages[locale] as Tree, 'mobile.familyExams') as Tree;
    const dead = leaves(own, 'mobile.familyExams.').filter(([key]) => !used.has(key));
    expect(dead.map(([key]) => key)).toEqual([]);
    for (const [key, text] of leaves(own, 'mobile.familyExams.')) {
      expect(text.trim(), key).not.toBe('');
      expect(text, key).not.toMatch(/\{\s*\w+\s*,\s*(plural|selectordinal|select)/);
    }
  });
  it('writes the same placeholders in both languages', () => {
    const en = Object.fromEntries(leaves(node(messages.en as Tree, 'mobile.familyExams') as Tree));
    for (const [key, text] of leaves(node(messages.am as Tree, 'mobile.familyExams') as Tree)) {
      const names = (value: string) => [...value.matchAll(/\{(\w+)\}/g)].map((m) => m[1]).sort();
      expect(names(text), key).toEqual(names(en[key]!));
    }
  });
});

describe("what the guardian's exam screens never do", () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThanOrEqual(7);
  });

  it('asks one endpoint, reads only, and names nothing of a paper, a solution, a code or a mark', () => {
    const queries = read(join(SRC, 'lib', 'family-exams', 'queries.ts'));
    expect([...queries.matchAll(/'(\/api\/v1\/[^']*)'/g)].map((m) => m[1])).toEqual(['/api/v1/schools/{schoolId}/exams/family']);
    for (const file of files) {
      const source = read(file);
      expect(source, rel(file)).not.toMatch(/correctAnswer|explanation|acceptedAnswers|tolerance|pointsAwarded|isCorrect|answerKey|accessCode|deviceKey|\.(POST|PUT|PATCH|DELETE)\(|useMutation|Idempotency-Key/);
    }
  });

  it('keeps nothing on the phone and never logs', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-file-system/, /expo-secure-store/, /@\/lib\/offline/, /@\/lib\/sync/, /localStorage/];
    for (const file of files) {
      expect(forbidden.filter((pattern) => pattern.test(read(file))), rel(file)).toEqual([]);
      expect(read(file), rel(file)).not.toMatch(/\bconsole\.|analytics|\bSentry\b|crashlytics/i);
    }
  });

  it('puts only ids into route params and a fixed title into the header', () => {
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx') || candidate.endsWith('.ts'))) {
      for (const match of read(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name) expect(['studentId', 'schoolId', 'quizId'], `${rel(file)}: ${name}`).toContain(name);
        }
      }
    }
    expect(read(join(SRC, 'app', 'family-exams', '_layout.tsx'))).toContain("t('mobile.familyExams.title')");
  });

  it("asks a list only online and keeps it for a few minutes", () => {
    const queries = read(join(SRC, 'lib', 'family-exams', 'queries.ts'));
    expect(queries.match(/\.\.\.ONLINE/g)).toHaveLength(2);
    expect(queries.match(/gcTime: EXAM_CARDS_GC_MS/g)).toHaveLength(2);
  });
});
