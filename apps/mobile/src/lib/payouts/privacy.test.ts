import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');

function sources(path: string): string[] {
  if (statSync(path).isFile()) return [path];
  return readdirSync(path).flatMap((name) => {
    const child = join(path, name);
    if (statSync(child).isDirectory()) return sources(child);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [child] : [];
  });
}

const FILES = [...sources(join(SRC, 'lib', 'payouts')), ...sources(join(SRC, 'components', 'payouts'))];
const text = (file: string) => readFileSync(file, 'utf8');
const rel = (file: string) => file.slice(SRC.length);
/** The code without comments (a comment may say what the code must not do). */
const code = (file: string) =>
  text(file)
    .split('\n')
    .filter((line) => !/^\s*(\*|\/\/|\/\*|\{\/\*)/.test(line))
    .join('\n');
const offenders = (pattern: RegExp, files: string[] = FILES) => files.filter((file) => pattern.test(code(file))).map(rel);

const SHEET = join(SRC, 'components', 'payouts', 'account-sheet.tsx');
const REQUESTS = join(SRC, 'lib', 'payouts', 'requests.ts');
const REQUEST_CARD = join(SRC, 'components', 'payouts', 'request-card.tsx');
const COMPONENTS = FILES.filter((file) => file.includes(join('components', 'payouts')));

describe("the tutor's payout screens: privacy (money, a masked number, a typed account number)", () => {
  it('finds the code', () => {
    expect(FILES.length).toBeGreaterThan(14);
  });

  it('writes nothing to the phone and logs nothing', () => {
    expect(offenders(/@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|expo-file-system|@\/lib\/offline|@\/lib\/db|\bconsole\./)).toEqual([]);
  });

  it('copies, shares, prints or opens nothing: no clipboard, no selectable text, no share sheet, no link, no mail, no call', () => {
    expect(offenders(/Clipboard|expo-clipboard|selectable|Share\b|expo-sharing|expo-print|expo-linking|Linking|mailto:|tel:|WebBrowser|<WebView/)).toEqual([]);
  });

  it('uses no route at all: nothing of a payout (an amount, a name, a number, an id) goes into an address, a title or a notification', () => {
    expect(offenders(/expo-router|useRouter|router\.|useLocalSearchParams|useGlobalSearchParams|setOptions\(|Notifications\.|scheduleNotification|useNavigation|Stack\.Screen/)).toEqual([]);
  });

  it('shows no picture and fetches no media', () => {
    expect(offenders(/useMediaUrl|<MediaImage|<Image\b|<FeedImage|<Avatar|variant=["']MEDIUM["']/)).toEqual([]);
  });

  it('does arithmetic on no money (the amounts are the API\'s; the only comparison is the request form against its minimum and available)', () => {
    expect(offenders(/Minor\s*[-+*/]\s*[\w(]|[\w)]\s*[-+*/]\s*\w*Minor\b/, COMPONENTS)).toEqual([]);
  });

  it('never shows or reads who at finance acted, nor a limit that needs two people', () => {
    expect(offenders(/approvedBy|reviewedBy|rejectedBy|failedBy|paidBy|secondApprovedBy|second_approval_minor|payout_second_approval/)).toEqual([]);
    expect(offenders(/secondApprovalRequired/, FILES.filter((file) => !file.endsWith(join('lib', 'payouts', 'rules.ts'))))).toEqual([]);
  });

  it('keeps every query short-lived and in memory', () => {
    expect(text(join(SRC, 'lib', 'payouts', 'queries.ts'))).toMatch(/const MEMORY = \{ gcTime: TUTORING_GC_MS, networkMode: 'online', retry: false, refetchOnWindowFocus: false \}/);
    for (const file of COMPONENTS) expect(code(file), rel(file)).not.toMatch(/\buseQuery\(|\buseInfiniteQuery\(|setQueryData|fetchQuery|prefetchQuery|persist/);
  });

  it('puts every mutation out of the mutation cache at once and never waits for the network with money or a number in hand', () => {
    const blocks = COMPONENTS.flatMap((file) => [...code(file).matchAll(/useMutation\(([\s\S]{0,60})/g)].map((match) => `${rel(file)}: ${match[1]}`));
    expect(blocks.length).toBe(4);
    expect(blocks.filter((block) => !/^\S+:\s*(\{\s*gcTime: 0|oneShotOptions\(|withdrawOptions\()/.test(block))).toEqual([]);
    for (const file of COMPONENTS.filter((candidate) => /useMutation\(\{/.test(code(candidate)))) {
      const body = code(file);
      for (const match of body.matchAll(/useMutation\(\{([\s\S]{0,120})/g)) {
        expect(match[1], rel(file)).toMatch(/gcTime: 0/);
        expect(match[1], rel(file)).toMatch(/networkMode: 'always'/);
        expect(match[1], rel(file)).toMatch(/retry: false/);
      }
    }
    const send = code(join(SRC, 'lib', 'payouts', 'send.ts'));
    const withdraw = code(join(SRC, 'lib', 'payouts', 'withdraw.ts'));
    for (const source of [send, withdraw]) {
      expect(source).toMatch(/gcTime: 0/);
      expect(source).toMatch(/retry: false/);
      expect(source).toMatch(/networkMode: 'always'/);
    }
  });

  it('sends an Idempotency-Key only on the payout request, never on an account', () => {
    const requests = text(REQUESTS);
    expect(requests.match(/'Idempotency-Key'/g)).toHaveLength(1);
    expect(requests).toMatch(/requestPayout[\s\S]*'Idempotency-Key'/);
    const addAccount = /export const addPayoutAccount[^\n]*/.exec(requests)?.[0] ?? '';
    expect(addAccount).toContain('payout-accounts');
    expect(addAccount).not.toContain('Idempotency');
    expect(offenders(/Idempotency-Key/, FILES.filter((file) => file !== REQUESTS))).toEqual([]);
    // the request's key is made from a random id, kept only for the same unchanged body
    const card = code(REQUEST_CARD);
    expect(card).toMatch(/payoutAttemptFor\(attempt\.current, body, randomUUID\)/);
    expect(card).toMatch(/payoutAttemptAfter\(current,/);
  });

  it('never reads an account number back: the phone calls no endpoint that returns one (finance only reads it, audited, on the web console)', () => {
    expect(offenders(/payout-accounts\/\{accountId\}\/number|\/platform\//)).toEqual([]);
  });
});

describe('the typed account number', () => {
  it('is named in one component only (the sheet), plus the call, the pure rules and the types', () => {
    const allowed = ['account-sheet.tsx', 'requests.ts', 'rules.ts', 'types.ts'];
    expect(offenders(/accountNumber(?!Masked|Problem)/).filter((file) => !allowed.some((name) => file.endsWith(name)))).toEqual([]);
    expect(offenders(/\bnumber\b\s*[,:)]/, COMPONENTS.filter((file) => file !== SHEET && !file.endsWith('parts.tsx')))).toEqual([]);
  });

  it('is sent from one place, through a one-shot mutation that is reset after every outcome, and dropped on success', () => {
    expect(offenders(/\baddPayoutAccount\b/, FILES.filter((file) => file !== REQUESTS && file !== SHEET))).toEqual([]);
    const sheet = code(SHEET);
    expect(sheet).toMatch(/useMutation\(oneShotOptions\(addPayoutAccount\)\)/);
    expect(sheet).toMatch(/sendThrough\(\{ run: add\.mutateAsync, reset: add\.reset \}/);
    expect(sheet).toMatch(/setNumber\(''\)/);
    expect(code(join(SRC, 'lib', 'payouts', 'send.ts'))).toMatch(/finally \{\s*mutation\.reset\(\)/);
  });

  it('is never a query, a key, or part of what an error shows', () => {
    expect(offenders(/queryKey:[^\n]*(number|amount|holder)/i)).toEqual([]);
    expect(code(join(SRC, 'lib', 'payouts', 'problem.ts'))).not.toMatch(/accountNumber|variables|\.body/);
  });

  it('is typed in a field that remembers, suggests, autofills, spell-checks and offers a copy menu for nothing, and is not a secure-text field', () => {
    const sheet = code(SHEET);
    const number = /<TextField\s+label=\{t\('mobile\.payouts\.account\.number'\)\}[\s\S]*?\/>/.exec(sheet)?.[0] ?? '';
    expect(number).not.toBe('');
    for (const attribute of ['autoComplete="off"', 'autoCorrect={false}', 'spellCheck={false}', 'importantForAutofill="no"', 'textContentType="none"', 'contextMenuHidden', 'keyboardType={numberKeyboard(method)}']) expect(number, attribute).toContain(attribute);
    // not secure: the person must be able to check what was typed, and the format check reads it
    expect(sheet).not.toContain('secureTextEntry');
  });

  it('is dropped when the app leaves the foreground, and the sheet is unmounted when it closes', () => {
    const sheet = code(SHEET);
    expect(sheet).toMatch(/AppState\.addEventListener\('change', \(state\) => \{\s*if \(state !== 'active'\) setNumber\(''\)/);
    expect(sheet).toMatch(/subscription\.remove\(\)/);
  });

  it('is typed under screenshot and screen-recording protection that is on BEFORE the sheet (an Android Modal copies FLAG_SECURE only when it is created)', () => {
    const card = code(join(SRC, 'components', 'payouts', 'accounts-card.tsx'));
    // never a hook inside the sheet: it would turn protection on after the dialog window exists
    expect(offenders(/usePreventScreenCapture|CaptureGuard/)).toEqual([]);
    expect(offenders(/preventScreenCaptureAsync|allowScreenCaptureAsync/, FILES.filter((file) => !file.endsWith('accounts-card.tsx')))).toEqual([]);
    // acquired first, then the sheet is mounted; if it cannot be turned on the sheet does not open
    expect(card).toMatch(/if \(await lock\.acquire\(\)\) setAdding\(true\);\s*else setUnprotected\(true\);/);
    // given back on close and when the card goes away
    expect(card).toMatch(/const close = \(\) => \{\s*setAdding\(false\);\s*void lock\.release\(\);/);
    expect(card).toMatch(/return \(\) => void lock\.dispose\(\);/);
    expect(card).toContain('{adding ? <AccountSheet onClose={close} /> : null}');
    expect(card).toContain('createCaptureLock({ prevent: preventScreenCaptureAsync, allow: allowScreenCaptureAsync }, ACCOUNT_CAPTURE_KEY)');
  });
});
