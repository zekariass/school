// The table printed at the end of a run.
import { SCHOOL } from './cast.mjs';

const pad = (s, n) => String(s).padEnd(n);

export function printSummary(ctx, ms) {
  const { out } = ctx;
  if (ctx.sid) console.log(`\nDemo school "${SCHOOL.name}" (${ctx.sid}) ${out.created ? 'created' : 'already existed; missing parts were added'} in ${(ms / 1000).toFixed(0)} s.`);
  if (ctx.second?.sid) console.log(`Second school "${ctx.second.school.name}" (${ctx.second.sid}): /en/s/${ctx.second.school.slug}.`);
  console.log(`Web: /en/s/${SCHOOL.slug} (school), /en/family (guardians), /en/platform (platform console).`);
  console.log('\nSign-in: enter the phone number; the one-time code is printed in the API log as a "console SMS" line (no SMS is sent).');
  const rows = out.logins.filter((r, i, a) => a.findIndex((x) => x.phone === r.phone) === i);
  const w = [Math.max(...rows.map((r) => r.role.length)) + 2, Math.max(...rows.map((r) => r.who.length)) + 2, Math.max(...rows.map((r) => r.phone.length)) + 2];
  console.log(`\n${pad('Role', w[0])}${pad('Name', w[1])}${pad('Phone / user', w[2])}Where`);
  for (const r of rows) console.log(`${pad(r.role, w[0])}${pad(r.who, w[1])}${pad(r.phone, w[2])}${r.where}`);
  if (out.classCodes.length) {
    console.log('\nStudent class codes (shown once; /en/student-code or "I am a student" on the phone):');
    for (const r of out.classCodes) console.log(`  ${pad(r.className, 4)}${pad(r.name, 24)}${r.code}`);
  } else {
    console.log('\nStudent class codes are not known on this machine (the API shows a code once). SEED_DEMO_REISSUE_CODES=yes issues new ones.');
  }
  if (out.notes.length) {
    console.log('\nNotes:');
    for (const n of out.notes) console.log(`  - ${n}`);
  }
  if (out.skipped.length) {
    console.log(`\nNot seeded (${out.skipped.length}):`);
    for (const s of out.skipped) console.log(`  - ${s.name}: ${s.reason.slice(0, 260)}`);
  }
}
