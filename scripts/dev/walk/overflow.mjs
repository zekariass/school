// node overflow.mjs <phone> <path> [phone|desktop]  -> the elements that reach past the viewport's right edge
import { person, look, end, closeBrowser, APP } from './lib.mjs';
const [who, path, viewport = 'phone'] = process.argv.slice(2);
const p = await person(who.startsWith('+') ? who : `+2519111${20000 + Number(who)}`, { viewport });
await look(p, 'overflow-probe', path);
const bad = await p.page.evaluate(() => {
  const w = document.documentElement.clientWidth;
  return [...document.querySelectorAll('body *')].filter((e) => e.getBoundingClientRect().right > w + 1 && getComputedStyle(e).position !== 'fixed').slice(0, 12).map((e) => `${e.tagName.toLowerCase()}.${String(e.className).slice(0, 80)} right=${Math.round(e.getBoundingClientRect().right)} w=${w} text=${(e.innerText ?? '').slice(0, 40).replace(/\n/g, ' ')}`);
});
console.log(bad.join('\n'));
await end(p);
await closeBrowser();
