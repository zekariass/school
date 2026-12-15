import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'lesson-plans'), join(SRC, 'components', 'lesson-plans'), join(SRC, 'app', 'lesson-plans')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
/** The source without comments (a comment may talk about storage; code may not use it). */
const code = (file: string) =>
  readFileSync(file, 'utf8')
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:'"`])\/\/.*$/gm, '$1');
const offenders = (pattern: RegExp, among = files) => among.filter((file) => pattern.test(code(file))).map((file) => file.slice(SRC.length));

/**
 * A plan's title, its sections and a reviewer's comment are staff-only text about a teacher's work. The rules (CLAUDE.md,
 * "Lesson plans") are about what the code must never do with them; these checks read the source and fail when somebody adds a way
 * around them.
 */
describe('lesson-plan privacy', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(12);
  });

  it('writes nothing to the phone: no key-value store, SQLite, SecureStore, file, outbox or offline cache', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/sync|@\/lib\/db/i)).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    expect(offenders(/\bconsole\.|[Aa]nalytics|Sentry|[Cc]rashlytics/)).toEqual([]);
  });

  it('sends no Idempotency-Key and makes no create: the phone edits, submits and decides, the web editor creates', () => {
    expect(offenders(/Idempotency-Key|api\.POST\('\/api\/v1\/schools\/\{schoolId\}\/lesson-plans'|lesson-plans\/week|\.DELETE\(/)).toEqual([]);
  });

  it('puts only ids in a route: never a title, a section or a comment', () => {
    const bad: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of readFileSync(file, 'utf8').matchAll(/params:\s*\{([^}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !['planId', 'schoolId'].includes(name)) bad.push(`${file.slice(SRC.length)}: ${name}`);
        }
      }
    }
    expect(bad).toEqual([]);
  });

  it('keeps everything it reads in memory for a short time, and never persists a query', () => {
    const queries = code(join(SRC, 'lib', 'lesson-plans', 'queries.ts'));
    expect(queries).toMatch(/gcTime: LESSON_PLANS_GC_MS/);
    expect(queries).toMatch(/networkMode: 'online'/);
    expect(queries).not.toMatch(/persist/i);
  });

  it('shows plan text only through the shared Text (plain text: no links, no markup, no HTML)', () => {
    expect(offenders(/dangerouslySetInnerHTML|WebView|Linking\.openURL|LinkedText|Markdown/)).toEqual([]);
  });

  it('keeps notification texts out of routes: the route is built from two ids', () => {
    const route = readFileSync(join(SRC, 'lib', 'lesson-plans', 'notifications.ts'), 'utf8');
    expect(route).toMatch(/\/lesson-plans\/\$\{planId\}\$\{schoolId \? `\?schoolId=\$\{schoolId\}` : ''\}/);
  });

  it('adds no tab: the entry is a card on the teacher’s classes screen', () => {
    const tabs = readFileSync(join(SRC, 'app', '(teacher)', '_layout.tsx'), 'utf8');
    expect(tabs).not.toMatch(/lesson-plans|lessonPlans/);
  });
});
