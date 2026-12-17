import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'reportcards'), join(SRC, 'components', 'reportcards'), join(SRC, 'app', 'documents')];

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
/** The code without its comments (comments may name what the code must never do). */
const code = (file: string) => read(file).replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
const DEVICE = join(SRC, 'lib', 'reportcards', 'share-device.ts');
const REQUESTS = join(SRC, 'lib', 'reportcards', 'requests.ts');
const QUERIES = join(SRC, 'lib', 'reportcards', 'queries.ts');

/**
 * A child's report cards and transcripts are children's school records, and the PDF is the school's signed document. These checks
 * read the source and fail when somebody adds a way around the rules.
 */
describe('report cards privacy', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(10);
  });

  it('writes nothing to the phone: no key-value store, SQLite, SecureStore or offline cache', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /@\/lib\/offline/, /@\/lib\/sync/, /@\/lib\/db/];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(code(file)))).map(rel)).toEqual([]);
  });

  it('touches the file system and the share sheet in one file only, which deletes what it wrote', () => {
    const users = files.filter((file) => /expo-file-system|expo-sharing/.test(code(file)));
    expect(users).toEqual([DEVICE]);
    const device = code(DEVICE);
    expect(device).toMatch(/createShareCache\('reportcards-share'\)/);
    expect(device).toMatch(/cache\.dispose\(uri\)/);
    // Only the cache folder: never the documents folder, and the file is deleted after the share and by a purge.
    const cache = code(join(SRC, 'lib', 'media', 'share-cache.ts'));
    expect(cache).toMatch(/new Directory\(Paths\.cache, folderName\)/);
    expect(cache).not.toMatch(/Paths\.document|documentDirectory|Paths\.bundle/);
    expect(cache).toMatch(/file\.delete\(\)/);
    expect(cache).toMatch(/directory\.delete\(\)/);
  });

  it('removes leftovers at app start, at sign-out and when the session ends', () => {
    expect(code(join(SRC, 'lib', 'bootstrap.ts'))).toMatch(/purgeSharedFiles\(\)/);
    expect(code(join(SRC, 'lib', 'session', 'session-provider.tsx')).match(/purgeSharedFiles\(\)/g)).toHaveLength(2);
  });

  it('never logs: no console call, no analytics', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|\bSentry\b|crashlytics/i.test(code(file))).map(rel)).toEqual([]);
  });

  it('puts only ids into route params', () => {
    const allowed = ['schoolId', 'studentId'];
    const offenders: string[] = [];
    for (const file of files) {
      for (const match of code(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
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

  it('keeps every read under the private root, for minutes, online only', () => {
    const queries = code(QUERIES);
    expect(queries).toMatch(/const MEMORY = \{ gcTime: REPORTCARDS_GC_MS, networkMode: 'online' \}/);
    const reads = queries.match(/use(Infinite)?Query\(|useQueries\(/g)!.length;
    expect(queries.match(/\.\.\.MEMORY/g)!.length).toBeGreaterThanOrEqual(reads);
    for (const match of queries.matchAll(/queryKey:\s*([A-Za-z]+)/g)) expect(match[1]).toMatch(/Key$/);
  });

  it('keeps no mutation result in the cache: every mutation has gcTime 0', () => {
    for (const file of files) {
      const text = code(file);
      const mutations = text.match(/useMutation\(/g)?.length ?? 0;
      if (mutations === 0) continue;
      expect(file, rel(file)).toBe(QUERIES);
      expect(text.match(/gcTime: 0/g)?.length ?? 0, rel(file)).toBeGreaterThanOrEqual(mutations);
    }
  });

  it('keeps the signed link out of every query, state, route and browser: it is asked for and used inside one call', () => {
    // The link comes only from `fetchPdfLink`, which only the share wiring calls; nothing caches it, opens it or stores it.
    expect(files.filter((file) => /fetchPdfLink/.test(code(file))).map(rel).sort()).toEqual([rel(DEVICE), rel(REQUESTS)].sort());
    const offenders = files.filter((file) => /useMediaUrl|useMediaPolicies|WebBrowser|Linking\.|openURL|<WebView|\bLinkedText\b/.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
    expect(code(REQUESTS)).toMatch(/variant: 'ORIGINAL'/);
  });

  it('sends an Idempotency-Key on the one create and nowhere else', () => {
    const withKey = files.filter((file) => /Idempotency-Key/.test(code(file)));
    expect(withKey).toEqual([REQUESTS]);
    expect(code(REQUESTS).match(/Idempotency-Key/g)).toHaveLength(1);
  });

  it('downloads nothing by itself: the PDF is asked for only by a tap on its own button', () => {
    const view = code(join(SRC, 'components', 'reportcards', 'documents-view.tsx'));
    expect(view).toMatch(/share\.mutate\(/);
    expect(files.filter((file) => /useEffect\([^)]*(share|mutate|fetchPdfLink)/.test(code(file))).map(rel)).toEqual([]);
    expect(files.filter((file) => /\bprefetch(Query|InfiniteQuery)?\b/.test(code(file))).map(rel)).toEqual([]);
  });

  it('never computes, sorts, filters or ranks anything on the phone, and shows no mark, average or rank', () => {
    const offenders = files.filter((file) => /\.sort\(|\.toSorted\(|\.reduce\(|Math\.(round|max|min)\(|\brank\w*|\baverage\w*|\bscore\w*|totalScore|\bmarks?\b/i.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
    // A list is mapped as the API sent it. `.filter` only drops empty text parts of a heading (`model.ts`, the card's label) and,
    // on the list screen, the children whose link does not allow academics (the API's own flag, as on the results screen).
    const filters = files.filter((file) => /\.filter\(/.test(code(file)));
    expect(filters.map(rel).sort()).toEqual(['/app/documents/index.tsx', '/components/reportcards/documents-view.tsx', '/lib/reportcards/model.ts']);
  });

  it('shows the school’s words as plain text: no markup, no links', () => {
    expect(files.filter((file) => /dangerouslySetInnerHTML|<WebView|LinkedText/.test(code(file))).map(rel)).toEqual([]);
  });

  it('puts nothing about a child or a document in a title, a toast or an announcement beyond fixed catalog sentences', () => {
    const layout = code(join(SRC, 'app', 'documents', '_layout.tsx'));
    expect(layout).toMatch(/title: t\('mobile\.reportcards\.title'\)/);
    expect(layout).not.toMatch(/generateMetadata|headerTitle:\s*\(/);
  });
});
