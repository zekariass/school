/**
 * The plain-text receipt the Share button hands to the system share sheet (React Native's own `Share`: no native package). Pure.
 *
 * It holds the receipt number, the reference, the tutor's public display name, the date, the amount and the currency code, and **nothing
 * else**: no child's name or age, no provider reference, no status or refund line, no contact. Every line is chosen here by name, so a
 * field the API adds later never leaks into a shared message. Labels and formats come from the caller (the catalog and the person's place).
 */

export interface ReceiptShareWords {
  /** The heading, already translated ("Receipt for LSN-AB12-CD34"). */
  title: string;
  labels: { number: string; reference: string; tutor: string; when: string; amount: string; currency: string; paid: string };
  /** Said when the receipt names no tutor. */
  tutorFallback: string;
}

export interface ReceiptShareFormat {
  money: (minor: number, currency: string) => string;
  instant: (iso: string) => string;
}

/** The facts of a lesson receipt (`TutoringLessonReceipt`) or a class receipt (`TutoringGroupReceipt`) that may be shared. */
export interface ShareableReceipt {
  number?: string | undefined;
  reference?: string | undefined;
  tutor?: { displayName?: string | undefined } | undefined;
  /** The lesson's start, or a class's first session. */
  when?: string | undefined;
  amountMinor?: number | undefined;
  currencyCode?: string | undefined;
  paidAt?: string | undefined;
}

const MAX_LENGTH = 1000;
const CURRENCY = /^[A-Z]{3}$/;

/** One line of text: control and bidirectional characters removed, runs of white space collapsed. */
function plain(value: string | undefined): string {
  return (value ?? '').replace(/[\u0000-\u001f\u007f-\u009f‎‏‪-‮⁦-⁩]/g, ' ').replace(/\s+/g, ' ').trim();
}

export function receiptShareText(receipt: ShareableReceipt, words: ReceiptShareWords, format: ReceiptShareFormat): string {
  const hasAmount = receipt.amountMinor !== undefined && !!receipt.currencyCode;
  const currency = receipt.currencyCode && CURRENCY.test(receipt.currencyCode) ? receipt.currencyCode : '';
  const lines: [string, string][] = [
    [words.labels.number, plain(receipt.number)],
    [words.labels.reference, plain(receipt.reference)],
    [words.labels.tutor, plain(receipt.tutor?.displayName) || words.tutorFallback],
    [words.labels.when, receipt.when ? plain(format.instant(receipt.when)) : ''],
    [words.labels.amount, hasAmount ? plain(format.money(receipt.amountMinor!, receipt.currencyCode!)) : ''],
    [words.labels.currency, currency],
    [words.labels.paid, receipt.paidAt ? plain(format.instant(receipt.paidAt)) : ''],
  ];
  const text = [plain(words.title), '', ...lines.filter(([, value]) => value !== '').map(([label, value]) => `${plain(label)}: ${value}`)].join('\n');
  return text.length > MAX_LENGTH ? text.slice(0, MAX_LENGTH) : text;
}
