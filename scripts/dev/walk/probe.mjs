// node probe.mjs <phone-or-last-digits> <path> [phone|desktop] [light|dark] [en|am] [--controls]
// Opens a page as that person, records it (out/shots, out/records.jsonl) and prints its text and issues.
import { person, look, controls, end, closeBrowser } from './lib.mjs';

const args = process.argv.slice(2).filter((a) => !a.startsWith('--'));
const [who, path, viewport = 'desktop', theme = 'light', locale = 'en'] = args;
const phone = /^\+?\d{9,}$/.test(who) ? who : `+2519111${20000 + Number(who)}`;
const p = await person(phone.startsWith('+') ? phone : `+${phone}`, { viewport, theme, locale });
const r = await look(p, path.replace(/^\/[a-z]{2}\//, ''), path);
console.log(`${r.url}  overflowX=${r.overflowX}  ${r.file}`);
console.log(r.text.slice(0, Number(process.env.TEXT ?? 2500)));
if (r.issues.length) console.log('ISSUES', JSON.stringify(r.issues, null, 1));
if (process.argv.includes('--controls')) console.log((await controls(p.page)).join('\n'));
await end(p);
await closeBrowser();
