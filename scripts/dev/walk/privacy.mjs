// Privacy probe: after visiting the family and tutor pages, is anything of a child or an address in browser storage, a URL or the title?
import { person, look, end, closeBrowser } from './lib.mjs';
const checks = [
  [21, ['/en/tutoring/lessons', '/en/tutoring/children', '/en/tutoring/home-requests']],
  [25, ['/en/tutoring/home-requests/01a26b55-ff69-7a26-9458-ddbd140ecb66', '/en/tutoring/group-enrolments']],
  [41, ['/en/tutor/home-requests/01a26b55-ff69-7a26-9458-ddbd140ecb66', '/en/tutor/lessons', '/en/tutor/reviews']],
];
const needles = ['Abel', 'Lulit', 'Ilham', 'Kazanchis', 'pharmacy', 'Fractions', 'Dagim', 'Tinsae', 'LSN-', 'Beza', 'Dawit', 'Liya'];
for (const [n, paths] of checks) {
  const p = await person(`+2519111${20000 + n}`, {});
  for (const path of paths) {
    await look(p, 'privacy', path);
    const title = await p.page.title();
    const url = p.page.url();
    const store = await p.page.evaluate(() => JSON.stringify({ l: { ...localStorage }, s: { ...sessionStorage } }));
    const hits = needles.filter((w) => store.includes(w) || title.includes(w) || decodeURIComponent(url).includes(w));
    console.log(`${n} ${path.replace(/[0-9a-f-]{36}/, '<id>')} title="${title}" storageKeys=${store.length} hits=${JSON.stringify(hits)}`);
  }
  const cookies = (await p.ctx.cookies()).map((c) => `${c.name}${c.httpOnly ? '(httpOnly)' : ''}`);
  console.log(`   cookies: ${cookies.join(', ')}`);
  await end(p);
}
await closeBrowser();
