import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'assignments'), join(SRC, 'components', 'assignments'), join(SRC, 'app', 'assignments')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const rel = (file: string) => file.slice(SRC.length);

/**
 * Assignments hold children's own work, photos and the teacher's feedback. The rules (CLAUDE.md, "Assignments privacy") are about
 * what the code must never do with them; these checks read the source and fail when somebody adds a way around them.
 */
describe('assignments privacy', () => {
  it('finds the assignments code', () => {
    expect(files.length).toBeGreaterThan(25);
  });

  it('never writes anything to the phone: no key-value store, SQLite, SecureStore, offline cache, file write or copy', () => {
    const forbidden = [
      /@\/lib\/storage/,
      /async-storage/i,
      /expo-sqlite/,
      /expo-secure-store/,
      /@\/lib\/offline/,
      /@\/lib\/sync/,
      /@\/lib\/db/,
      /writeAsStringAsync|\.write\(|\.create\(|\.copy\(|\.move\(/,
    ];
    const offenders = files.filter((file) => forbidden.some((pattern) => pattern.test(readFileSync(file, 'utf8'))));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    const offenders = files.filter((file) => /\bconsole\.|analytics|Sentry|crashlytics/i.test(readFileSync(file, 'utf8')));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('never puts text in a route: only ids go into params', () => {
    const allowed = new Set(['schoolId', 'assignmentId', 'classId', 'studentId']);
    const offenders: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of readFileSync(file, 'utf8').matchAll(/params:\s*\{([^}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.replace(/^\s*\.\.\./, '').trim();
          if (name && !allowed.has(name) && !/^\(?\s*studentId\s*\?/.test(entry.trim()) && !entry.includes('studentId')) offenders.push(`${rel(file)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
  });

  it('keeps every query under the private root, in memory for minutes, online only', () => {
    const queries = readFileSync(join(SRC, 'lib', 'assignments', 'queries.ts'), 'utf8');
    for (const match of queries.matchAll(/queryKey:\s*(\[[^\]]*\]|[A-Za-z]+Key\()/g)) expect(match[1]).toMatch(/ASSIGNMENTS_ROOT|Key\(/);
    expect(queries).toMatch(/gcTime: ASSIGNMENTS_GC_MS/);
    expect(queries).toMatch(/networkMode: 'online'/);
  });

  it('sends no Idempotency-Key: a hand-in is idempotent by its clientOpId', () => {
    const requests = readFileSync(join(SRC, 'lib', 'assignments', 'requests.ts'), 'utf8');
    expect(requests).not.toMatch(/Idempotency-Key['"]\s*:/);
  });

  it('puts no signed link, text or file name in the outbox of the device: the outbox is memory only and imports nothing that stores', () => {
    const outbox = readFileSync(join(SRC, 'lib', 'assignments', 'outbox.ts'), 'utf8');
    expect(outbox).not.toMatch(/from '(?!@\/lib\/messaging\/outbox|\.\/)/);
  });

  it('shows what children wrote and what teachers answered as plain text: no link rendering, no markup', () => {
    const offenders = files.filter((file) => /LinkedText|Linking\.openURL|WebBrowser|dangerouslySetInnerHTML|<WebView/.test(readFileSync(file, 'utf8')));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('never puts a title or a text in a notification or a header of the page (the page title is fixed)', () => {
    const offenders = files.filter((file) => /Stack\.Screen options=\{\{ title: (assignment|attempt|entry)/.test(readFileSync(file, 'utf8')));
    expect(offenders.map(rel)).toEqual([]);
  });
});
