import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'grading'), join(SRC, 'components', 'grading'), join(SRC, 'app', 'grading')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const rel = (file: string) => file.slice(SRC.length);
const read = (file: string) => readFileSync(file, 'utf8');

/**
 * Marks, grades, ranks, teachers' notes and the names of a class are children's data. These checks read the source and fail
 * when somebody adds a way around the rules.
 */
describe('grading privacy', () => {
  it('finds the grading code', () => {
    expect(files.length).toBeGreaterThan(10);
  });

  it('never writes anything to the phone: no key-value store, SQLite, SecureStore, offline cache or file', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /expo-file-system/, /@\/lib\/offline/, /@\/lib\/sync/, /@\/lib\/db/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(read(file)))).map(rel)).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|\bSentry\b|crashlytics/i.test(read(file))).map(rel)).toEqual([]);
  });

  it('puts only ids into route params', () => {
    const allowed = ['schoolId', 'studentId', 'classId', 'assessmentId'];
    const offenders: string[] = [];
    for (const file of files) {
      for (const match of read(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        // `path:` objects of the typed client are API paths, not routes.
        if (match[1]!.includes('path')) continue;
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.includes(name)) offenders.push(`${rel(file)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
  });

  it('keeps every query under the private root, for minutes, online only', () => {
    const queries = read(join(SRC, 'lib', 'grading', 'queries.ts'));
    expect(queries).toMatch(/const MEMORY = \{ gcTime: GRADING_GC_MS, networkMode: 'online' \}/);
    const calls = queries.match(/use(Infinite)?Query\(|useQueries\(/g)!.length;
    expect(queries.match(/\.\.\.MEMORY/g)!.length).toBeGreaterThanOrEqual(calls);
    for (const match of queries.matchAll(/queryKey:\s*([A-Za-z]+)/g)) expect(match[1]).toMatch(/Key$/);
  });

  it('keeps no mutation result in the cache and sends no Idempotency-Key', () => {
    for (const file of files) {
      expect(read(file), rel(file)).not.toMatch(/useMutation/);
      expect(read(file), rel(file)).not.toMatch(/Idempotency-Key['"]\s*:/);
    }
  });

  it('shows what teachers wrote as plain text: no link rendering, no markup', () => {
    expect(files.filter((file) => /LinkedText|Linking\.openURL|WebBrowser|dangerouslySetInnerHTML|<WebView/.test(read(file))).map(rel)).toEqual([]);
  });

  it('never computes, sorts or filters marks on the phone', () => {
    const offenders = files.filter((file) => /\.sort\(|\.toSorted\(|\.reduce\(|Math\.(round|max|min)\(|average\w*\s*[=+]/.test(read(file)));
    expect(offenders.map(rel)).toEqual([]);
  });
});
