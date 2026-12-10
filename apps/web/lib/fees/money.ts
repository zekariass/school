/**
 * Money in the fee screens. The API sends and takes whole minor units (`bigint`: cents, santim, ...) together with the
 * ISO 4217 code of the school's currency. Nothing here names a currency: the code always comes from the API (or from the
 * school's country), and the number of decimals from the code itself (`Intl`).
 */

/** How many minor-unit decimals a currency has (2 for most, 0 for e.g. JPY, 3 for e.g. KWD). */
export function currencyDigits(currency: string): number {
  try {
    return new Intl.NumberFormat("en", { style: "currency", currency }).resolvedOptions().maximumFractionDigits ?? 2;
  } catch {
    return 2;
  }
}

/** An amount in minor units as the person reads it: "ETB 1,250.00" in the viewer's language and number format. */
export function formatMoney(minor: number, currency: string, locale: string, digits: number = currencyDigits(currency)): string {
  const major = minor / 10 ** digits;
  try {
    return new Intl.NumberFormat(locale, { style: "currency", currency, minimumFractionDigits: digits, maximumFractionDigits: digits }).format(major);
  } catch {
    return `${major.toFixed(digits)} ${currency}`;
  }
}

/** The input value for an amount in minor units: "1250.50" (a dot, no grouping), for a text field the person edits. */
export function minorToInput(minor: number, currency: string, digits: number = currencyDigits(currency)): string {
  if (digits === 0) return String(minor);
  const negative = minor < 0;
  const text = String(Math.abs(minor)).padStart(digits + 1, "0");
  const whole = text.slice(0, text.length - digits);
  const fraction = text.slice(text.length - digits);
  return `${negative ? "-" : ""}${whole}.${fraction}`;
}

/** Spaces, no-break spaces, narrow no-break spaces and apostrophes group digits in some languages; they carry no meaning here. */
const GROUPING = /[\s  ']/g;

/**
 * Parses what a person typed ("1,250.50", "1250,5", "1 250") into whole minor units, or null when it is not a
 * non-negative amount with no more decimals than the currency has (`digits`: the currency's decimals from the API's reference data
 * when the screen has them, else from the code). A "." or "," is the decimal mark when it occurs once and
 * either the other kind also occurs (as the thousands mark) or at most `digits` figures follow it; otherwise it must group
 * thousands (exactly three figures follow it).
 */
export function parseMoney(text: string, currency: string, digits: number = currencyDigits(currency)): number | null {
  const cleaned = text.replace(GROUPING, "");
  if (cleaned === "" || !/^[0-9.,]+$/.test(cleaned)) return null;
  const last = Math.max(cleaned.lastIndexOf("."), cleaned.lastIndexOf(","));
  let whole = cleaned;
  let fraction = "";
  if (last >= 0) {
    const mark = cleaned[last]!;
    const other = mark === "." ? "," : ".";
    const after = cleaned.slice(last + 1);
    const once = cleaned.split(mark).length - 1 === 1;
    const decimal = once && digits > 0 && (cleaned.includes(other) || after.length <= digits);
    if (decimal) {
      whole = cleaned.slice(0, last);
      fraction = after;
    } else if (after.length !== 3) {
      // Neither a decimal mark nor a clean thousands group ("1,2345").
      return null;
    }
  }
  whole = whole.replace(/[.,]/g, "");
  if (whole === "" && fraction === "") return null;
  if (fraction.length > digits) return null;
  const minor = Number((whole || "0") + fraction.padEnd(digits, "0"));
  return Number.isSafeInteger(minor) ? minor : null;
}

/** Percent as typed ("12.5") into basis points (1250), or null when it is not between 0 and 100 with two decimals at most. */
export function percentToBps(text: string): number | null {
  const cleaned = text.trim().replace(",", ".");
  if (!/^[0-9]+(\.[0-9]{1,2})?$/.test(cleaned)) return null;
  const [whole, fraction = ""] = cleaned.split(".");
  const bps = Number(whole) * 100 + Number(fraction.padEnd(2, "0"));
  return bps <= 10_000 ? bps : null;
}

/** Basis points as the input value of a percent field: 1250 gives "12.5", 3333 gives "33.33", 10000 gives "100". */
export function bpsToPercent(bps: number): string {
  const whole = Math.floor(bps / 100);
  const fraction = String(bps % 100).padStart(2, "0").replace(/0+$/, "");
  return fraction ? `${whole}.${fraction}` : String(whole);
}

/** A share in basis points as text for the viewer: 2500 gives "25%". */
export function formatPercent(bps: number, locale: string): string {
  return new Intl.NumberFormat(locale, { style: "percent", maximumFractionDigits: 2 }).format(bps / 10_000);
}
