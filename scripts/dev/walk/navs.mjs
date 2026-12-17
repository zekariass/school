// node navs.mjs <n> <path>  -> every main-frame navigation during 10 s (finds a reload or redirect loop)
import { person, end, closeBrowser, APP } from './lib.mjs';
const [n, path] = process.argv.slice(2);
const p = await person(`+2519111${20000 + Number(n)}`, {});
const urls = [];
p.page.on('framenavigated', (f) => { if (f === p.page.mainFrame()) urls.push(f.url().replace(APP, '')); });
p.page.on('console', (m) => { if (m.type() === 'error') console.log('console:', m.text().slice(0, 300)); });
p.page.on('pageerror', (e) => console.log('pageerror:', String(e.stack ?? e.message).slice(0, 1500)));
await p.page.goto(`${APP}${path}`, { waitUntil: 'commit' }).catch((e) => console.log('goto', e.message.slice(0, 100)));
await p.page.waitForTimeout(10000);
console.log(urls.length, 'navigations', [...new Set(urls)].join(' | '));
await end(p);
await closeBrowser();
