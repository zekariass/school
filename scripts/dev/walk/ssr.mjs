// node ssr.mjs <n> <path> -> the server's HTML for the page as that person: where does server rendering give up?
import { person, end, closeBrowser, APP } from './lib.mjs';
const [n, path] = process.argv.slice(2);
const p = await person(`+2519111${20000 + Number(n)}`, {});
const r = await p.page.request.get(`${APP}${path}`);
const html = await r.text();
console.log(r.status(), html.length);
for (const m of html.matchAll(/(\$RX\([^)]*\)|"digest":"[^"]*"|data-dgst="[^"]*"|data-msg="[^"]*"|data-stck="[^"]{0,600})/g)) console.log(m[0].slice(0, 700));
await end(p);
await closeBrowser();
