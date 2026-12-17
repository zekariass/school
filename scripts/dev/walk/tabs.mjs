// The tutor hub's tabs, one screenshot each. node tabs.mjs <n> [variants]
import { person, look, end, closeBrowser, controls } from './lib.mjs';
const n = Number(process.argv[2] ?? 41);
const variants = (process.argv[3] ?? 'phone-light-en,desktop-light-en').split(',').map((v) => v.split('-'));
const TABS = ['Services', 'Group classes', 'Lessons', 'Reviews', 'Home requests', 'Wallet', 'Qualifications', 'Verification', 'Listing'];
for (const [viewport, theme, locale] of variants) {
  const p = await person(`+2519111${20000 + n}`, { viewport, theme, locale });
  await look(p, 'hub', `/${locale}/tutor`);
  for (const tab of TABS) {
    const btn = p.page.getByRole('tab', { name: tab, exact: true });
    if (!(await btn.count())) { console.log('no tab', tab); continue; }
    await btn.click();
    const r = await look(p, `hub-${tab}`, null);
    console.log(`${viewport}-${theme}-${locale} ${tab} ${r.overflowX ? 'OVERFLOW ' : ''}${r.issues.length ? JSON.stringify(r.issues.map((i) => i.text)) : ''}`);
    if (process.env.TEXT) console.log(r.text.slice(0, Number(process.env.TEXT)));
  }
  await end(p);
}
await closeBrowser();
