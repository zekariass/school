import { readdirSync, readFileSync, statSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

const SRC = join(__dirname, '..', '..');
const ROOTS = [join(SRC, 'lib', 'fees'), join(SRC, 'components', 'fees'), join(SRC, 'app', 'fees')];

function sources(dir: string): string[] {
  return readdirSync(dir).flatMap((name) => {
    const path = join(dir, name);
    if (statSync(path).isDirectory()) return sources(path);
    return /\.(ts|tsx)$/.test(name) && !/\.test\.tsx?$/.test(name) ? [path] : [];
  });
}

const files = ROOTS.flatMap(sources);
const rel = (file: string) => file.slice(SRC.length);
const text = (file: string) => readFileSync(file, 'utf8');
/** The code of a file without its comments (the rules are about what the code does, not what it says). */
const code = (file: string) => text(file).replace(/\/\*[\s\S]*?\*\//g, '').replace(/(^|[^:])\/\/.*$/gm, '$1');

/**
 * What a school billed, what a family paid and the receipts are family finances of children. The rules (CLAUDE.md, "Fees on the
 * phone") are about what the code must never do with them; these checks read the source and fail when somebody adds a way around.
 */
describe('fees privacy and money rules', () => {
  it('finds the fees code', () => {
    expect(files.length).toBeGreaterThan(25);
  });

  /** The one file that touches the file system: the receipt PDF while the share sheet is open. */
  const SHARE_DEVICE = '/lib/fees/receipt-share-device.ts';

  it('writes a file only for the share sheet: in the cache folder, deleted afterwards', () => {
    const device = code(join(SRC, 'lib', 'fees', 'receipt-share-device.ts'));
    expect(device).toMatch(/createShareCache\('receipts-share'\)/);
    expect(device).toMatch(/cache\.dispose\(uri\)/);
    expect(device).not.toMatch(/Paths\.document|@\/lib\/storage|async-storage|expo-sqlite|expo-secure-store|MediaLibrary/i);
    const cache = code(join(SRC, 'lib', 'media', 'share-cache.ts'));
    expect(cache).toMatch(/new Directory\(Paths\.cache, folderName\)/);
    expect(cache).not.toMatch(/Paths\.document|documentDirectory|Paths\.bundle/);
    const users = files.filter((file) => /deviceReceiptShareDeps\(/.test(code(file)) && rel(file) !== SHARE_DEVICE);
    expect(users.map(rel)).toEqual(['/components/fees/receipt-pdf-button.tsx']);
    // Leftovers go at sign-out and when the session ends (clearFeesMemory), and at app start.
    expect(code(join(SRC, 'lib', 'fees', 'runtime.ts'))).toMatch(/purgeSharedReceipts\(\)/);
    expect(code(join(SRC, 'lib', 'bootstrap.ts'))).toMatch(/purgeSharedReceipts\(\)/);
    expect(code(join(SRC, 'components', 'fees', 'receipt-pdf-button.tsx'))).toMatch(/gcTime: 0/);
  });

  it('never writes anything else to the phone: no key-value store, SQLite, SecureStore, offline cache, outbox or file write', () => {
    const forbidden = [/@\/lib\/storage/, /async-storage/i, /expo-sqlite/, /expo-secure-store/, /@\/lib\/offline/, /@\/lib\/sync/, /@\/lib\/db/, /expo-file-system/, /writeAsStringAsync|\.write\(|\.create\(|\.copy\(|\.move\(/];
    const offenders = files.filter((file) => rel(file) !== SHARE_DEVICE && forbidden.some((pattern) => pattern.test(code(file))));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('never logs: no console call, no analytics', () => {
    const offenders = files.filter((file) => /\bconsole\.|analytics|Sentry|crashlytics/i.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('never puts anything in a route but ids: only paymentId, invoiceId, receiptId and studentId are params', () => {
    // `bookingId` and `enrolmentId`: the status screen is shared with the payment of a tutoring lesson (M46) and of a group-class place (M47), which name what they belong to.
    const allowed = new Set(['paymentId', 'invoiceId', 'receiptId', 'studentId', 'bookingId', 'enrolmentId']);
    const offenders: string[] = [];
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) {
      for (const match of code(file).matchAll(/params:\s*\{([^}]*)\}/g)) {
        for (const entry of match[1]!.split(',')) {
          const name = entry.split(':')[0]!.trim();
          if (name && !allowed.has(name)) offenders.push(`${rel(file)}: ${name}`);
        }
      }
      for (const match of code(file).matchAll(/useLocalSearchParams<\{([^}]*)\}>/g)) {
        for (const entry of match[1]!.split(';')) {
          const name = entry.split(':')[0]!.replace('?', '').trim();
          if (name && !allowed.has(name)) offenders.push(`${rel(file)}: ${name}`);
        }
      }
    }
    expect(offenders).toEqual([]);
  });

  it('keeps every query under the private root, in memory for minutes (the payment reads for no time at all), online only', () => {
    const queries = text(join(SRC, 'lib', 'fees', 'queries.ts'));
    expect(queries).toMatch(/gcTime: FEES_GC_MS/);
    expect(queries).toMatch(/networkMode: 'online'/);
    for (const match of queries.matchAll(/queryKey:\s*(\w+)/g)) expect(match[1]).toMatch(/Key$|^balancesKey$|^paymentKey$|^invoiceKey$|^receiptKey$|^probeKey$|^invoicesKey$|^receiptsKey$/);
    // The payment's status screen: no copy of a payment outlives its screen.
    expect(queries).toMatch(/useStoredPayment[\s\S]*gcTime: 0/);
    const status = text(join(SRC, 'components', 'fees', 'payment-status.tsx'));
    expect(status).toMatch(/gcTime: 0/);
    expect(status).toMatch(/queryKey: confirmKey\(paymentId\)/);
  });

  it('sends an Idempotency-Key only on the start of a payment: nowhere else, never on confirm', () => {
    const offenders = files.filter((file) => /Idempotency-Key/.test(code(file)));
    expect(offenders.map(rel)).toEqual(['/lib/fees/requests.ts']);
    const requests = code(join(SRC, 'lib', 'fees', 'requests.ts'));
    expect(requests.match(/Idempotency-Key/g)).toHaveLength(1);
    const startOnly = requests.slice(requests.indexOf('export const startPayment'), requests.indexOf('export const confirmPayment'));
    expect(startOnly).toMatch(/Idempotency-Key/);
  });

  it('opens a payment page only through the one guarded flow, only with the link of afterStart (https from the API), never from a route or a notification', () => {
    const openers = files.filter((file) => /openBrowserAsync|openAuthSessionAsync|Linking\.|WebBrowser/.test(code(file)));
    expect(openers.map(rel)).toEqual(['/components/fees/use-pay-flow.ts']);
    const hook = code(join(SRC, 'components', 'fees', 'use-pay-flow.ts'));
    expect(hook).toMatch(/open: \(url\) => WebBrowser\.openBrowserAsync\(url\)/);
    expect(hook).not.toMatch(/checkoutUrl/);
    // The link goes from the answer to the browser inside one call: only what afterStart accepted is opened.
    const flow = code(join(SRC, 'lib', 'fees', 'pay-flow.ts'));
    expect(flow).toMatch(/afterStart\(payment\)/);
    expect(flow).toMatch(/deps\.open\(next\.url\)/);
    expect(flow).not.toMatch(/checkoutUrl/);
    // The one read that keeps the link is used by the pay flow alone and never by a query.
    const readers = files.filter((file) => /readPaymentForCheckout/.test(code(file)) && !/lib\/fees\/requests\.ts$/.test(file));
    expect(readers.map(rel)).toEqual(['/components/fees/use-pay-flow.ts']);
    for (const file of files) expect(code(file), rel(file)).not.toMatch(/setQueryData\([^)]*(checkout|payment)/i);
  });

  it('keeps the checkout link out of every read: the stored and confirmed payment lose it', () => {
    const requests = code(join(SRC, 'lib', 'fees', 'requests.ts'));
    expect(requests.match(/withoutLink\(/g)?.length).toBe(2);
    const offenders = files.filter((file) => /\.checkoutUrl/.test(code(file)) && !/lib\/fees\/checkout\.ts$/.test(file));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('believes nothing but the server: the status comes from outcomeOf over the stored payment, the address is never read', () => {
    const status = code(join(SRC, 'components', 'fees', 'payment-status.tsx'));
    expect(status).toMatch(/outcomeOf\(view\)/);
    // No screen reads a provider's reference or status from the address of a link or route.
    for (const file of files.filter((candidate) => candidate.endsWith('.tsx'))) expect(code(file), rel(file)).not.toMatch(/useGlobalSearchParams|Linking\.(getInitialURL|useURL|parse)|tx_ref|trxref|reference=/);
    const returned = code(join(SRC, 'app', 'fees', 'returned.tsx'));
    expect(returned).not.toMatch(/useLocalSearchParams/);
  });

  it('never claims that nothing was charged: the server never says so', () => {
    const used = files.filter((file) => /family\.fees\.pay\.unsafeLink/.test(code(file)));
    expect(used.map(rel)).toEqual([]);
  });

  it('leaves the provider return address to the web: the app claims no verified link for it', () => {
    expect(text(join(SRC, '..', 'app.config.ts'))).not.toMatch(/payments\/return/);
  });

  it('computes no amount: no money field is ever part of an arithmetic expression', () => {
    const arithmetic = /\w*Minor\b\s*[-+*/%]\s*[\w(]|[\w)]\s*[-+*/%]\s*\w*Minor\b/;
    const offenders = files.filter((file) => arithmetic.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('shows text as plain text: no link rendering, no markup, no web view', () => {
    const offenders = files.filter((file) => /LinkedText|dangerouslySetInnerHTML|<WebView/.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('puts no amount, number or name in a header or title: the stack titles are fixed words', () => {
    const layout = code(join(SRC, 'app', 'fees', '_layout.tsx'));
    for (const match of layout.matchAll(/title: t\(([^)]*)\)/g)) expect(match[1]).not.toMatch(/\$\{|,/);
    const offenders = files.filter((file) => /Stack\.Screen options=\{\{ title:/.test(code(file)));
    expect(offenders.map(rel)).toEqual([]);
  });

  it('is wiped at sign-out and when the session ends', () => {
    const session = text(join(SRC, 'lib', 'session', 'session-provider.tsx'));
    expect(session.match(/clearFeesMemory\(queryClient\)/g)).toHaveLength(2);
    const runtime = text(join(SRC, 'lib', 'fees', 'runtime.ts'));
    for (const call of ['endFeesEpoch', 'clearPendingPayments', 'clearPayKeys', 'clearReceiptWatch', 'clearAsked']) expect(runtime).toMatch(new RegExp(`${call}\\(\\)`));
    expect(runtime).toMatch(/removeQueries\(\{ queryKey: \[FEES_ROOT\] \}\)/);
  });

  it('keeps the persisted-cache predicate wired to the fees root', () => {
    expect(text(join(SRC, 'lib', 'query', 'persistence.ts'))).toMatch(/isPersistableFeesQuery\(queryKey\)/);
  });

  it('does not touch the generated client', () => {
    for (const file of files) expect(text(file), rel(file)).not.toMatch(/packages\/api-client\/src\/generated/);
  });
});
