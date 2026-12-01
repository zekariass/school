import { SharedArray } from 'k6/data';

// The fixture is the JSON written by seed/seed.sh (--out). It holds ids, e-mails and the throw-away password of the seeded tenant;
// it lives outside the repository. Parsed once and shared by every virtual user.
if (!__ENV.FIXTURE) {
  throw new Error('FIXTURE must be the absolute path of the file written by loadtest/seed/seed.sh');
}

const whole = new SharedArray('fixture', function () {
  return [JSON.parse(open(__ENV.FIXTURE))];
});

export const fixture = whole[0];
export const password = fixture.password;

/** Every exported class: { schoolId, schoolSlug, id, leadEmail, leadUserId, studentIds }. */
export const classes = new SharedArray('classes', function () {
  const out = [];
  for (const s of whole[0].schools) {
    for (const c of s.classes) {
      out.push({ schoolId: s.id, schoolSlug: s.slug, id: c.id, leadEmail: c.leadEmail, leadUserId: c.leadUserId, studentIds: c.studentIds });
    }
  }
  return out;
});

/** Every exported guardian: { email, studentId, schoolId, classId }. */
export const guardians = new SharedArray('guardians', function () {
  const out = [];
  for (const s of whole[0].schools) {
    for (const c of s.classes) {
      for (const g of c.guardians || []) {
        out.push({ email: g.email, studentId: g.studentId, schoolId: s.id, classId: c.id });
      }
    }
  }
  return out;
});

export const schools = new SharedArray('schools', function () {
  return whole[0].schools.map((s) => ({ id: s.id, slug: s.slug, adminEmail: s.adminEmail }));
});
