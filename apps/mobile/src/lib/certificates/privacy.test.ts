import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'certificates'), join(SRC, 'components', 'certificates'), join(SRC, 'app', 'certificate')];
const CLASS_SCREEN = join(SRC, 'app', 'class', '[classId]', 'certificates.tsx');

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) && name !== 'fixtures.ts' ? [path] : [];
  });
}

const files = [...ROOTS.flatMap(sources), CLASS_SCREEN];
const rel = (file: string) => file.slice(SRC.length);
const read = (file: string) => readFileSync(file, 'utf8');
/** The code without its comments (comments may name what the code must never do). */
const code = (file: string) => read(file).replace(/\/\*[\s\S]*?\*\//g, '').replace(/^\s*\/\/.*$/gm, '');
const DEVICE = join(SRC, 'lib', 'certificates', 'print-device.ts');
const QUERIES = join(SRC, 'lib', 'certificates', 'queries.ts');
const REQUESTS = join(SRC, 'lib', 'certificates', 'requests.ts');

/**
 * A certificate carries a child's name and the badge they earned, and a class sheet a whole class. These checks read the source
 * and fail when somebody adds a way around the rules (docs/Certificate_Rules.md C7 and the phone's rule that children's data is
 * never stored).
 */
describe('certificates privacy', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(20);
  });

  it('writes nothing to the phone: no key-value store, SQLite, SecureStore, offline cache, outbox or file write', () => {
    const forbidden = [
      /@\/lib\/storage/,
      /async-storage/i,
      /expo-sqlite/,
      /expo-secure-store/,
      /@\/lib\/offline/,
      /@\/lib\/sync/,
      /@\/lib\/db/,
      /writeAsStringAsync|writeBytes|\.write\(|\.create\(|\.copy\(|\.move\(|downloadFileAsync/,
    ];
    expect(files.filter((file) => forbidden.some((pattern) => pattern.test(code(file)))).map(rel)).toEqual([]);
  });

  it('touches the print service, the file system and the share sheet in one file only, which deletes what the print service wrote', () => {
    const users = files.filter((file) => /expo-file-system|expo-sharing|expo-print/.test(code(file)));
    expect(users).toEqual([DEVICE]);
    const device = code(DEVICE);
    expect(device).toMatch(/createShareCache\('certificates-share'\)/);
    expect(device).toMatch(/cache\.dispose\(uri\)/);
    expect(device).toMatch(/new Directory\(Paths\.cache, 'Print'\)/);
    expect(device).toMatch(/folder\.delete\(\)/);
    expect(device).not.toMatch(/Paths\.document|documentDirectory|Paths\.bundle/);
    // The share cache deletes each file and its whole folder.
    const cache = code(join(SRC, 'lib', 'media', 'share-cache.ts'));
    expect(cache).toMatch(/file\.delete\(\)/);
    expect(cache).toMatch(/directory\.delete\(\)/);
  });

  it('deletes the PDF whether sharing worked or not', () => {
    expect(code(join(SRC, 'lib', 'certificates', 'share.ts'))).toMatch(/try \{\s*await deps\.share\(uri\);\s*return 'shared';\s*\} finally \{\s*await deps\.dispose\(uri\);/);
  });

  it('removes leftover PDFs at app start, at sign-out and when the session ends', () => {
    expect(code(join(SRC, 'lib', 'bootstrap.ts'))).toMatch(/purgeCertificateFiles\(\)/);
    expect(code(join(SRC, 'lib', 'session', 'session-provider.tsx')).match(/purgeCertificateFiles\(\)/g)).toHaveLength(2);
  });

  it('never logs: no console call, no analytics', () => {
    expect(files.filter((file) => /\bconsole\.|analytics|\bSentry\b|crashlytics/i.test(code(file))).map(rel)).toEqual([]);
  });

  it('puts only ids into route params', () => {
    const allowed = ['schoolId', 'studentId', 'badgeId', 'classId'];
    const offenders: string[] = [];
    for (const file of files) {
      for (const match of code(file).matchAll(/params:\s*\{([^{}]*)\}/g)) {
        // `path:` and `query:` objects of the typed client are API paths, not routes.
        if (/\bpath\b|\bquery\b/.test(match[1]!)) continue;
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.includes(name)) offenders.push(`${rel(file)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
    // The two entry points live outside the folders above.
    expect(code(join(SRC, 'app', 'class', '[classId]', 'index.tsx'))).toMatch(/pathname: '\/class\/\[classId\]\/certificates', params: \{ classId: cls\.id \}/);
    expect(code(join(SRC, 'components', 'points', 'badges-section.tsx'))).toMatch(/params: \{ schoolId: certificates\.schoolId, studentId: certificates\.studentId, badgeId: badge\.badgeId \}/);
  });

  it('keeps every read under the private root, for minutes, online only', () => {
    const queries = code(QUERIES);
    expect(queries).toMatch(/const MEMORY = \{ gcTime: CERTIFICATES_GC_MS, networkMode: 'online' \}/);
    const reads = queries.match(/useQuery\(/g)!.length;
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

  it('keeps the signed links out of every query, state, route and browser: each is asked for and used inside one call', () => {
    expect(files.filter((file) => /fetchPictureLink/.test(code(file))).map(rel).sort()).toEqual([rel(DEVICE), rel(REQUESTS)].sort());
    const offenders = files.filter((file) => /useMediaUrl|useMediaPolicies|WebBrowser|Linking\.|openURL|<WebView|<FeedImage|<Avatar|<MediaImage/.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('sends no Idempotency-Key: nothing here creates anything', () => {
    expect(files.filter((file) => /Idempotency-Key|api\.(POST|PUT|PATCH|DELETE)/.test(code(file))).map(rel)).toEqual([]);
  });

  it('downloads and prints nothing by itself: only a press of a button starts a job', () => {
    expect(files.filter((file) => /useEffect\([^)]*(print|share|mutate|buildPrintJob)/.test(code(file))).map(rel)).toEqual([]);
    expect(files.filter((file) => /\bprefetch(Query|InfiniteQuery)?\b/.test(code(file))).map(rel)).toEqual([]);
    const actions = code(join(SRC, 'components', 'certificates', 'print-actions.tsx'));
    expect(actions.match(/job\.mutate\(/g)).toHaveLength(2);
  });

  it('draws the document with the shared package only, and shows the school\'s words as text: no markup of its own, no links', () => {
    expect(files.filter((file) => /dangerouslySetInnerHTML|<WebView|LinkedText/.test(code(file))).map(rel)).toEqual([]);
    expect(code(join(SRC, 'lib', 'certificates', 'document.ts'))).toMatch(/certificateDocumentHtml\(/);
  });

  it('gives the printed document and every screen a fixed title that names nobody', () => {
    expect(code(join(SRC, 'lib', 'certificates', 'document.ts'))).toMatch(/title: certificateWords\(views\[0\]\?\.language \?\? 'en'\)\.documentTitle/);
    const layout = code(join(SRC, 'app', 'certificate', '_layout.tsx'));
    expect(layout).toMatch(/title: t\('mobile\.certificates\.title'\)/);
    expect(layout).not.toMatch(/generateMetadata|headerTitle:\s*\(/);
    expect(code(join(SRC, 'app', 'class', '_layout.tsx'))).toMatch(/\[classId\]\/certificates" options=\{\{ title: t\('mobile\.certificates\.class\.title'\) \}\}/);
  });

  it('keeps the print and share buttons off the screen until the API\'s own flag says so', () => {
    expect(code(join(SRC, 'components', 'points', 'child-points-view.tsx'))).toMatch(/data\.certificatesAvailable &&/);
    expect(code(join(SRC, 'app', 'class', '[classId]', 'index.tsx'))).toMatch(/\.\.\.\(certificatesOn/);
    expect(code(QUERIES)).toMatch(/return query\.data === true/);
  });
});
