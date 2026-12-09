// The people of the demo school. Every name and number is invented: the phone numbers are in the local test range
// (+251 9111 2xxxx, the range of the other development seeds, never routed anywhere; the one-time codes only appear in the API log). The repository is public.

export const SCHOOL = {
  name: 'Sunrise Demo Academy',
  shortName: 'Sunrise',
  slug: process.env.SEED_DEMO_SLUG ?? 'sunrise-demo',
};

/** Phone of a demo person: the platform's default country code, 9111, then five digits starting at 20001. */
export const phoneOf = (dial, n) => `${dial}9111${String(20000 + n)}`;

/** Staff. `n` is the last digits of the phone number. */
export const STAFF = {
  admin: { n: 1, given: 'Selam', family: 'Alemu', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_ADMIN', title: 'School administrator' },
  admin2: { n: 11, given: 'Tewodros', family: 'Mekonnen', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_ADMIN', title: 'Deputy school administrator (second signature)' },
  fm1: { n: 2, given: 'Tsion', family: 'Gebre', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_STAFF', title: 'Finance manager' },
  fm2: { n: 3, given: 'Henok', family: 'Worku', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_STAFF', title: 'Finance manager (second person)' },
  bursar: { n: 4, given: 'Bruktawit', family: 'Kassa', staffType: 'SUPPORT_STAFF', adminRole: undefined, title: 'Bursar' },
  lead: { n: 5, given: 'Lidya', family: 'Haile', staffType: 'ADMINISTRATOR', adminRole: 'SCHOOL_STAFF', title: 'Safeguarding lead' },
  t5a: { n: 6, given: 'Marta', family: 'Lemma', staffType: 'TEACHER', title: 'Class 5A lead teacher' },
  t5b: { n: 7, given: 'Yared', family: 'Negash', staffType: 'TEACHER', title: 'Class 5B lead teacher' },
  tmath: { n: 8, given: 'Rahel', family: 'Abebe', staffType: 'TEACHER', title: 'Mathematics teacher' },
  tsci: { n: 9, given: 'Kidus', family: 'Tilahun', staffType: 'TEACHER', title: 'Science teacher' },
  teng: { n: 10, given: 'Hiwot', family: 'Bayu', staffType: 'TEACHER', title: 'English teacher' },
};

export const SUBJECTS = [
  { name: 'Mathematics', code: 'MATH', color: '#2563eb' },
  { name: 'English', code: 'ENG', color: '#16a34a' },
  { name: 'Environmental Science', code: 'SCI', color: '#f59e0b' },
  { name: 'Amharic', code: 'AMH', color: '#db2777' },
];

export const CLASSES = [
  { name: '5A', color: '#7c3aed', icon: '📚', lead: 't5a' },
  { name: '5B', color: '#0ea5e9', icon: '🚀', lead: 't5b' },
];

/** Students per class (given name, family name). Index 0.. are referred to by the families below. */
export const STUDENTS = {
  '5A': [
    ['Abel', 'Tesfaye'], ['Beza', 'Bekele'], ['Chala', 'Girma'], ['Dawit', 'Haile'], ['Eden', 'Desta'], ['Fikru', 'Mulugeta'],
    ['Genet', 'Wolde'], ['Hana', 'Alemu'], ['Ilham', 'Yusuf'], ['Jemal', 'Ahmed'], ['Kalkidan', 'Tadesse'], ['Liya', 'Wolde'],
  ],
  '5B': [
    ['Mekdes', 'Alemu'], ['Nahom', 'Tesfaye'], ['Rediet', 'Haile'], ['Samson', 'Bekele'], ['Tigist', 'Desta'], ['Yonas', 'Girma'],
    ['Zelalem', 'Wolde'], ['Aster', 'Mulugeta'], ['Biruk', 'Tadesse'], ['Selamawit', 'Ahmed'], ['Hiwot', 'Yusuf'], ['Liya', 'Mulugeta'],
  ],
};

/** Students who also have their own account (a user name and a password), see `password` below. */
export const STUDENT_ACCOUNTS = ['Abel Tesfaye', 'Beza Bekele', 'Samson Bekele', 'Mekdes Alemu'];
export const STUDENT_PASSWORD = 'Marigold-Sunrise-47';

/**
 * Guardians (each with two children, one in each class). `n` is the phone number. `restricted` marks a custody-restricted
 * link (the school keeps the note; the adult sees and gets nothing).
 */
export const GUARDIANS = {
  g1: { n: 21, name: 'Almaz Tesfaye', rel: 'MOTHER', children: ['Abel Tesfaye', 'Nahom Tesfaye'] },
  g2: { n: 22, name: 'Bekele Girma', rel: 'FATHER', children: ['Beza Bekele', 'Samson Bekele'] },
  // Two children with the same given name and different family names
  g3: { n: 23, name: 'Mulu Wolde', rel: 'MOTHER', label: 'Guardian (two children, same given name)', children: ['Liya Wolde', 'Liya Mulugeta'] },
  g4: { n: 24, name: 'Haile Desta', rel: 'FATHER', children: ['Dawit Haile', 'Rediet Haile'] },
  g5: { n: 25, name: 'Fatuma Yusuf', rel: 'MOTHER', children: ['Ilham Yusuf', 'Hiwot Yusuf'] },
  // A family with a custody restriction: the mother is the active guardian, the father's link is restricted
  g6: { n: 26, name: 'Selamawit Tadesse', rel: 'MOTHER', label: 'Guardian (other parent is restricted)', children: ['Kalkidan Tadesse', 'Biruk Tadesse'] },
  g6b: { n: 27, name: 'Tadesse Lemma', rel: 'FATHER', children: ['Kalkidan Tadesse', 'Biruk Tadesse'], restricted: true, label: 'Guardian (custody-restricted link)' },
  g7: { n: 28, name: 'Ahmed Jemal', rel: 'FATHER', children: ['Jemal Ahmed', 'Selamawit Ahmed'] },
  g8: { n: 29, name: 'Meseret Alemu', rel: 'MOTHER', label: 'Guardian (also a verified, listed tutor)', children: ['Hana Alemu', 'Mekdes Alemu'] },
};

/** Adults whose invitation is in another state. */
export const INVITEES = {
  sent: { n: 31, name: 'Girma Haile', rel: 'FATHER', child: 'Chala Girma' },
  revoked: { n: 32, name: 'Desta Bekele', rel: 'FATHER', child: 'Eden Desta' },
  accepted: { n: 33, name: 'Mulugeta Fikre', rel: 'FATHER', child: 'Fikru Mulugeta' },
  rejected: { n: 34, name: 'Wolde Genet', rel: 'OTHER', child: 'Genet Wolde' },
};

export const TUTOR = { n: 41, name: 'Dagim Tilahun' };
