import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const comp = (name: string) => join(SRC, 'components', 'groups', name);
const text = (file: string) => readFileSync(file, 'utf8');
/** The code without comments (a comment may say what the code must not do). */
const code = (file: string) =>
  text(file)
    .split('\n')
    .filter((line) => !/^\s*(\*|\/\/|\/\*)/.test(line))
    .join('\n');

const REVEAL = comp('venue-reveal.tsx');
const CARD = comp('venue-card.tsx');
/** Every file of the HOME group class screens (M47d). */
const HOME_FILES = [
  REVEAL,
  CARD,
  comp('request-place-view.tsx'),
  comp('place-detail.tsx'),
  comp('places-list.tsx'),
  comp('place-reason-sheet.tsx'),
  comp('tutor-places.tsx'),
  comp('home-parts.tsx'),
  comp('enrol-entry.tsx'),
  join(SRC, 'app', 'tutor-directory', 'group-places', '[placeId].tsx'),
  join(SRC, 'lib', 'groups', 'places.ts'),
  join(SRC, 'lib', 'groups', 'venue.ts'),
];
const offenders = (pattern: RegExp, files: string[] = HOME_FILES) => files.filter((file) => pattern.test(code(file))).map((file) => file.slice(SRC.length));

describe('classes at a home: the venue (where children are taught)', () => {
  it('writes nothing to the phone, logs nothing and shares, copies or links nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
    expect(offenders(/Clipboard|expo-clipboard|Share\b|Linking|mailto:|tel:|maps\.|geo:|<WebView|WebBrowser|selectable|expo-print/)).toEqual([]);
  });

  it('is read in one place only: the reveal, through the one-shot read and the screenshot lock', () => {
    expect(offenders(/\breadFamilyVenue\b|\breadTutorVenue\b/, HOME_FILES.filter((file) => file !== REVEAL))).toEqual([]);
    const reveal = code(REVEAL);
    expect(reveal.match(/\buseMutation\(/g)).toHaveLength(1);
    expect(reveal).toMatch(/useMutation\(venueReadOptions\(/);
    expect(reveal).toMatch(/await revealVenue\(\{/);
    // never a query: a query would keep the venue and read it again
    expect(offenders(/\buseQuery\(|useInfiniteQuery|queryFn:/, [REVEAL, CARD])).toEqual([]);
    expect(offenders(/venue/i, [join(SRC, 'lib', 'groups', 'keys.ts')])).toEqual([]);
  });

  it('is held in one component\'s state and read from nowhere else', () => {
    const reveal = code(REVEAL);
    expect(reveal.match(/useState<ShownVenue \| null>/g)).toHaveLength(1);
    expect(reveal).toMatch(/setShown\(result\.shown\)/);
    expect(offenders(/\b(?:shown|answer)\.venue\b/, HOME_FILES.filter((file) => file !== REVEAL && !file.endsWith('venue.ts')))).toEqual([]);
  });

  it('goes from the screen after two minutes, on leaving the foreground, on losing focus and when the component goes, and gives protection back each time', () => {
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/setTimeout\(hide, shownForMs\(shown\.readableUntil, Date\.now\(\)\)\)/);
    expect(reveal).toMatch(/AppState\.addEventListener\('change'/);
    expect(reveal).toMatch(/dropsVenueIn\(state\)/);
    expect(reveal).toMatch(/useFocusEffect\(\s*useCallback\(\(\) => \{\s*focused\.current = true;\s*return \(\) => \{\s*focused\.current = false;\s*hide\(\);/);
    expect(reveal).toMatch(/isCurrent: \(\) => focused\.current && AppState\.currentState === 'active'/);
    expect(reveal).toMatch(/clearTimeout\(timer\)/);
    expect(reveal).toMatch(/subscription\.remove\(\)/);
    // hide gives the lock back, the unmount disposes it
    expect(reveal).toMatch(/const hide = useCallback\(\(\) => \{\s*setShown\(null\);\s*void lock\.release\(\);/);
    expect(reveal).toMatch(/lock\.revive\(\);\s*return \(\) => void lock\.dispose\(\)/);
  });

  it('turns screenshot protection on BEFORE it is read, through the tested lock, never from a hook inside a sheet or modal', () => {
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/createCaptureLock\(\{ prevent: preventScreenCaptureAsync, allow: allowScreenCaptureAsync \}, VENUE_CAPTURE_KEY\)/);
    expect(reveal).not.toMatch(/usePreventScreenCapture/);
    expect(reveal).not.toMatch(/\.acquire\(\)/);
    // the order is `revealVenue`'s (lib/groups/venue.test.ts); the reveal draws no modal or sheet of its own
    expect(reveal).not.toMatch(/<Sheet|<Modal|Alert\./);
    const venue = code(join(SRC, 'lib', 'groups', 'venue.ts'));
    expect(venue.indexOf('deps.lock.acquire()')).toBeGreaterThan(-1);
    expect(venue.indexOf('deps.lock.acquire()')).toBeLessThan(venue.indexOf('deps.run()'));
    expect(offenders(/addScreenshotListener|useScreenshot|addScreenRecordingListener|requestPermissionsAsync/)).toEqual([]);
  });

  it('is read out by a screen reader only when it is focused, never announced by itself', () => {
    const reveal = code(REVEAL);
    expect(reveal).toMatch(/accessibilityLabel=\{`\$\{t\('mobile\.groups\.home\.venue\.shownLabel'\)\}: \$\{shown\.venue\}`\}/);
    expect(reveal.match(/accessibilityLiveRegion/g)).toHaveLength(1);
    expect(reveal).toMatch(/\{unprotected \? \(\s*<Text variant="caption" tone="destructive" accessibilityRole="alert" accessibilityLiveRegion="polite">/);
    expect(offenders(/useAnnounce\([^)]*venue/i)).toEqual([]);
  });

  it('remounts an open reveal after the tutor saves a new venue, so the old text is never left on the screen', () => {
    const card = code(CARD);
    expect(card).toMatch(/setRevealKey\(\(key\) => key \+ 1\)/);
    expect(card).toMatch(/<VenueReveal key=\{revealKey\}/);
  });

  it('is typed in a field that is not remembered, suggested or autofilled, dropped when the app is put away and sent through a mutation that is reset', () => {
    const card = code(CARD);
    expect(card).toMatch(/autoComplete="off"/);
    expect(card).toMatch(/autoCorrect=\{false\}/);
    expect(card).toMatch(/spellCheck=\{false\}/);
    expect(card).toMatch(/importantForAutofill="no"/);
    expect(card).toMatch(/textContentType="none"/);
    expect(card).toMatch(/AppState\.addEventListener\('change'/);
    expect(card).toMatch(/saveVenueThrough\(\{ run: save\.mutateAsync, reset: save\.reset \}, venue\)/);
    expect(card).toMatch(/useMutation\(venueSaveOptions\(/);
    expect(card).toMatch(/setText\(''\)/);
    // the typed place is never an Idempotency-Key, a query key or a route
    expect(offenders(/Idempotency-Key|queryKey: \[[^\]]*venue|params: \{[^}]*venue/i, [CARD, REVEAL])).toEqual([]);
  });

  it('is shown to the tutor only for a weekly time that has one, and to a family only for an accepted place the API lets them read', () => {
    expect(code(comp('tutor-section-detail.tsx'))).toMatch(/section\.venueGiven === true/);
    expect(code(comp('place-detail.tsx'))).toMatch(/actions\.venue && placeId \? <VenueReveal key=\{placeId\} target=\{\{ kind: 'family', placeId \}\} \/>/);
    // never in a list row
    expect(offenders(/VenueReveal/, [comp('places-list.tsx'), comp('tutor-places.tsx'), comp('group-class-card.tsx'), comp('class-detail-view.tsx')])).toEqual([]);
  });

  it('is read by a person with an accepted place or the tutor only: the family\'s read needs the place\'s own flag, never a role', () => {
    expect(code(join(SRC, 'lib', 'groups', 'places.ts'))).toMatch(/place\.capabilities\?\.canReadVenue === true && place\.status === 'ACCEPTED'/);
  });
});

describe('classes at a home: no money anywhere', () => {
  const NO_MONEY = HOME_FILES.filter((file) => !file.endsWith('home-parts.tsx'));

  it('reads no price, total, payment, hold, notice or commission on any request, place or venue screen', () => {
    expect(offenders(/useMoney|totalMinor|totalOf|payableType|runPayableFlow|useLessonPay|FamilyNoticeSheet|holdEnrolment|holdBody|enrolmentDeadline|refund|commission/i, NO_MONEY)).toEqual([]);
    // the one informative amount goes to `HomePriceLine` and nowhere else
    const lines = NO_MONEY.flatMap((file) => code(file).split('\n').filter((line) => /currencyCode/.test(line) && !/HomePriceLine/.test(line)));
    expect(lines).toEqual([]);
  });

  it('shows the one informative price only as "paid directly to the tutor" or "arranged", and the note on the screens', () => {
    const parts = code(comp('home-parts.tsx'));
    expect(parts).toMatch(/mobile\.groups\.home\.priceInformative/);
    expect(parts).toMatch(/mobile\.groups\.home\.priceArranged/);
    expect(code(comp('request-place-view.tsx'))).toMatch(/<HomeNote \/>/);
    expect(code(comp('place-detail.tsx'))).toMatch(/<HomeNote \/>/);
    expect(code(comp('tutor-section-detail.tsx'))).toMatch(/home \? <HomeNote \/>/);
  });

  it('does arithmetic on no amount', () => {
    expect(offenders(/\w*Minor\)?\s*[-+*/]\s*[\w(]|[\w)]\s*[-+*/]\s*\w+\.\w*Minor/)).toEqual([]);
  });

  it('shows no total, no per-class price and no money in the weekly times of a class at a home', () => {
    const detail = code(comp('class-detail-view.tsx'));
    expect(detail).toMatch(/\{!home && total !== undefined && currency \?/);
    expect(detail).toMatch(/\{!home && time\.pricePerSessionMinor !== undefined && currency \?/);
    expect(detail).toMatch(/mobile\.groups\.home\.times\.request/);
    const tutor = code(comp('tutor-section-detail.tsx'));
    expect(tutor).toMatch(/\{!home && section\.totalMinor !== undefined && currency \?/);
  });

  it('says nothing about money when a weekly time of a class at a home is cancelled: families are told, the places end, nothing was paid', () => {
    const sheet = code(comp('section-sheets.tsx'));
    const cancel = sheet.slice(sheet.indexOf('export function CancelSectionSheet'));
    expect(cancel).toMatch(/const home = section\.deliveryMode === 'HOME';/);
    expect(cancel).toMatch(/t\(home \? 'mobile\.groups\.home\.tutor\.cancelSectionBody' : 'mobile\.groups\.tutor\.cancelSection\.body'\)/);
    const en = JSON.parse(text(join(SRC, '..', '..', '..', 'packages', 'i18n', 'messages', 'en.json'))) as { mobile: { groups: { home: { tutor: { cancelSectionBody: string } } } } };
    const words = en.mobile.groups.home.tutor.cancelSectionBody;
    expect(words).toMatch(/told/);
    expect(words).toMatch(/Nothing was paid/);
    expect(words).not.toMatch(/refunded|paid back|returned|amount|price/i);
  });

  it('has no payment step: a request goes straight to the place, with no notice and no pay hand-off', () => {
    const request = code(comp('request-place-view.tsx'));
    expect(request).toMatch(/pathname: '\/tutor-directory\/group-places\/\[placeId\]'/);
    expect(request).not.toMatch(/group-enrolments\/\[enrolmentId\]|notice|useLessonPay|payment/i);
  });
});

describe('classes at a home: requests and answers', () => {
  it('makes every request, answer and venue write fail at once when offline and keeps no mutation', () => {
    for (const name of ['request-place-view.tsx', 'place-reason-sheet.tsx', 'tutor-places.tsx']) {
      const source = code(comp(name));
      const mutations = source.match(/useMutation\(\{/g)?.length ?? 0;
      expect(mutations, name).toBeGreaterThan(0);
      expect(source.match(/gcTime: 0/g)?.length ?? 0, name).toBe(mutations);
      expect(source.match(/networkMode: 'always'/g)?.length ?? 0, name).toBe(mutations);
    }
    expect(code(REVEAL)).not.toMatch(/useMutation\(\{/);
  });

  it('keeps one Idempotency-Key per unchanged request and renews it after an answer', () => {
    const request = code(comp('request-place-view.tsx'));
    expect(request).toMatch(/attemptFor\(attempt\.current, body, randomUUID\)/);
    expect(request).toMatch(/holdAttemptAfter\(current,/);
    expect(offenders(/Idempotency-Key/, HOME_FILES)).toEqual([]);
    // only the request carries one: the withdrawal, the answers and the venue do not
    const requests = text(join(SRC, 'lib', 'groups', 'requests.ts'));
    for (const name of ['cancelPlace', 'acceptPlace', 'declinePlace', 'removePlace', 'putVenue', 'readFamilyVenue', 'readTutorVenue']) {
      expect(requests, name).toMatch(new RegExp(`${name} = [^\\n]*\\n?[^\\n]*`));
      expect(requests.split(`export const ${name}`)[1]!.split('export const')[0], name).not.toMatch(/Idempotency-Key/);
    }
  });

  it('draws a learner for the tutor as first name, age band and grade and the state, nothing else', () => {
    const source = code(comp('tutor-places.tsx'));
    const fields = new Set([...source.matchAll(/\bentry\.(\w+)/g)].map((match) => match[1]));
    const allowed = ['ageBand', 'answerBy', 'firstName', 'grade', 'gradeLabel', 'placeId', 'status'];
    expect([...fields].filter((field) => !allowed.includes(field!))).toEqual([]);
    expect(source).not.toMatch(/guardian|family|parent|phone|email|surname|area|venue/i);
  });

  it('puts only ids into a route', () => {
    for (const file of [comp('request-place-view.tsx'), comp('place-detail.tsx'), comp('places-list.tsx')]) {
      for (const match of code(file).matchAll(/params:\s*(\{[^{}]*\}|placeParams\([^)]*\))/g)) {
        expect(match[1], file).toMatch(/placeId|placeParams|classId/);
        expect(match[1], file).not.toMatch(/name|venue|area|title|answerBy/i);
      }
    }
    expect(code(join(SRC, 'app', 'tutor-directory', 'group-places', '[placeId].tsx'))).toMatch(/useLocalSearchParams<\{ placeId: string \}>/);
  });

  it('never puts a place, a child or the area into a title or a notification', () => {
    expect(offenders(/setOptions\(|Notifications\.|scheduleNotification|generateMetadata/)).toEqual([]);
  });

  it('offers the places page only from what the API answered: a refusal of the list says nothing instead of failing the page', () => {
    const list = code(comp('enrolments-view.tsx'));
    expect(list).toMatch(/places\.isError && !placesAreOff\(places\.error\)/);
    const queries = code(join(SRC, 'lib', 'groups', 'queries.ts'));
    // only a refusal means "none": a network failure is not swallowed
    expect(queries).toMatch(/fetchPlaces\('UPCOMING', undefined, 1\)[\s\S]*catch \(error\) \{[\s\S]*if \(placesAreOff\(error\)\) return false;\s*throw error;/);
    expect(list).toMatch(/rows\.length === 0 && \(placeRows\.length > 0 \|\| placeError\)/);
  });

  it('is cleared with the rest of the tutoring memory (every key is under the memory-only root, see keys.test.ts)', () => {
    const keys = text(join(SRC, 'lib', 'groups', 'keys.ts'));
    expect(keys).toMatch(/places: \(scope: EnrolmentScope\) => \[TUTORING_ROOT, GROUPS_SEGMENT, 'places', scope\]/);
    expect(keys).toMatch(/place: \(placeId: string\) => \[TUTORING_ROOT, GROUPS_SEGMENT, 'place', placeId\]/);
  });

  it('asks for the HOME search explicitly, and sends no classroom format with it', () => {
    const rules = code(join(SRC, 'lib', 'groups', 'rules.ts'));
    expect(rules).toMatch(/if \(draft\.atHome\) params\.deliveryMode = 'HOME';\s*else if \(draft\.mediaFormat\)/);
  });
});
