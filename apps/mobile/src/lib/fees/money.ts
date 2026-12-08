/**
 * Money on the phone. The API sends whole minor units (`int64`: cents, santim, ...) together with the ISO 4217 code of the
 * school's currency. Nothing here names a currency or a country, and nothing here adds, subtracts or splits an amount: it only
 * writes the API's number the way the person reads it. The number of decimals comes from the currency code itself (`Intl`).
 */

/** How many minor-unit decimals a currency has (2 for most, 0 for e.g. JPY, 3 for e.g. KWD). */
export function currencyDigits(currency: string): number {
  try {
    return new Intl.NumberFormat('en', { style: 'currency', currency }).resolvedOptions().maximumFractionDigits ?? 2;
  } catch {
    return 2;
  }
}

/** The amount in major units as plain text with exactly the currency's decimals, cut from the digits ("1250.50"): no rounding. */
export function minorToDecimalText(minor: number, currency: string): string {
  const digits = currencyDigits(currency);
  const negative = minor < 0;
  const text = String(Math.abs(Math.trunc(minor))).padStart(digits + 1, '0');
  if (digits === 0) return `${negative ? '-' : ''}${text}`;
  return `${negative ? '-' : ''}${text.slice(0, text.length - digits)}.${text.slice(text.length - digits)}`;
}

/**
 * An amount in minor units as the person reads it, in the UI language ("ETB 1,250.00"). Hermes' `Intl` may lack a currency or a
 * locale: then the plain text and the code are shown, never a guessed symbol and never a different amount.
 */
export function formatMoney(minor: number, currency: string, locale: string): string {
  const digits = currencyDigits(currency);
  try {
    return new Intl.NumberFormat(locale, { style: 'currency', currency, minimumFractionDigits: digits, maximumFractionDigits: digits }).format(
      Number(minorToDecimalText(minor, currency)),
    );
  } catch {
    return `${minorToDecimalText(minor, currency)} ${currency}`;
  }
}
