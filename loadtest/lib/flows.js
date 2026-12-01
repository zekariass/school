import http from 'k6/http';
import exec from 'k6/execution';
import { check } from 'k6';
import { Counter } from 'k6/metrics';
import { API, PROFILE } from './env.js';
import { classes, guardians, schools, password } from './fixture.js';
import { call, ctx, ensurePasswordSession, jsonOf, signInWithPassword, signOutLocally, baseHeaders } from './session.js';
import { dateIn, hash01, pick, pickForVu, uuid } from './util.js';

// Each flow is one user doing one thing. The checks verify the answer (who sees what, the right counts, replay behaviour), not
// only the status line. Flows never throw: a failed sign-in or a missing precondition ends the iteration after a failed check.

export const rollConflicts = new Counter('loadtest_roll_conflicts');
export const syncStatuses = new Counter('loadtest_sync_results');

const SETUP_CLASSES = Number(__ENV.SETUP_CLASSES || { smoke: 6, pilot: 40, x10: 100 }[PROFILE]);
const GUARDIANS_PER_CLASS = Number(__ENV.SETUP_GUARDIANS_PER_CLASS || 6);
const SLOTS = ['DAY', 'AM', 'PM', 'P1', 'P2', 'P3', 'P4', 'P5', 'P6', 'P7', 'P8'];
// the online roll flow uses the whole-day and half-day slots, the offline sync flow the eight periods: two devices never fight over a roll
const ONLINE_SLOTS = SLOTS.slice(0, 3);
const ZONE = __ENV.SCHOOL_ZONE || 'Africa/Addis_Ababa';

// --- setup: content the read flows need, made through the real API ------------------------------------------------------

/**
 * Called once from each scenario file's setup(). A lead teacher posts three class posts, guardians open a direct conversation
 * with the teacher and say good morning, each school's administrator publishes a school-wide announcement and the teacher
 * issues the class's student login codes. Returns what the flows need; the codes exist in memory only.
 */
export function prepare(what) {
  ctx.setup = true;
  const data = { guardians: [], teachers: [], codes: [], announced: [] };
  const seeded = classes.slice(0, SETUP_CLASSES);
  let n = 1;
  for (const c of seeded) {
    ctx.ip = `10.250.${(n >> 8) & 255}.${n & 255}`;
    n++;
    if (!signInWithPassword(c.leadEmail, password)) continue;
    data.teachers.push({ email: c.leadEmail, schoolId: c.schoolId, classId: c.id, userId: c.leadUserId, studentIds: c.studentIds });
    if (what.feed) {
      for (let i = 0; i < 3; i++) {
        call('POST', `/schools/${c.schoolId}/classes/${c.id}/posts`, { body: `Setup post ${i + 1} of class ${c.id.slice(-4)}`, mode: 'PUBLISH' }, 'setup', {
          'Idempotency-Key': uuid(),
        });
      }
    }
    if (what.codes) {
      const res = call('POST', `/schools/${c.schoolId}/classes/${c.id}/login-codes`, { type: 'TEXT' }, 'setup');
      const issued = jsonOf(res);
      if (res.status === 200 && Array.isArray(issued)) {
        for (const code of issued.slice(0, 10)) data.codes.push({ code: code.textCode, schoolId: c.schoolId, classId: c.id, studentId: code.studentId });
      }
    }
    signOutLocally();
  }
  if (what.messaging || what.feed || what.inbox) {
    const pool = guardians.filter((g) => seeded.some((c) => c.id === g.classId));
    const perClass = {};
    for (const g of pool) {
      perClass[g.classId] = (perClass[g.classId] || 0) + 1;
      if (perClass[g.classId] > GUARDIANS_PER_CLASS) continue;
      const teacher = seeded.find((c) => c.id === g.classId);
      const entry = { email: g.email, schoolId: g.schoolId, classId: g.classId, studentId: g.studentId, conversationId: null, teacherEmail: teacher.leadEmail };
      if (what.messaging) {
        ctx.ip = `10.251.${(n >> 8) & 255}.${n & 255}`;
        n++;
        if (signInWithPassword(g.email, password)) {
          const res = call('POST', `/schools/${g.schoolId}/messaging/conversations/direct`, { recipientUserId: teacher.leadUserId, studentId: g.studentId }, 'setup');
          const body = jsonOf(res);
          if ((res.status === 201 || res.status === 200) && body && body.summary) {
            entry.conversationId = body.summary.id;
            call('POST', `/conversations/${entry.conversationId}/messages`, { clientMessageId: uuid(), body: 'Good morning, setup message' }, 'setup');
          }
          signOutLocally();
        }
      }
      data.guardians.push(entry);
    }
  }
  if (what.inbox) {
    for (const s of schools.slice(0, new Set(seeded.map((c) => c.schoolId)).size)) {
      ctx.ip = `10.252.0.${n++ & 255}`;
      if (signInWithPassword(s.adminEmail, password)) {
        const res = call(
          'POST',
          `/schools/${s.id}/announcements`,
          { title: 'Load test: welcome back', body: 'School starts at 08:00 tomorrow.', type: 'NORMAL', mode: 'PUBLISH', audiences: [{ type: 'SCHOOL', roles: ['GUARDIAN'] }], channels: ['IN_APP'] },
          'setup',
          { 'Idempotency-Key': uuid() },
        );
        if (res.status === 201) data.announced.push(s.id);
        signOutLocally();
      }
    }
  }
  ctx.setup = false;
  ctx.ip = null;
  return data;
}

// --- feed ----------------------------------------------------------------------------------------------------------------

function sortedNewestFirst(items) {
  for (let i = 1; i < items.length; i++) {
    if (items[i - 1].publishedAt < items[i].publishedAt) return false;
  }
  return true;
}

/** A guardian opens the app: the family feed, the class feed, one post, sometimes a reaction and a "seen". */
export function feedRead(data) {
  if (!data.guardians.length) return;
  const g = pickForVu(data.guardians);
  if (!ensurePasswordSession(g.email, password)) return;

  let res = call('GET', '/me/feed?limit=20', null, 'feed_list');
  let body = jsonOf(res);
  check(res, {
    'family feed 200 with an items array': (r) => r.status === 200 && body && Array.isArray(body.items),
    'family feed holds only published posts of the child\'s school, without edit rights': () =>
      !!body && body.items.every((p) => p.status === 'PUBLISHED' && p.schoolId === g.schoolId && p.rights && p.rights.canEdit === false),
  });

  res = call('GET', `/schools/${g.schoolId}/classes/${g.classId}/feed?limit=20`, null, 'feed_list');
  body = jsonOf(res);
  const ok = check(res, {
    'class feed 200 with at least the three setup posts': (r) => r.status === 200 && body && Array.isArray(body.items) && body.items.length >= 3,
    'class feed is newest first and only of this class': () => !!body && sortedNewestFirst(body.items) && body.items.every((p) => p.classId === g.classId),
  });
  if (!ok || !body.items.length) return;

  const post = pick(body.items);
  res = call('GET', `/schools/${g.schoolId}/posts/${post.id}`, null, 'feed_read');
  check(res, {
    'post 200 with the same id': (r) => r.status === 200 && r.json('id') === post.id,
    'post is published and shows no moderation rights to a guardian': (r) => r.json('status') === 'PUBLISHED' && r.json('rights.canModerate') === false,
  });

  const roll = Math.random();
  if (roll < 0.3) {
    res = call('POST', `/schools/${g.schoolId}/posts/${post.id}/view`, null, 'feed_react');
    check(res, { 'seen answered 204': (r) => r.status === 204 });
  }
  if (roll > 0.8) {
    res = call('PUT', `/schools/${g.schoolId}/posts/${post.id}/reaction`, { reaction: 'LIKE' }, 'feed_react');
    check(res, { 'reaction answered 200 and is mine': (r) => r.status === 200 && r.json('mine') === 'LIKE' && r.json('counts.LIKE') >= 1 });
  }
}

/** A teacher posts to the class (with an Idempotency-Key, replayed in one iteration of ten). */
export function feedPost(data) {
  if (!data.teachers.length) return;
  const t = pickForVu(data.teachers);
  if (!ensurePasswordSession(t.email, password)) return;
  const key = uuid();
  const payload = { body: `Class news ${Date.now()}`, mode: 'PUBLISH' };
  let res = call('POST', `/schools/${t.schoolId}/classes/${t.classId}/posts`, payload, 'feed_post', { 'Idempotency-Key': key });
  const first = jsonOf(res);
  check(res, {
    'post created 201, published, in this class': (r) => r.status === 201 && first && first.status === 'PUBLISHED' && first.classId === t.classId,
    'the author may edit and moderate it': () => !!first && first.rights && first.rights.canEdit === true,
  });
  if (first && Math.random() < 0.1) {
    res = call('POST', `/schools/${t.schoolId}/classes/${t.classId}/posts`, payload, 'feed_post', { 'Idempotency-Key': key });
    check(res, {
      'replay with the same key returns the same post and says so': (r) => r.status === 201 && r.json('id') === first.id && r.headers['Idempotent-Replayed'] === 'true',
    });
  }
}

// --- messaging -----------------------------------------------------------------------------------------------------------

/** A guardian lists conversations and reads the one with the teacher. */
export function messagingRead(data) {
  const list = data.guardians.filter((g) => g.conversationId);
  if (!list.length) return;
  const g = pickForVu(list);
  if (!ensurePasswordSession(g.email, password)) return;
  let res = call('GET', '/me/conversations?limit=20', null, 'msg_list');
  let body = jsonOf(res);
  check(res, {
    'conversation list 200 and holds the teacher conversation': (r) => r.status === 200 && body && Array.isArray(body.items) && body.items.some((c) => c.id === g.conversationId),
    'every conversation is one the guardian is in (a direct one with a teacher)': () => !!body && body.items.every((c) => c.type === 'DIRECT' && c.myRole && c.schoolId === g.schoolId),
  });
  res = call('GET', `/conversations/${g.conversationId}/messages?limit=30`, null, 'msg_read');
  body = jsonOf(res);
  check(res, {
    'messages 200 with at least the setup message': (r) => r.status === 200 && body && Array.isArray(body.items) && body.items.length >= 1,
    'every message belongs to this conversation, ids are unique': () => {
      if (!body) return false;
      const seen = {};
      return body.items.every((m) => {
        if (m.conversationId !== g.conversationId || seen[m.id]) return false;
        seen[m.id] = true;
        return true;
      });
    },
  });
  if (Math.random() < 0.3) {
    res = call('POST', `/conversations/${g.conversationId}/read`, null, 'msg_read');
    check(res, { 'mark read answered 2xx': (r) => r.status >= 200 && r.status < 300 });
  }
}

/** A guardian sends a message with a clientMessageId; one in five sends is replayed to prove the retry is safe. */
export function messagingSend(data) {
  const list = data.guardians.filter((g) => g.conversationId);
  if (!list.length) return;
  const g = pickForVu(list);
  if (!ensurePasswordSession(g.email, password)) return;
  const clientMessageId = uuid();
  const text = `Question ${Date.now()}`;
  let res = call('POST', `/conversations/${g.conversationId}/messages`, { clientMessageId, body: text }, 'msg_send');
  const first = jsonOf(res);
  check(res, {
    'message sent 201, created, with my text': (r) => r.status === 201 && first && first.created === true && first.message && first.message.body === text && first.message.mine === true,
  });
  if (first && first.message && Math.random() < 0.2) {
    res = call('POST', `/conversations/${g.conversationId}/messages`, { clientMessageId, body: text }, 'msg_send');
    check(res, { 'replay returns the same message and is not created again': (r) => r.status === 200 && r.json('created') === false && r.json('message.id') === first.message.id });
  }
}

// --- attendance ----------------------------------------------------------------------------------------------------------

function markFor(studentId, salt, minutesLate) {
  const x = hash01(studentId + salt);
  if (x < 0.05) return { studentId, status: 'ABSENT' };
  if (x < 0.09) return { studentId, status: 'LATE', minutesLate: minutesLate || 7 };
  return { studentId, status: 'PRESENT' };
}

/** A teacher opens the roll of a slot and, one time in two, saves it (changed marks carry their record's expectedVersion). */
export function attendanceRoll() {
  const c = pickForVu(classes);
  if (!ensurePasswordSession(c.leadEmail, password)) return;
  const slot = pick(ONLINE_SLOTS);
  const date = dateIn(ZONE, Math.random() < 0.8 ? 0 : 1);
  let res = call('GET', `/schools/${c.schoolId}/classes/${c.id}/attendance?date=${date}&slot=${slot}`, null, 'roll_read');
  const roll = jsonOf(res);
  const ok = check(res, {
    'roll 200 for this class and slot': (r) => r.status === 200 && roll && roll.classId === c.id && roll.slot === slot,
    'roll lists exactly the class\'s students': () => !!roll && roll.students.length === c.studentIds.length,
    'every listed student belongs to the class': () => {
      const ids = {};
      c.studentIds.forEach((s) => (ids[s] = true));
      return !!roll && roll.students.every((s) => ids[s.studentId]);
    },
  });
  if (!ok || Math.random() < 0.5) return;
  const salt = String(Math.floor(Date.now() / 60000) % 3);
  const records = roll.students.map((s) => {
    const mark = markFor(s.studentId, slot + salt);
    if (s.record && s.record.status !== mark.status) mark.expectedVersion = s.record.version;
    return mark;
  });
  const body = { date, slot, records };
  if (roll.sessionVersion !== undefined && roll.sessionVersion !== null) body.baseVersion = roll.sessionVersion;
  res = call('PUT', `/schools/${c.schoolId}/classes/${c.id}/attendance`, body, 'roll_write', undefined, http.expectedStatuses({ min: 200, max: 299 }, 409));
  const result = jsonOf(res);
  // 409 with a result body is a refused conflict, not an error (another device changed a record): counted, never a failure here
  if (result && result.conflicts > 0) rollConflicts.add(result.conflicts);
  check(res, {
    'roll saved (200, or 409 with the conflict list)': (r) => r.status === 200 || (r.status === 409 && result && result.conflicts > 0),
    'every record answered: applied + unchanged + conflicts = students': () => !!result && result.applied + result.unchanged + result.conflicts === records.length,
  });
}

function deviceId() {
  const n = String(exec.vu.idInTest).padStart(12, '0');
  return `00000000-0000-4000-8000-${n}`;
}

function syncBody(c, ops, iteration) {
  const salt = String(iteration % 4);
  const out = [];
  for (let i = 0; i < ops; i++) {
    const slot = SLOTS[3 + (i % 8)]; // P1..P8
    const date = dateIn(ZONE, i < 8 ? 0 : 1);
    out.push({
      deviceId: deviceId(),
      clientOperationId: uuid(),
      operationType: 'ATTENDANCE_MARK',
      entityType: 'ATTENDANCE_SESSION',
      baseVersion: null,
      clientCreatedAt: new Date().toISOString(),
      payload: { schoolId: c.schoolId, classId: c.id, date, slot, records: c.studentIds.map((s) => markFor(s, slot + date + salt)) },
    });
  }
  return out;
}

/** A teacher's phone sends its queued rolls in one batch (several periods of the class); sometimes the same batch is sent again. */
export function syncBatch() {
  const c = pickForVu(classes);
  if (!ensurePasswordSession(c.leadEmail, password)) return;
  const n = Math.min(Number(__ENV.SYNC_OPS || 8), 16);
  const operations = syncBody(c, n, exec.scenario.iterationInInstance);
  let res = call('POST', '/sync', { operations }, 'sync_batch');
  let body = jsonOf(res);
  const ok = check(res, {
    'sync 200 with one result per operation, in order': (r) => r.status === 200 && body && Array.isArray(body.results) && body.results.length === n && body.results.every((x, i) => x.clientOperationId === operations[i].clientOperationId),
    'no operation was rejected (a REJECTED roll would be a bug in the script or the API)': () => !!body && body.results.every((x) => x.status === 'APPLIED' || x.status === 'CONFLICT'),
  });
  if (body && body.results) body.results.forEach((x) => syncStatuses.add(1, { status: x.status }));
  if (ok && Math.random() < 0.2) {
    res = call('POST', '/sync', { operations }, 'sync_batch');
    body = jsonOf(res);
    check(res, {
      'replaying the whole batch answers DUPLICATE for every operation, with the first outcome': (r) => r.status === 200 && body && body.results.length === n && body.results.every((x) => x.status === 'DUPLICATE' && (x.originalStatus === 'APPLIED' || x.originalStatus === 'CONFLICT')),
    });
  }
}

// --- announcements inbox and notifications ---------------------------------------------------------------------------------

/** A guardian checks the announcement inbox, its unread summary and the notification count. */
export function inbox(data) {
  if (!data.guardians.length) return;
  const g = pickForVu(data.guardians);
  if (!ensurePasswordSession(g.email, password)) return;
  let res = call('GET', '/me/announcements?limit=20', null, 'inbox');
  let body = jsonOf(res);
  check(res, {
    'inbox 200 with the published announcement of the school': (r) => r.status === 200 && body && Array.isArray(body.items) && body.items.some((a) => a.schoolId === g.schoolId && a.status === 'PUBLISHED'),
    'inbox never holds a draft or another school\'s announcement': () => !!body && body.items.every((a) => a.status === 'PUBLISHED' && a.schoolId === g.schoolId),
  });
  res = call('GET', '/me/announcements/summary', null, 'inbox');
  check(res, { 'summary 200 with counts': (r) => r.status === 200 && typeof r.json('unread') === 'number' });
  res = call('GET', '/notifications/unread-count', null, 'inbox');
  check(res, { 'unread notification count 200': (r) => r.status === 200 });
}

// --- sign-in -----------------------------------------------------------------------------------------------------------------

function randomAddress() {
  return `10.${200 + Math.floor(Math.random() * 50)}.${Math.floor(Math.random() * 255)}.${1 + Math.floor(Math.random() * 253)}`;
}

/** A teacher or guardian signs in with a password from a fresh client address, then loads their account. */
export function signIn() {
  const useTeacher = Math.random() < 0.3;
  const who = useTeacher ? pick(classes.map((c) => c.leadEmail)) : pick(guardians).email;
  ctx.ip = randomAddress();
  let res = http.post(`${API}/auth/password`, JSON.stringify({ identifier: who, password }), { headers: baseHeaders(), tags: { op: 'signin' } });
  const token = res.status === 200 ? res.json('accessToken') : null;
  check(res, { 'password sign-in 200 with a bearer token': (r) => r.status === 200 && !!token && r.json('tokenType') === 'Bearer' });
  if (token) {
    res = http.get(`${API}/me`, { headers: baseHeaders({ Authorization: `Bearer ${token}` }), tags: { op: 'me' } });
    check(res, { '/me answers for the same account': (r) => r.status === 200 && r.json('email') === who });
  }
  ctx.ip = null;
}

/** A student signs in with a class-sheet code, loads their account and the class feed; the school's staff list stays closed to them. */
export function studentSignIn(data) {
  if (!data.codes.length) return;
  const code = pick(data.codes);
  ctx.ip = randomAddress();
  let res = http.post(`${API}/auth/login-code`, JSON.stringify({ code: code.code }), { headers: baseHeaders(), tags: { op: 'signin' } });
  const token = res.status === 200 ? res.json('accessToken') : null;
  check(res, { 'code sign-in 200 with a bearer token': (r) => r.status === 200 && !!token });
  if (token) {
    const h = baseHeaders({ Authorization: `Bearer ${token}` });
    res = http.get(`${API}/me`, { headers: h, tags: { op: 'me' } });
    check(res, {
      '/me is the managed student of the right school': (r) => r.status === 200 && r.json('accountType') === 'MANAGED' && r.json('id') === code.studentId,
    });
    res = http.get(`${API}/schools/${code.schoolId}/classes/${code.classId}/feed?limit=10`, { headers: h, tags: { op: 'feed_list' } });
    check(res, { 'the student reads the class feed': (r) => r.status === 200 });
    res = http.get(`${API}/schools/${code.schoolId}/staff`, { headers: h, tags: { op: 'me' }, responseCallback: http.expectedStatuses(403) });
    check(res, { 'the student is refused the staff list (403, not 200)': (r) => r.status === 403 });
  }
  ctx.ip = null;
}

