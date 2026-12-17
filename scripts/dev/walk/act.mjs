// A tiny step language for clicking through a flow as one person.
// node act.mjs <phone|n> <phone|desktop> <light|dark> <en|am> step...
// steps: go:/path  click:Name  tab:Name  fill:Label=value  check:Label  pick:Label=Option  shot:name  text[:n]  wait:ms  expect:regex  controls
import { person, look, controls, end, closeBrowser, APP } from './lib.mjs';

const [who, viewport, theme, locale, ...steps] = process.argv.slice(2);
const phone = who === '1' ? '+251900000001' : who.startsWith('+') ? who : `+2519111${20000 + Number(who)}`;
const p = await person(phone, { viewport, theme, locale });
const { page } = p;
const fail = [];
const rx = (s) => (s.startsWith('=') ? new RegExp(`^${s.slice(1).replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`, 'i') : new RegExp(s.replace(/[.*+?^${}()|[\]\\]/g, '\\$&'), 'i'));
for (const step of steps) {
  const i = step.indexOf(':');
  const cmd = i < 0 ? step : step.slice(0, i);
  const arg = i < 0 ? '' : step.slice(i + 1);
  try {
    if (cmd === 'go') await look(p, `go-${arg}`, arg.replace(/^\/(en|am)\//, `/${locale}/`));
    else if (cmd === 'click') {
      const sc = (await page.getByRole('dialog').count()) ? page.getByRole('dialog') : page;
      const target = sc.getByRole('button', { name: rx(arg) }).or(sc.getByRole('link', { name: rx(arg) })).or(sc.getByRole('tab', { name: rx(arg) })).or(sc.getByRole('radio', { name: rx(arg) })).first();
      await target.click({ timeout: 8000 });
      await page.waitForTimeout(900);
    } else if (cmd === 'tab') {
      await page.getByRole('tab', { name: arg, exact: true }).click({ timeout: 8000 });
      await page.waitForTimeout(900);
    } else if (cmd === 'fill') {
      const [label, ...v] = arg.split('=');
      await page.getByLabel(rx(label)).first().fill(v.join('='), { timeout: 8000 });
    } else if (cmd === 'sel') {
      const m = arg.match(/^(.*)@(\d+)=(.*)$/);
      await page.locator(m[1]).nth(Number(m[2])).fill(m[3], { timeout: 8000 });
    } else if (cmd === 'star') await page.locator(`label:has(input[type=radio][value="${arg}"])`).first().click({ timeout: 8000 });
    else if (cmd === 'ta') await page.locator('textarea').first().fill(arg, { timeout: 8000 });
    else if (cmd === 'check') await page.getByLabel(rx(arg)).first().check({ timeout: 8000 });
    else if (cmd === 'pick') {
      const [label, option] = arg.split('=');
      await page.getByLabel(rx(label)).first().click({ timeout: 8000 });
      await page.getByRole('option', { name: rx(option) }).first().click({ timeout: 8000 });
    } else if (cmd === 'shot') {
      const r = await look(p, arg, null);
      console.log(`[shot ${arg}] ${r.url}${r.overflowX ? ' OVERFLOW' : ''}${r.issues.length ? ' ISSUES ' + JSON.stringify(r.issues.map((x) => x.text)) : ''}`);
    } else if (cmd === 'text') {
      console.log((await page.locator('main, [role=dialog]').last().innerText()).replace(/\n{2,}/g, '\n').slice(0, Number(arg || 1200)));
    } else if (cmd === 'dialog') {
      console.log('DIALOG:', (await page.getByRole('dialog').innerText().catch(() => '(none)')).replace(/\n{2,}/g, '\n').slice(0, Number(arg || 800)));
    } else if (cmd === 'wait') await page.waitForTimeout(Number(arg));
    else if (cmd === 'expect') {
      const t = await page.locator('body').innerText();
      console.log(`[expect ${arg}] ${new RegExp(arg, 'i').test(t) ? 'yes' : 'NO'}`);
    } else if (cmd === 'controls') console.log((await controls(page, arg || 'main')).join('\n'));
    else console.log('unknown step', step);
  } catch (e) {
    fail.push(step);
    console.log(`STEP FAILED ${step}: ${String(e.message).split('\n')[0]}`);
    await look(p, `failed-${cmd}`, null).catch(() => {});
    break;
  }
}
const left = p.issues.splice(0);
const uniq = [...new Set(left.filter((x) => !/ERR_ABORTED/.test(x.text)).map((x) => x.text))].slice(0, 6);
if (uniq.length) console.log('ISSUES', JSON.stringify(uniq));
await end(p);
await closeBrowser();
