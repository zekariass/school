import { LOCALE_CODES } from '@school/i18n';

/** The route that finds the payment this phone started (two ids kept in memory) and shows what the server says about it. */
export const PAYMENT_RETURNED_ROUTE = '/fees/returned';

/**
 * The in-app route for the address a payment provider sends the payer back to (the school's `SCHOOL_PAYMENTS_RETURN_URL`, the
 * page `/payments/return`, with or without a language segment), or null when `link` is not that address. Accepts what the OS
 * hands to the app: a full URL or a bare path. Everything after the path (the provider's own reference, a status) is dropped
 * unread: the way back never believes the address, it only brings the payer to the status screen, which asks the server.
 */
export function paymentReturnRoute(link: string): string | null {
  const withoutOrigin = link.replace(/^[a-z][a-z0-9+.-]*:\/\/[^/]*/i, '');
  const path = /^school:\/\//i.test(link) ? `/${link.replace(/^school:\/\//i, '')}` : withoutOrigin;
  const [clean = ''] = path.split(/[?#]/);
  const parts = clean.split('/').filter(Boolean);
  const rest = parts[0] && (LOCALE_CODES as readonly string[]).includes(parts[0]) ? parts.slice(1) : parts;
  return rest.length === 2 && rest[0] === 'payments' && rest[1] === 'return' ? PAYMENT_RETURNED_ROUTE : null;
}
