import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'timetable'), join(SRC, 'components', 'timetable'), join(SRC, 'app', 'timetable')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.ts$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);

/**
 * A timetable names a class, a subject, a teacher and a room, and a guardian's week is one child's school day. The rules
 * (CLAUDE.md, "Timetable") are about what the code must never do with it; these checks read the source and fail when somebody
 * adds a way around them.
 */
describe('timetable privacy', () => {
  it('finds the timetable code', () => {
    expect(files.length).toBeGreaterThan(10);
  });

  it('never writes anything to the phone: no key-value store, SQLite, SecureStore, file or offline cache', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /@\/lib\/offline/, /@\/lib\/db/, /writeAsStringAsync|\.write\(/];
    const offenders = files.filter((file) => forbidden.some((pattern) => pattern.test(readFileSync(file, 'utf8'))));
    expect(offenders.map((file) => file.slice(SRC.length))).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    const offenders = files.filter((file) => /\bconsole\.|[Aa]nalytics|Sentry|[Cc]rashlytics/.test(readFileSync(file, 'utf8')));
    expect(offenders.map((file) => file.slice(SRC.length))).toEqual([]);
  });

  it('only reads: no write call and no Idempotency-Key', () => {
    const offenders = files.filter((file) => /api\.(POST|PUT|PATCH|DELETE)|Idempotency-Key|useMutation/.test(readFileSync(file, 'utf8')));
    expect(offenders.map((file) => file.slice(SRC.length))).toEqual([]);
  });

  it('never puts text in a route: only ids and a plain date go into params', () => {
    const allowed = new Set(['schoolId', 'classId', 'studentId', 'date']);
    const offenders: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of readFileSync(file, 'utf8').matchAll(/params:\s*\{([^}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.has(name)) offenders.push(`${file.slice(SRC.length)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
  });

  it('reads "today" in the school’s zone, never the phone’s', () => {
    const offenders = files.filter((file) => /getCalendars|Localization|new Date\(\)\.toISOString|Intl\.DateTimeFormat\(\)\.resolvedOptions/.test(readFileSync(file, 'utf8')));
    expect(offenders.map((file) => file.slice(SRC.length))).toEqual([]);
  });
});
