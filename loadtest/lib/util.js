import exec from 'k6/execution';

const HEX = '0123456789abcdef';

/** A random version-4 UUID (k6 has no built-in one and the scripts must not import from the network). */
export function uuid() {
  let s = '';
  for (let i = 0; i < 36; i++) {
    if (i === 8 || i === 13 || i === 18 || i === 23) s += '-';
    else if (i === 14) s += '4';
    else if (i === 19) s += HEX[8 + Math.floor(Math.random() * 4)];
    else s += HEX[Math.floor(Math.random() * 16)];
  }
  return s;
}

export function pick(list) {
  return list[Math.floor(Math.random() * list.length)];
}

/** A stable element for this virtual user, so that it keeps one identity for the whole run. */
export function pickForVu(list, salt = 0) {
  return list[(exec.vu.idInTest + salt) % list.length];
}

/** A client address for this virtual user in 10.0.0.0/8, used only with the API's forwarded-address secret. */
export function clientIp() {
  const id = exec.vu.idInTest;
  return `10.${(id >> 16) & 255}.${(id >> 8) & 255}.${id & 255}`;
}

/** The calendar date `offsetDays` before today in the given IANA zone's wall clock, as YYYY-MM-DD. */
export function dateIn(timeZone, offsetDays = 0) {
  // k6 (Go, goja) has Intl.DateTimeFormat support for the formatToParts path in recent releases; fall back to UTC.
  const at = new Date(Date.now() - offsetDays * 86400000);
  try {
    const parts = new Intl.DateTimeFormat('en-CA', { timeZone, year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(at);
    const get = (t) => parts.find((p) => p.type === t).value;
    return `${get('year')}-${get('month')}-${get('day')}`;
  } catch (e) {
    return at.toISOString().slice(0, 10);
  }
}

/** A deterministic 0..1 value from a string (so a status pattern repeats between runs of the same class). */
export function hash01(text) {
  let h = 2166136261;
  for (let i = 0; i < text.length; i++) {
    h ^= text.charCodeAt(i);
    h = Math.imul(h, 16777619);
  }
  return ((h >>> 0) % 10000) / 10000;
}
