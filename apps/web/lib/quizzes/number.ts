/**
 * A number as a person types it (a comma or a point, an optional minus), within what the API keeps and what a JavaScript number
 * carries exactly. `null` for anything else. Pure.
 */
export function parseDecimal(text: string, maxDecimals: number): number | null {
  const raw = text.trim().replace(",", ".");
  const match = /^-?(\d{1,12})(?:\.(\d*))?$/.exec(raw);
  if (!match) return null;
  const decimals = (match[2] ?? "").replace(/0+$/, "");
  const whole = (match[1] ?? "").replace(/^0+/, "");
  if (decimals.length > maxDecimals || whole.length + decimals.length > 15) return null;
  const value = Number(raw);
  return Number.isFinite(value) ? value : null;
}

/** A number as an input shows it. */
export const numberText = (value: number | null | undefined): string => (value === null || value === undefined ? "" : String(value));
