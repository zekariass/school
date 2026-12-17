import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'tutor-directory'), join(SRC, 'components', 'tutor-directory'), join(SRC, 'app', 'tutor-directory')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const offenders = (pattern: RegExp) => files.filter((file) => pattern.test(readFileSync(file, 'utf8'))).map((file) => file.slice(SRC.length));

describe('tutor directory privacy', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(10);
  });

  it('writes nothing to the phone and logs nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
  });

  it('reads only: its own code makes no write (saving a tutor, learners, contacting a tutor and booking live in `tutoring` and `tutor-inquiries`)', () => {
    expect(offenders(/api\.(POST|PUT|PATCH|DELETE)|useMutation|Linking|mailto:|tel:|LinkedText|WebBrowser|<WebView/)).toEqual([]);
  });

  it('puts only the tutor id into a route', () => {
    const bad: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of readFileSync(file, 'utf8').matchAll(/params:\s*\{([^{}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && name !== 'tutorId') bad.push(name);
        }
      }
    }
    expect(bad).toEqual([]);
  });

  it('never puts a search or a filter into a route: the screens are navigated to by name only', () => {
    expect(offenders(/useLocalSearchParams<\{[^}]*(q|subject|level|price|day|area)\b/)).toEqual([]);
    expect(offenders(/router\.(push|replace)\(\s*`/)).toEqual([]);
  });

  it('never repeats a counted read on its own', () => {
    const queries = readFileSync(join(SRC, 'lib', 'tutor-directory', 'queries.ts'), 'utf8');
    expect(queries).toMatch(/refetchOnWindowFocus: false, refetchOnReconnect: false/);
    expect(queries.match(/\.\.\.COUNTED/g)).toHaveLength(2);
  });
});
