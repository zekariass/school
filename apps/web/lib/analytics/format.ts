/** Number formatting for the release-gate tables (the person's language; no derived figures, only presentation). */

export function formatCount(value: number, locale: string): string {
  return new Intl.NumberFormat(locale, { maximumFractionDigits: 0 }).format(value);
}

/** A ratio the API computed (0 to 1) as a percentage; one decimal below 10 %, none above, so 0.034 reads "3.4%". */
export function formatRatio(value: number, locale: string): string {
  const percent = value * 100;
  return new Intl.NumberFormat(locale, {
    style: "percent",
    minimumFractionDigits: 0,
    maximumFractionDigits: Math.abs(percent) < 10 ? 1 : 0,
  }).format(value);
}

function unit(value: number, name: "second" | "minute" | "hour", locale: string): string {
  return new Intl.NumberFormat(locale, { style: "unit", unit: name, unitDisplay: "narrow", maximumFractionDigits: 0 }).format(value);
}

/** Seconds as "45 s", "3 min 5 s" or "1 h 2 min" in the person's language; a missing value is an en dash. */
export function formatSeconds(seconds: number | null | undefined, locale: string): string {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) return "–";
  const total = Math.round(seconds);
  if (total < 60) return unit(total, "second", locale);
  const minutes = Math.floor(total / 60);
  if (minutes < 60) {
    const rest = total % 60;
    return rest === 0 ? unit(minutes, "minute", locale) : `${unit(minutes, "minute", locale)} ${unit(rest, "second", locale)}`;
  }
  const hours = Math.floor(minutes / 60);
  const restMinutes = minutes % 60;
  return restMinutes === 0 ? unit(hours, "hour", locale) : `${unit(hours, "hour", locale)} ${unit(restMinutes, "minute", locale)}`;
}
