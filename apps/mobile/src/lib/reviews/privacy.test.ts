import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'reviews'), join(SRC, 'components', 'reviews'), join(SRC, 'app', 'tutor-services', 'reviews.tsx')];

function sources(path: string): string[] {
  if (statSync(path).isFile()) return [path];
  return readdirSync(path).flatMap((name) => {
    const child = join(path, name);
    if (statSync(child).isDirectory()) return sources(child);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [child] : [];
  });
}

const files = ROOTS.flatMap(sources);
const text = (file: string) => readFileSync(file, 'utf8');
const rel = (file: string) => file.slice(SRC.length);
const offenders = (pattern: RegExp) => files.filter((file) => pattern.test(text(file))).map(rel);
const read = (...parts: string[]) => text(join(SRC, ...parts));

describe('review privacy (the words of a review and of a reply, a child\'s level, a tutor\'s reply)', () => {
  it('finds the code', () => {
    expect(files.length).toBeGreaterThan(12);
  });

  it('writes nothing to the phone and logs nothing (the words live in memory only)', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|@\/lib\/sync|\bconsole\./)).toEqual([]);
  });

  it('opens no web page, mail or call and copies or shares nothing from a review', () => {
    expect(offenders(/Linking|mailto:|tel:|WebBrowser|<WebView|Clipboard|\bShare\b|LinkedText|dataDetectorType/)).toEqual([]);
  });

  it('never puts a review, a name or a rating into a route, a title or a notification', () => {
    expect(offenders(/router\.|useRouter|useLocalSearchParams|setOptions\(|Notifications\.|scheduleNotification|href=/)).toEqual([]);
  });

  it('keeps every query short-lived and in memory, only under the tutoring root', () => {
    const queries = read('lib', 'reviews', 'queries.ts');
    expect(queries).toMatch(/const MEMORY = \{ gcTime: REVIEWS_GC_MS, networkMode: 'online', retry: false, refetchOnWindowFocus: false \}/);
    expect(read('lib', 'reviews', 'keys.ts')).toMatch(/TUTORING_ROOT, REVIEWS_SEGMENT/);
    const keys = read('lib', 'reviews', 'keys.ts');
    expect(keys).not.toMatch(/\[\s*'reviews'/);
  });

  it('sends every write through reviewSendOptions (gcTime 0, no retry, fails at once offline) and never a raw mutation', () => {
    const mutations = files.flatMap((file) => [...text(file).matchAll(/useMutation\(\s*([^\n]{0,80})/g)].map((match) => `${rel(file)}: ${match[1]}`));
    expect(mutations.length).toBe(3);
    expect(mutations.filter((line) => !/reviewSendOptions\(/.test(line))).toEqual([]);
    expect(offenders(/\.mutate\(|\buseMutation\(\{/)).toEqual([]);
  });

  it('resets the mutation after every outcome (the words are its variable): every send goes through sendThrough', () => {
    const uses = files.filter((file) => /mutation\.mutateAsync/.test(text(file)));
    expect(uses.length).toBe(3);
    for (const file of uses) expect(text(file), rel(file)).toMatch(/sendThrough\(\{ run: mutation\.mutateAsync, reset: mutation\.reset \}/);
  });

  it('carries an Idempotency-Key on the two creates only (a review, a reply), never on the edit or the withdrawal', () => {
    const requests = read('lib', 'reviews', 'requests.ts');
    const body = (name: string) => requests.slice(requests.indexOf(`export const ${name}`)).split('\nexport const ')[0]!;
    expect(body('createReview')).toContain("'Idempotency-Key': idempotencyKey");
    expect(body('replyToReview')).toContain("'Idempotency-Key': idempotencyKey");
    expect(body('editReview')).not.toMatch(/Idempotency/);
    expect(body('withdrawReview')).not.toMatch(/Idempotency/);
    expect((requests.match(/Idempotency-Key/g) ?? []).length).toBe(2 + 1 /* the file's own comment */);
  });

  it('keeps the key of a create only while the same unchanged request is retried', () => {
    for (const file of ['rate-sheet.tsx', 'tutor-reviews-view.tsx']) {
      const source = read('components', 'reviews', file);
      expect(source, file).toMatch(/attemptFor\(attempt\.current/);
      expect(source, file).toMatch(/attempt\.current = null/);
    }
  });

  it('reports a review with the one ReportSheet: the target type and the review\'s id only, no school and nothing else', () => {
    const card = read('components', 'reviews', 'review-card.tsx');
    expect(card).toMatch(/target=\{reporting \? \{ type: 'TUTOR_REVIEW', id: review\.id, schoolId: null \} : null\}/);
    expect(offenders(/submitReport|\/moderation\/reports/)).toEqual([]);
  });

  it('reads only the four fields of an author\'s label: no name, id or contact detail of the author is read anywhere', () => {
    const rules = read('lib', 'reviews', 'rules.ts');
    const line = rules.slice(rules.indexOf('export function authorLine'));
    expect(line).toMatch(/review\.authorRole/);
    expect(line).not.toMatch(/\.name\b|displayName|firstName|authorId|\.email|\.phone/);
    expect(offenders(/displayName|firstName|authorName/)).toEqual([]);
  });

  it('draws the words as plain text (no links, no markup, no selection that could be copied out by accident)', () => {
    expect(offenders(/dangerouslySetInnerHTML|<Markdown|selectable/)).toEqual([]);
  });

  it('keeps the typed words out of the keyboard\'s memory: no autofill and no suggestions saved for a review field', () => {
    for (const file of ['rate-sheet.tsx', 'tutor-reviews-view.tsx']) {
      const source = read('components', 'reviews', file);
      expect(source.match(/<TextField/g)?.length, file).toBe(1);
      expect(source, file).toMatch(/autoComplete="off"/);
      expect(source, file).toMatch(/importantForAutofill="no"/);
    }
  });

  it('never fetches a picture (a review has none)', () => {
    expect(offenders(/MediaImage|useMediaUrl|FeedImage|Avatar|variant=["']MEDIUM["']/)).toEqual([]);
  });

  it('asks for the lists in bounded pages', () => {
    const requests = read('lib', 'reviews', 'requests.ts');
    expect(requests).toMatch(/limit: REVIEWS_PAGE/);
    expect(requests).toMatch(/limit,/);
    expect(read('lib', 'reviews', 'keys.ts')).toMatch(/pagesLoaded >= REVIEWS_MAX_PAGES/);
  });

  it('asks for the public reviews only while the profile carries a rating (never a probe of a tutor without one)', () => {
    const profile = read('components', 'reviews', 'profile-reviews.tsx');
    expect(profile).toMatch(/usePublicReviews\(tutorId, !!rating\)/);
    expect(profile).toMatch(/if \(!rating\) return null/);
    expect(read('lib', 'reviews', 'queries.ts')).toMatch(/enabled: enabled && !!tutorId/);
  });
});
