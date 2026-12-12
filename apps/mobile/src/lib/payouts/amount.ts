/** Spaces, no-break spaces, narrow no-break spaces and apostrophes group digits in some languages; they carry no meaning here. */
const GROUPING = /[\s  ']/g;

/**
 * Parses what a person typed ("1,250.50", "1250,5", "1 250") into whole minor units, or null when it is not a non-negative amount
 * with no more decimals than the currency has (`digits`, from `currencyDigits`). A "." or "," is the decimal mark when it occurs
 * once and either the other kind also occurs (as the thousands mark) or at most `digits` figures follow it; otherwise it must group
 * thousands (exactly three figures follow it). The phone's decimal keyboard may show either mark, depending on the language.
 */
export function parseMoney(text: string, digits: number): number | null {
  const cleaned = text.replace(GROUPING, '');
  if (cleaned === '' || !/^[0-9.,]+$/.test(cleaned)) return null;
  const last = Math.max(cleaned.lastIndexOf('.'), cleaned.lastIndexOf(','));
  let whole = cleaned;
  let fraction = '';
  if (last >= 0) {
    const mark = cleaned[last]!;
    const other = mark === '.' ? ',' : '.';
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
  whole = whole.replace(/[.,]/g, '');
  if (whole === '' && fraction === '') return null;
  if (fraction.length > digits) return null;
  const minor = Number((whole || '0') + fraction.padEnd(digits, '0'));
  return Number.isSafeInteger(minor) ? minor : null;
}

/**
 * "1.250" or "1,250" for a currency with 1 or 2 decimals: one lone mark followed by exactly three figures reads as thousands in one
 * country and as a (too long) fraction in another. For money going to a bank it is refused, and the person is asked to write the
 * amount without a thousands mark ("1250.00").
 */
export function isAmbiguousAmount(text: string, digits: number): boolean {
  const cleaned = text.replace(GROUPING, '');
  if (digits === 0 || digits >= 3 || !/^[0-9]*[.,][0-9]{3}$/.test(cleaned)) return false;
  return (cleaned.match(/[.,]/g) ?? []).length === 1;
}
