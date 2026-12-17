import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'curriculum'), join(SRC, 'components', 'curriculum'), join(SRC, 'app', 'progress')];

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
 * A child's levels (a teacher's decision about them), the teacher's reasons and the evidence behind them are children's data.
 * These checks read the source and fail when somebody adds a way around the rules.
 */
describe('curriculum progress privacy', () => {
  it('finds the curriculum code', () => {
    expect(files.length).toBeGreaterThan(10);
  });

  it('never writes anything to the phone: no key-value store, SQLite, SecureStore, offline cache, outbox or file', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /expo-file-system/, /@\/lib\/offline/, /@\/lib\/sync/, /@\/lib\/db/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(read(file)))).map(rel)).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|\bSentry\b|crashlytics/i.test(read(file))).map(rel)).toEqual([]);
  });

  it('puts only ids into route params', () => {
    const allowed = ['studentId', 'classId'];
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

  it('keeps every persistent query under the private root, for minutes, online only', () => {
    const queries = read(join(SRC, 'lib', 'curriculum', 'queries.ts'));
    expect(queries).toMatch(/const MEMORY = \{ gcTime: CURRICULUM_GC_MS, networkMode: 'online' \}/);
    // Every query that reads a child is audited by the API and is not repeated on focus or reconnect.
    expect(queries).toMatch(/const AUDITED = \{ \.\.\.MEMORY, refetchOnWindowFocus: false, refetchOnReconnect: false \}/);
    for (const match of queries.matchAll(/queryKey:\s*([A-Za-z]+)/g)) expect(match[1]).toMatch(/Key$/);
    const useMastery = queries.slice(queries.indexOf('export function useMastery'), queries.indexOf('export function useEvidence'));
    expect(useMastery).toContain('...AUDITED');
    const useEvidence = queries.slice(queries.indexOf('export function useEvidence'), queries.indexOf('export function useDebounced'));
    expect(useEvidence).toContain('...AUDITED');
  });

  it('keeps no mutation result in the cache, and sends an Idempotency-Key only on the one create', () => {
    const queries = read(join(SRC, 'lib', 'curriculum', 'queries.ts'));
    expect(queries.match(/useMutation\(\{\s*gcTime: 0/g)).toHaveLength(queries.match(/useMutation\(/g)!.length);
    for (const file of files) {
      if (rel(file) === '/lib/curriculum/requests.ts') continue;
      expect(read(file), rel(file)).not.toMatch(/Idempotency-Key['"]\s*:/);
    }
    const requests = read(join(SRC, 'lib', 'curriculum', 'requests.ts'));
    expect(requests.match(/'Idempotency-Key':/g)).toHaveLength(1);
  });

  it('no longer probes a child\'s levels to decide whether a guardian is offered progress: it asks the on/off answer', () => {
    const queries = read(join(SRC, 'lib', 'curriculum', 'queries.ts'));
    const guardian = queries.slice(queries.indexOf('export function useGuardianProgressOffered'), queries.indexOf('export function useMastery'));
    expect(guardian).toContain('fetchProgressAvailability');
    expect(guardian).not.toMatch(/fetchMastery|fetchEvidence/);
    expect(files.filter((file) => /probeKey/.test(read(file))).map(rel)).toEqual([]);
  });

  it('keeps the browse tree to reference data: its keys carry ids only and the lists are paged', () => {
    const keys = read(join(SRC, 'lib', 'curriculum', 'keys.ts'));
    for (const name of ['browseVersionsKey', 'browseSubjectsKey', 'browseLevelsKey', 'browseTopicsKey', 'browseObjectivesKey']) {
      expect(keys, name).toMatch(new RegExp(`export const ${name} = .*\\[CURRICULUM_ROOT, 'browse'`, 's'));
    }
    const requests = read(join(SRC, 'lib', 'curriculum', 'requests.ts'));
    expect(requests.match(/limit: CURRICULUM_PAGE_SIZE/g)!.length).toBeGreaterThanOrEqual(4);
  });

  it('shows what teachers wrote as plain text: no link rendering, no markup', () => {
    expect(files.filter((file) => /LinkedText|Linking\.openURL|WebBrowser|dangerouslySetInnerHTML|<WebView/.test(read(file))).map(rel)).toEqual([]);
  });

  it('reads evidence only after its tab is opened, and never asks a teacher-only endpoint other than the search', () => {
    const view = read(join(SRC, 'components', 'curriculum', 'progress-view.tsx'));
    expect(view).toMatch(/useEvidence\(schoolId, studentId, enabled\)/);
    const requests = read(join(SRC, 'lib', 'curriculum', 'requests.ts'));
    const paths = [...requests.matchAll(/'(\/api\/v1\/[^']+)'/g)].map((match) => match[1]);
    expect(paths.sort()).toEqual(
      [
        '/api/v1/schools/{schoolId}/curriculum/capabilities',
        '/api/v1/schools/{schoolId}/curriculum/students/{studentId}/progress-availability',
        '/api/v1/schools/{schoolId}/curriculum/students/{studentId}/mastery',
        '/api/v1/schools/{schoolId}/curriculum/students/{studentId}/evidence',
        '/api/v1/schools/{schoolId}/curriculum/objectives/search',
        '/api/v1/schools/{schoolId}/curriculum/mastery',
        // the browse tree of the objective picker (reference data: no child in any of them)
        '/api/v1/schools/{schoolId}/curriculum/versions',
        '/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/subjects',
        '/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/levels',
        '/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/topics',
        '/api/v1/schools/{schoolId}/curriculum/versions/{versionId}/objectives',
      ].sort(),
    );
  });
});
