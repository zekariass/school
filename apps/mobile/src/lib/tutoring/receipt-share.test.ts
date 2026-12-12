import { readFileSync } from 'node:fs';
import { join } from 'node:path';

import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { groupReferenceOf, hasGroupReceipt } from '@/lib/groups/rules';

import { receiptShareText, type ReceiptShareFormat, type ReceiptShareWords } from './receipt-share';

const SRC = join(__dirname, '..', '..');

const WORDS: ReceiptShareWords = {
  title: 'Receipt for LSN-AB12-CD34',
  labels: { number: 'Receipt number', reference: 'Lesson reference', tutor: 'Tutor', when: 'When', amount: 'Amount paid', currency: 'Currency', paid: 'Paid on' },
  tutorFallback: 'Your tutor',
};
const FORMAT: ReceiptShareFormat = {
  money: (minor, currency) => `${currency} ${(minor / 100).toFixed(2)}`,
  instant: (iso) => `on ${iso.slice(0, 10)}`,
};

describe('receiptShareText', () => {
  it('has the reference, the date, the amount, the currency and the tutor, as plain lines', () => {
    const text = receiptShareText(
      { number: 'LRC-000042', reference: 'LSN-AB12-CD34', tutor: { displayName: 'Hana T.' }, when: '2026-12-14T15:00:00Z', amountMinor: 90000, currencyCode: 'ETB', paidAt: '2026-12-10T08:00:00Z' },
      WORDS,
      FORMAT,
    );
    expect(text).toBe(
      ['Receipt for LSN-AB12-CD34', '', 'Receipt number: LRC-000042', 'Lesson reference: LSN-AB12-CD34', 'Tutor: Hana T.', 'When: on 2026-12-14', 'Amount paid: ETB 900.00', 'Currency: ETB', 'Paid on: on 2026-12-10'].join('\n'),
    );
  });

  it('leaves out what the API did not send and names a missing tutor in words', () => {
    const text = receiptShareText({ amountMinor: 500, currencyCode: 'USD' }, WORDS, FORMAT);
    expect(text).toBe(['Receipt for LSN-AB12-CD34', '', 'Tutor: Your tutor', 'Amount paid: USD 5.00', 'Currency: USD'].join('\n'));
  });

  it('carries nothing but the chosen facts: no child, provider reference, status or contact, whatever the answer holds', () => {
    // A real answer has more than the shareable facts; only those chosen by name are read.
    const answer = {
      number: 'LRC-000042',
      reference: 'LSN-AB12-CD34',
      tutor: { displayName: 'Hana T.', id: 'tutor-id-secret', phone: '+000' },
      when: '2026-12-14T15:00:00Z',
      amountMinor: 90000,
      currencyCode: 'ETB',
      paidAt: '2026-12-10T08:00:00Z',
      learner: { firstName: 'Abebe', age: 9 },
      providerReference: 'pi_secret_123',
      bookingStatus: 'COMPLETED',
    };
    const text = receiptShareText(answer, WORDS, FORMAT);
    for (const secret of ['Abebe', 'pi_secret_123', 'tutor-id-secret', '+000', 'COMPLETED']) expect(text).not.toContain(secret);
  });

  it('cleans control and bidirectional characters and a currency that is not a code, and stays short', () => {
    const text = receiptShareText({ tutor: { displayName: 'Hana\n‮T.\u0007' }, amountMinor: 1, currencyCode: 'etb; drop' }, WORDS, FORMAT);
    expect(text).toContain('Tutor: Hana T.');
    expect(text).not.toMatch(/[\u0000-\u0008‎‏‪-‮]/);
    expect(text).not.toContain('Currency:');
    expect(receiptShareText({ tutor: { displayName: 'x'.repeat(5000) } }, WORDS, FORMAT).length).toBeLessThanOrEqual(1000);
  });
});

describe('group receipts', () => {
  it('accepts only a GRP reference of the known shape', () => {
    expect(groupReferenceOf('GRP-AB12-CD34')).toBe('GRP-AB12-CD34');
    for (const bad of [undefined, '', 'LSN-AB12-CD34', 'GRP-ab12-cd34', 'GRP-AB12-CD3', 'GRP-AB12-CD34 x']) expect(groupReferenceOf(bad)).toBe('');
  });

  it('offers a receipt once a place was paid for, never for a hold', () => {
    for (const status of ['CONFIRMED', 'COMPLETED', 'CANCELLED', 'REFUNDED']) expect(hasGroupReceipt(status)).toBe(true);
    for (const status of ['HELD', 'EXPIRED', undefined, 'OTHER']) expect(hasGroupReceipt(status)).toBe(false);
  });

  it('has words in both languages, plural-free', () => {
    for (const locale of ['en', 'am'] as const) {
      const tree = (messages[locale] as { mobile: { groups: { receipt: Record<string, unknown>; enrolment: Record<string, unknown> }; lessons: { receipt: Record<string, unknown> } } }).mobile;
      expect(typeof tree.groups.receipt.share).toBe('string');
      expect(typeof tree.groups.enrolment.receipt).toBe('string');
      expect(typeof tree.lessons.receipt.share).toBe('string');
      expect(typeof tree.lessons.receipt.currency).toBe('string');
      expect(JSON.stringify(tree.groups.receipt)).not.toMatch(/\{\s*\w+\s*,\s*(plural|select)/);
    }
  });
});

describe('the Share button of the receipts', () => {
  const code = (file: string) =>
    readFileSync(join(SRC, file), 'utf8')
      .split('\n')
      .filter((line) => !/^\s*(\*|\/\/|\/\*)/.test(line))
      .join('\n');
  const BUTTON = 'components/lessons/share-receipt-button.tsx';

  it("uses React Native's own Share and nothing else to leave the app (no clipboard, no file, no link)", () => {
    expect(code(BUTTON)).toMatch(/Share\.share\(\{ message: text \}\)/);
    for (const file of [BUTTON, 'components/lessons/receipt-view.tsx', 'components/groups/group-receipt-view.tsx', 'lib/tutoring/receipt-share.ts']) {
      expect(code(file)).not.toMatch(/expo-clipboard|Clipboard|expo-sharing|expo-file-system|expo-print|Linking|console\.|async-storage|expo-secure-store/);
    }
  });

  it('is on both receipts and builds its text only through receiptShareText', () => {
    expect(code('components/lessons/receipt-view.tsx')).toMatch(/<ShareReceiptButton text=\{text\}/);
    expect(code('components/groups/group-receipt-view.tsx')).toMatch(/<ShareReceiptButton text=\{text\}/);
    for (const file of ['components/lessons/receipt-view.tsx', 'components/groups/group-receipt-view.tsx']) expect(code(file)).toMatch(/receiptShareText\(/);
  });

  it('never hands a learner, a provider reference or a status to the shared text', () => {
    for (const file of ['components/lessons/receipt-view.tsx', 'components/groups/group-receipt-view.tsx']) {
      const source = readFileSync(join(SRC, file), 'utf8');
      const call = /receiptShareText\(\s*\{([^}]*)\}/.exec(source)?.[1] ?? '';
      expect(call.length).toBeGreaterThan(40);
      expect(call).not.toMatch(/learner|providerReference|provider|status|firstName|Reference: receipt/i);
    }
  });
});
