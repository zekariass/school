// People and structure: year, grade, subjects, staff with their roles, the safeguarding lead, classes, students (class codes,
// some with an account of their own) and guardians (a family per guardian, one custody restriction, invitations in every state).
import { CLASSES, GUARDIANS, INVITEES, STAFF, STUDENTS, STUDENT_ACCOUNTS, STUDENT_PASSWORD, SUBJECTS, SCHOOL } from './cast.mjs';
import { applySchoolSettings } from './platform.mjs';

const tagOf = (slug) => [...slug].reduce((h, ch) => (h * 31 + ch.charCodeAt(0)) >>> 0, 7).toString(36).slice(0, 5);

export async function seedPeople(ctx) {
  const { c } = ctx;
  const P = ctx.platformPhone;
  const sid = ctx.sid;
  const as = (key) => ctx.phone(STAFF[key].n);
  ctx.as = as;
  ctx.staff = {};
  ctx.classes = {};
  ctx.students = {}; // 'Abel Tesfaye' -> { id, classId, className, ... }
  ctx.subjects = {};
  ctx.codes = {}; // 'Abel Tesfaye' -> text code (only on the run that issued it)

  ctx.area('Structure and staff');
  await ctx.step('academic year, grade 5, subjects', async () => {
    const year = new Date().getUTCFullYear();
    const years = await ctx.list(P, `/schools/${sid}/academic-years`);
    let ay = years.find((y) => y.current) ?? years[0];
    ay ??= await c.ok(P, 'POST', `/schools/${sid}/academic-years`, { name: `${year}/${year + 1}`, startsOn: `${year}-09-01`, endsOn: `${year + 1}-06-30`, status: 'ACTIVE', makeCurrent: true });
    ctx.year = ay;
    const grades = await ctx.list(P, `/schools/${sid}/grade-levels`);
    ctx.grade = grades.find((g) => g.code === 'G5') ?? (await c.ok(P, 'POST', `/schools/${sid}/grade-levels`, { name: 'Grade 5', code: 'G5' }));
    const subs = await ctx.list(P, `/schools/${sid}/subjects`);
    for (const s of SUBJECTS) {
      ctx.subjects[s.code] = subs.find((x) => x.code === s.code) ?? (await c.ok(P, 'POST', `/schools/${sid}/subjects`, s));
    }
  });

  await ctx.step('staff (administrator, finance, teachers, safeguarding lead)', async () => {
    const existing = await ctx.list(P, `/schools/${sid}/staff`);
    for (const [key, p] of Object.entries(STAFF)) {
      const name = `${p.given} ${p.family}`;
      let s = existing.find((x) => x.displayName === name);
      s ??= await c.ok(P, 'POST', `/schools/${sid}/staff`, {
        givenName: p.given, familyName: p.family, staffType: p.staffType, adminRole: p.adminRole, jobTitle: p.title, phone: as(key), country: ctx.country.code,
      });
      ctx.staff[key] = s;
      ctx.out.logins.push({ role: p.title, who: name, phone: as(key), where: key.startsWith('t') ? `/en/s/${SCHOOL.slug}` : `/en/s/${SCHOOL.slug}` });
    }
  });

  await ctx.step('finance roles (bursar, two finance managers) and the safeguarding lead', async () => {
    const roles = await c.ok(as('admin'), 'GET', `/schools/${sid}/fees/roles`);
    const has = (userId, role) => (roles ?? []).some((r) => r.userId === userId && r.role === role);
    for (const [key, role] of [['bursar', 'BURSAR'], ['fm1', 'FINANCE_MANAGER'], ['fm2', 'FINANCE_MANAGER']]) {
      if (!has(ctx.staff[key].userId, role)) await c.ok(as('admin'), 'POST', `/schools/${sid}/fees/roles`, { role, userId: ctx.staff[key].userId });
    }
    const leads = await c.ok(as('admin'), 'GET', `/schools/${sid}/safeguarding/leads`);
    if (!(Array.isArray(leads) ? leads : leads.items ?? []).some((l) => l.userId === ctx.staff.lead.userId)) {
      await c.ok(as('admin'), 'POST', `/schools/${sid}/safeguarding/leads`, { userId: ctx.staff.lead.userId });
    }
  });

  await applySchoolSettings(ctx);

  await ctx.step('classes 5A and 5B with their teachers', async () => {
    const existing = await ctx.list(as('admin'), `/schools/${sid}/classes`);
    const subjectIds = Object.values(ctx.subjects).map((s) => s.id);
    for (const cl of CLASSES) {
      let k = existing.find((x) => x.name === cl.name);
      const fresh = !k;
      k ??= await c.ok(as('admin'), 'POST', `/schools/${sid}/classes`, {
        name: cl.name, classType: 'HOMEROOM', academicYearId: ctx.year.id, gradeLevelId: ctx.grade.id, subjectIds, color: cl.color, icon: cl.icon,
      });
      ctx.classes[cl.name] = k;
      if (fresh) {
        await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${k.id}/teachers`, { teacherId: ctx.staff[cl.lead].userId, role: 'LEAD' });
        await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${k.id}/teachers`, { teacherId: ctx.staff.tmath.userId, role: 'SUBJECT_TEACHER', subjectId: ctx.subjects.MATH.id });
        await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${k.id}/teachers`, { teacherId: ctx.staff.tsci.userId, role: 'SUBJECT_TEACHER', subjectId: ctx.subjects.SCI.id });
        await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${k.id}/teachers`, { teacherId: ctx.staff.teng.userId, role: 'SUBJECT_TEACHER', subjectId: ctx.subjects.ENG.id });
      }
    }
  });

  ctx.area('Students and families');
  await ctx.step('students in both classes, class codes, own accounts for four', async () => {
    const tag = tagOf(SCHOOL.slug);
    const existing = await ctx.list(as('admin'), `/schools/${sid}/students`);
    for (const [className, list] of Object.entries(STUDENTS)) {
      const cls = ctx.classes[className];
      let i = 0;
      for (const [given, family] of list) {
        const name = `${given} ${family}`;
        let st = existing.find((x) => x.displayName === name);
        if (!st) {
          const born = 2015 + (i % 2);
          st = await c.ok(as('admin'), 'POST', `/schools/${sid}/students`, {
            givenName: given, familyName: family, classId: cls.id, dateOfBirth: `${born}-0${1 + (i % 9)}-1${i % 9}`,
            username: `${given}.${family}.${className}.${tag}`.toLowerCase(),
          });
        }
        ctx.students[name] = { ...st, className, classId: cls.id };
        i++;
      }
    }
    // own accounts (user name + password); setting a password again is harmless
    for (const name of STUDENT_ACCOUNTS) {
      const st = ctx.students[name];
      const r = await c.call(as('admin'), 'POST', `/schools/${sid}/students/${st.id}/password`, { password: STUDENT_PASSWORD });
      if (r.status >= 300 && r.status !== 409) throw new Error(`password ${name}: ${r.status} ${JSON.stringify(r.body).slice(0, 200)}`);
      ctx.out.logins.push({ role: 'Student (own account)', who: name, phone: `user name ${st.username}`, where: `/en/sign-in (password ${STUDENT_PASSWORD})` });
    }
  });

  await ctx.step('student class codes', async () => {
    const known = ctx.cache.get(sid, 'classCodes') ?? {};
    const reissue = process.env.SEED_DEMO_REISSUE_CODES === 'yes';
    for (const className of Object.keys(STUDENTS)) {
      const cls = ctx.classes[className];
      // Issuing replaces a student's previous code and the API shows a code once, so only students without a live code (or
      // whose code this machine no longer knows, with SEED_DEMO_REISSUE_CODES=yes) get one.
      const need = [];
      for (const [given, family] of STUDENTS[className]) {
        const name = `${given} ${family}`;
        const st = ctx.students[name];
        const live = await c.ok(as('admin'), 'GET', `/schools/${sid}/students/${st.id}/login-codes`);
        const hasLive = (Array.isArray(live) ? live : live.items ?? []).length > 0;
        if (!hasLive || (reissue && !known[name])) need.push(st.id);
      }
      if (need.length) {
        const issued = await c.ok(as('admin'), 'POST', `/schools/${sid}/classes/${cls.id}/login-codes`, { studentIds: need, type: 'TEXT' });
        for (const row of issued) known[row.displayName] = row.textCode;
      }
    }
    ctx.cache.set(sid, 'classCodes', known);
    for (const [className, list] of Object.entries(STUDENTS)) {
      for (const [given, family] of list) {
        const name = `${given} ${family}`;
        if (known[name]) {
          ctx.codes[name] = known[name];
          ctx.out.classCodes.push({ className, name, code: known[name] });
        }
      }
    }
  });

  await ctx.step('guardians (two children each, one custody restriction)', async () => {
    for (const [key, g] of Object.entries(GUARDIANS)) {
      for (const childName of g.children) {
        const st = ctx.students[childName];
        const links = await c.ok(as('admin'), 'GET', `/schools/${sid}/students/${st.id}/guardians`);
        const list = Array.isArray(links) ? links : links.items ?? [];
        let link = list.find((l) => l.guardianName === g.name);
        link ??= await c.ok(as('admin'), 'POST', `/schools/${sid}/students/${st.id}/guardians`, { name: g.name, phone: ctx.phone(g.n), country: ctx.country.code, relationshipType: g.rel });
        if (g.restricted && !link.custodyRestricted) {
          link = await c.ok(as('admin'), 'PATCH', `/schools/${sid}/guardian-links/${link.id}`, {
            custodyRestricted: true, restrictionNote: 'Court order on file: this adult may not collect or receive information about the child. Demo note.',
          });
        }
        (ctx.links ??= {})[`${key}:${childName}`] = link;
      }
      ctx.out.logins.push({ role: g.label ?? 'Guardian', who: g.name, phone: ctx.phone(g.n), where: `/en/family  (${g.children.join(', ')})` });
    }
  });
}
