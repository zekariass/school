/**
 * Money on the phone. The API sends whole minor units (`int64`: cents, santim, ...) together with the ISO 4217 code of the
 * school's currency. Nothing here names a currency or a country, and nothing here adds, subtracts or splits an amount: it only
 * writes the API's number the way the person reads it. The number of decimals is the platform's own (`minorUnits` of the
 * currency in the reference data) and, for a code it does not list, what the runtime (`Intl`) knows about the code.
 */

/** The decimals of each currency the platform lists, from the enabled countries (`GET /reference/countries`). */
export function currencyUnits(countries: readonly { currency: { code: string; minorUnits: number } }[] | undefined): Record<string, number> {
  const units: Record<string, number> = {};
  for (const country of countries ?? []) {
    const { code, minorUnits } = country.currency;
    if (Number.isInteger(minorUnits) && minorUnits >= 0 && minorUnits <= 6) units[code] = minorUnits;
  }
  return units;
}

/** How many minor-unit decimals a currency has: the platform's figure, else the runtime's, else 2. */
export function currencyDigits(currency: string, units?: Readonly<Record<string, number>>): number {
  const listed = units?.[currency];
  if (listed !== undefined) return listed;
  try {
    return new Intl.NumberFormat('en', { style: 'currency', currency }).resolvedOptions().maximumFractionDigits ?? 2;
  } catch {
    return 2;
  }
}

/** The amount in major units as plain text with exactly the currency's decimals, cut from the digits ("1250.50"): no rounding. */
export function minorToDecimalText(minor: number, currency: string, units?: Readonly<Record<string, number>>): string {
  const digits = currencyDigits(currency, units);
  const negative = minor < 0;
  const text = String(Math.abs(Math.trunc(minor))).padStart(digits + 1, '0');
  if (digits === 0) return `${negative ? '-' : ''}${text}`;
  return `${negative ? '-' : ''}${text.slice(0, text.length - digits)}.${text.slice(text.length - digits)}`;
}

/**
 * An amount in minor units as the person reads it, in the UI language ("ETB 1,250.00"). Hermes' `Intl` may lack a currency or a
 * locale: then the plain text and the code are shown, never a guessed symbol and never a different amount.
 */
export function formatMoney(minor: number, currency: string, locale: string, units?: Readonly<Record<string, number>>): string {
  const digits = currencyDigits(currency, units);
  const text = minorToDecimalText(minor, currency, units);
  try {
    return new Intl.NumberFormat(locale, { style: 'currency', currency, minimumFractionDigits: digits, maximumFractionDigits: digits }).format(Number(text));
  } catch {
    return `${text} ${currency}`;
  }
}
