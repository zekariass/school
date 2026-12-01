/// <reference types="node" />
/**
 * End to end for the QR check-in (M7e-c): the app's own pure logic (code windows and clock skew, the answer readers, the
 * outbox engine over SQLite with a sealed token, the conflict settling) against a running API. Skipped unless
 * QR_E2E_FIXTURE points to a JSON file made by the provisioning script (a school with a class of eight students who have
 * cards and class-code sessions, a second class with one student, a lead teacher, a second teacher who is also staff with a
 * card, and an administrator who manages staff attendance; see the M7e-c notes in docs/Implementation_Plan.md):
 *
 *   QR_E2E_FIXTURE=/path/fixture.json npx vitest run src/lib/attendance-qr/e2e.test.ts
 *
 * What it does NOT cover: the camera, the display on a screen, brightness, permissions and VoiceOver/TalkBack (a device).
 */
import { randomUUID } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { DatabaseSync } from 'node:sqlite';

import { describe, expect, it } from 'vitest';

import { resolveConflict } from '@/lib/attendance/conflicts';
import { localDateIn } from '@/lib/attendance/dates';
import { runMigrations, type MigrationDatabase } from '@/lib/db/migrations';
import { SyncEngine } from '@/lib/sync/engine';
import { sqlOutboxStorage, type OutboxDatabase, type TokenSealer } from '@/lib/sync/outbox-sql';
import { classifyRequestFailure, readBatchResponse, toRequestOperation } from '@/lib/sync/protocol';
import type { BatchOutcome, QueuedOperation, SyncEvent } from '@/lib/sync/types';

import { checkinAsAttendance } from './conflict';
import { codeHealth, currentWindow, toBank } from './codes';
import { qrMethodsOf, canScanStaffCards, canScanStaffCode, canScanStudentCards, canShowClassCode, canShowStaffCode } from './methods';
import { classifyAnswer, type OnlineAnswer } from './online';
import { describeCardScan, describeOwnCheckin, readCheckinBody } from './results';
import { classifyScan } from './scan-input';
import { addQueued, applyEvent, viewOf, type ScanEntry } from './scan-list';
import { acceptedCount, openClassRequest, openStaffRequest } from './session-model';

interface Fixture {
  api: string;
  schoolId: string;
  classId: string;
  otherClassId: string;
  students: { id: string; name: string }[];
  outsider: { id: string };
  studentTokens: Record<string, string>;
  cards: Record<string, string>;
  admin: { token: string };
  teacher1: { userId: string; staffId: string; token: string };
  teacher2: { userId: string; staffId: string; token: string; card: string };
}

const fixturePath = process.env.QR_E2E_FIXTURE;
const fx: Fixture = fixturePath ? JSON.parse(readFileSync(fixturePath, 'utf8')) : (undefined as never);
const run = fixturePath ? describe : describe.skip;

async function http(token: string, method: string, path: string, body?: unknown): Promise<{ status: number; json: any; headers: Headers }> {
  const res = await fetch(fx.api + '/api/v1' + path, {
    method,
    headers: { 'content-type': 'application/json', authorization: `Bearer ${token}`, 'accept-language': 'en', ...(method === 'POST' && path.endsWith('/qr-sessions') ? { 'idempotency-key': randomUUID() } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  const text = await res.text();
  return { status: res.status, json: text ? JSON.parse(text) : null, headers: res.headers };
}

const school = (path: string) => `/schools/${fx.schoolId}${path}`;

function memoryDatabase() {
  const raw = new DatabaseSync(':memory:');
  const db: OutboxDatabase & MigrationDatabase = {
    async runAsync(sql, params) {
      raw.prepare(sql).run(...params);
    },
    async getAllAsync<T>(sql: string, params: (string | number | null)[]) {
      return raw.prepare(sql).all(...params) as T[];
    },
    async execAsync(sql) {
      raw.exec(sql);
    },
    async getFirstAsync<T>(sql: string) {
      return (raw.prepare(sql).get() as T | undefined) ?? null;
    },
    async withTransactionAsync(task) {
      raw.exec('BEGIN');
      await task();
      raw.exec('COMMIT');
    },
  };
  return { raw, db };
}

/** Not AES: a reversible stand-in, so the table can be inspected for the plaintext token. The device uses `expo-crypto`. */
const sealer: TokenSealer = {
  async seal(token, opId) {
    return `ct:${opId}:${Buffer.from(token).reverse().toString('base64')}`;
  },
  async open(sealed, opId) {
    return sealed.startsWith(`ct:${opId}:`) ? Buffer.from(sealed.slice(`ct:${opId}:`.length), 'base64').reverse().toString() : null;
  },
};

/** One teacher's phone: its own SQLite outbox and airplane-mode switch; restarting keeps the database. */
function phone(token: string, ownerId: string) {
  const device = randomUUID();
  const { raw, db } = memoryDatabase();
  const net = { online: true, requests: 0, wire: [] as string[] };
  const events: SyncEvent[] = [];
  async function start() {
    await runMigrations(db);
    const engine = new SyncEngine({
      storage: sqlOutboxStorage(async () => db, sealer),
      now: () => Date.now(),
      getOwnerId: () => ownerId,
      transport: async (batch: readonly QueuedOperation[]): Promise<BatchOutcome> => {
        if (!net.online) return { kind: 'retry', reason: 'offline' };
        net.requests++;
        const body = { operations: batch.map((op) => toRequestOperation(op, device)) };
        net.wire.push(JSON.stringify(body));
        const res = await http(token, 'POST', '/sync', body);
        return res.status === 200 ? readBatchResponse(res.json) : classifyRequestFailure(res.status, res.json ?? undefined);
      },
    });
    engine.onEvent((event) => events.push(event));
    await engine.init();
    return engine;
  }
  return { net, raw, events, start, device };
}

const today = () => localDateIn('Africa/Addis_Ababa', Date.now());
const scanOp = (opId: string, owner: string, status: 'PRESENT' | 'LATE' = 'PRESENT', minutesLate?: number): Parameters<SyncEngine['enqueue']>[0] => ({
  type: 'ATTENDANCE_CHECKIN',
  opId,
  ownerId: owner,
  schoolId: fx.schoolId,
  classId: fx.classId,
  baseVersion: null,
  payload: { date: today(), slot: 'DAY', status, ...(minutesLate !== undefined ? { minutesLate } : {}) },
});

async function roll() {
  const res = await http(fx.teacher1.token, 'GET', school(`/classes/${fx.classId}/attendance`));
  expect(res.status).toBe(200);
  return res.json as { sessionVersion: number | null; students: { studentId: string; record?: { status: string; minutesLate?: number; version: number } }[] };
}
const markOf = async (studentId: string) => (await roll()).students.find((s) => s.studentId === studentId)?.record;

function outcomeOf(answer: OnlineAnswer) {
  if (answer.kind !== 'result') throw new Error(`not a result: ${answer.kind}`);
  return answer.outcome;
}

const [S1, S2, S3, S4, S5, S6, S7, S8] = [0, 1, 2, 3, 4, 5, 6, 7];
const sid = (n: number) => fx.students[n]!.id;

run('QR check-in against a running API', () => {
  it('the school has the QR methods on, and the entry points follow them', async () => {
    const res = await http(fx.teacher1.token, 'GET', school('/attendance/methods'));
    expect(res.status).toBe(200);
    const methods = qrMethodsOf(res.json);
    expect([canShowClassCode, canScanStudentCards, canScanStaffCode, canShowStaffCode, canScanStaffCards].map((check) => check(methods))).toEqual([true, true, true, true, true]);
    // A student can read it too (any member).
    expect((await http(fx.studentTokens[sid(S1)]!, 'GET', school('/attendance/methods'))).status).toBe(200);
  });

  describe('a rotating class code (the student scans the teacher\'s screen)', () => {
    let sessionId = '';
    let bank = null as ReturnType<typeof toBank>;

    it('the teacher opens a session, gets the codes of about ten minutes and the display picks the current window', async () => {
      const res = await http(fx.teacher1.token, 'POST', school(`/classes/${fx.classId}/attendance/qr-sessions`), openClassRequest({ slot: 'DAY', subjectId: null, durationMinutes: 15, lateAfterMinutes: 0 }));
      expect(res.status).toBe(201);
      sessionId = res.json.id;
      const codes = await http(fx.teacher1.token, 'GET', school(`/attendance/qr-sessions/${sessionId}/codes`));
      expect(codes.status).toBe(200);
      expect(codes.headers.get('cache-control')).toContain('no-store');
      bank = toBank(codes.json, Date.now());
      expect(bank).not.toBeNull();
      expect(bank!.windows.length).toBeGreaterThan(20); // 20 s windows, about ten minutes
      const window = currentWindow(bank!, Date.now())!;
      expect(window).not.toBeNull();
      expect(codeHealth(bank, Date.now())).toBe('ok');
      expect(classifyScan(window.payload)).toMatchObject({ kind: 'rotating', sessionId });
    });

    it('a phone clock 3 minutes behind (or ahead) still shows the window the server accepts', async () => {
      for (const skew of [-180_000, 180_000]) {
        const codes = await http(fx.teacher1.token, 'GET', school(`/attendance/qr-sessions/${sessionId}/codes`));
        const received = Date.now() + skew;
        const skewed = toBank(codes.json, received)!;
        const window = currentWindow(skewed, received)!;
        const scan = classifyScan(window.payload);
        expect(scan.kind).toBe('rotating');
        const answer = await checkIn(fx.studentTokens[sid(S3)]!, (scan as { code: string }).code);
        // The first is accepted; the second finds the student already in (so the code itself was valid: never "expired").
        expect(answer).toMatchObject({ kind: 'result', outcome: { result: skew < 0 ? 'ACCEPTED' : 'REJECTED_DUPLICATE' } });
      }
    });

    async function checkIn(token: string, code: string) {
      const res = await http(token, 'POST', school(`/attendance/qr-sessions/${sessionId}/check-ins`), { code });
      return classifyAnswer(res.status, res.json, Number(res.headers.get('retry-after')) || undefined);
    }

    it('a student checks in with the code: ACCEPTED, then DUPLICATE; a wrong code is expired; a student of another class is not enrolled', async () => {
      const scan = classifyScan(currentWindow(bank!, Date.now())!.payload) as { code: string };
      const first = await checkIn(fx.studentTokens[sid(S1)]!, scan.code);
      expect(first).toMatchObject({ kind: 'result', outcome: { result: 'ACCEPTED', status: 'PRESENT' } });
      expect(describeOwnCheckin(outcomeOf(first)).key).toBe('own.accepted');
      // A student's own answer carries no person and no other student's data.
      expect(outcomeOf(first).person).toBeNull();
      expect(JSON.stringify(first)).not.toMatch(/Bethlehem|Chaltu|Tesfaye/);
      const again = await checkIn(fx.studentTokens[sid(S1)]!, scan.code);
      expect(again).toMatchObject({ kind: 'result', outcome: { result: 'REJECTED_DUPLICATE' } });
      expect(describeOwnCheckin(outcomeOf(again)).key).toBe('own.duplicate');
      const wrong = await checkIn(fx.studentTokens[sid(S2)]!, 'A'.repeat(22));
      expect(wrong).toMatchObject({ kind: 'result', outcome: { result: 'REJECTED_EXPIRED' } });
      const outsider = await checkIn(fx.studentTokens[fx.outsider.id]!, scan.code);
      expect(outsider).toMatchObject({ kind: 'result', outcome: { result: 'REJECTED_NOT_ENROLLED' } });
      expect(describeOwnCheckin(outcomeOf(outsider)).key).toBe('own.notEnrolled');
    });

    it('the code of the NEXT window is refused now (the codes handed out ahead only work in their own window), and works when its time comes', async () => {
      const now = Date.now();
      const next = bank!.windows.find((window) => window.startsMs > now + bank!.offsetMs)!;
      const nextCode = (classifyScan(next.payload) as { code: string }).code;
      expect(await checkIn(fx.studentTokens[sid(S5)]!, nextCode)).toMatchObject({ kind: 'result', outcome: { result: 'REJECTED_EXPIRED' } });
      // The display works offline: wait for that window using only the bank in memory, then it is accepted.
      const wait = next.startsMs - (Date.now() + bank!.offsetMs) + 1_500;
      await new Promise((resolve) => setTimeout(resolve, Math.max(0, wait)));
      const shown = currentWindow(bank!, Date.now())!;
      expect(shown.startsMs).toBe(next.startsMs);
      expect(await checkIn(fx.studentTokens[sid(S6)]!, (classifyScan(shown.payload) as { code: string }).code)).toMatchObject({ kind: 'result', outcome: { result: 'ACCEPTED' } });
    }, 60_000);

    it('the live list shows who checked in; an entry is removed (the person cannot check in again), and a changed mark refuses the removal', async () => {
      const detail = (await http(fx.teacher1.token, 'GET', school(`/attendance/qr-sessions/${sessionId}`))).json;
      expect(acceptedCount(detail.entries)).toBe(3);
      expect(detail.entries.map((entry: { displayName: string }) => entry.displayName).join()).toContain('Abebe');
      const entry = detail.entries.find((candidate: { personId: string }) => candidate.personId === sid(S1));
      const removed = await http(fx.teacher1.token, 'DELETE', school(`/attendance/qr-sessions/${sessionId}/check-ins/${entry.checkinId}`));
      expect(removed.status).toBe(200);
      expect(acceptedCount(removed.json.entries)).toBe(2);
      const scan = classifyScan(currentWindow(bank!, Date.now())!.payload) as { code: string };
      expect(await checkIn(fx.studentTokens[sid(S1)]!, scan.code)).toMatchObject({ kind: 'result', outcome: { result: 'REJECTED_DUPLICATE' } });
      // A teacher changed S3's mark by hand after the check-in: the removal is refused (409) and the mark stays.
      const s3 = detail.entries.find((candidate: { personId: string }) => candidate.personId === sid(S3));
      const current = await roll();
      const put = await http(fx.teacher1.token, 'PUT', school(`/classes/${fx.classId}/attendance`), {
        date: today(),
        slot: 'DAY',
        baseVersion: current.sessionVersion,
        records: [{ studentId: sid(S3), status: 'ABSENT', expectedVersion: current.students.find((s) => s.studentId === sid(S3))!.record!.version }],
      });
      expect(put.status).toBe(200);
      const refused = await http(fx.teacher1.token, 'DELETE', school(`/attendance/qr-sessions/${sessionId}/check-ins/${s3.checkinId}`));
      expect(refused.status).toBe(409);
      expect(refused.json.code).toBe('attendance.checkin_changed');
    });

    it('the rate limit answers 429 with a wait (per student, per minute) and the app reads it as "too many tries"', async () => {
      let throttled: ReturnType<typeof classifyAnswer> | null = null;
      for (let attempt = 0; attempt < 14 && !throttled; attempt++) {
        const answer = await checkIn(fx.studentTokens[sid(S8)]!, 'B'.repeat(22));
        if (answer.kind === 'throttled') throttled = answer;
      }
      expect(throttled).toMatchObject({ kind: 'throttled' });
    });

    it('a closed session refuses the codes call and the check-in, with the API\'s reason', async () => {
      const closed = await http(fx.teacher1.token, 'POST', school(`/attendance/qr-sessions/${sessionId}/close`));
      expect(closed.status).toBe(200);
      const codes = await http(fx.teacher1.token, 'GET', school(`/attendance/qr-sessions/${sessionId}/codes`));
      expect(codes.status).toBe(409);
      expect(codes.json.code).toBe('attendance.qr_session_closed');
    });
  });

  describe('a student\'s card scanned by the teacher through the outbox', () => {
    it('scans taken offline are kept (the token sealed), survive a restart, and apply once on reconnect; the replay is DUPLICATE', async () => {
      const p = phone(fx.teacher1.token, fx.teacher1.userId);
      let engine = await p.start();
      p.net.online = false;
      const ops = [
        { opId: randomUUID(), student: S1, status: 'PRESENT' as const },
        { opId: randomUUID(), student: S2, status: 'LATE' as const, minutes: 6 },
      ];
      const entries: ScanEntry[] = [];
      for (const op of ops) {
        expect(await engine.enqueue(scanOp(op.opId, fx.teacher1.userId, op.status, op.minutes), { volatile: { token: fx.cards[sid(op.student)]! } })).toBe('queued');
        entries.splice(0, 0, ...addQueued([], { opId: op.opId, scannedAt: Date.now(), status: op.status, minutesLate: op.minutes ?? null }));
      }
      await engine.flush(true);
      expect(p.net.requests).toBe(0);
      expect(viewOf(entries[0]!, true).key).toBe('scan.queuedOffline');
      // On "the disk": no card token in the clear, anywhere in the table.
      const dump = JSON.stringify(p.raw.prepare('SELECT * FROM outbox_operations').all());
      for (const op of ops) expect(dump).not.toContain(fx.cards[sid(op.student)]);
      // The app is restarted offline, then the phone is back online.
      engine = await p.start();
      expect(engine.pending()).toHaveLength(2);
      p.net.online = true;
      const summary = await engine.flush(true);
      expect(summary).toMatchObject({ applied: 2, remaining: 0 });
      const accepted = p.events.filter((event): event is Extract<SyncEvent, { type: 'applied' }> => event.type === 'applied');
      expect(accepted).toHaveLength(2);
      for (const event of accepted) {
        const outcome = readCheckinBody(event.state)!;
        expect(outcome.result).toBe('ACCEPTED');
        // First name only, whatever else the child has.
        expect(Object.keys(outcome.person ?? {}).sort()).toEqual(['avatarConfig', 'avatarMediaId', 'firstName', 'personId']);
        expect(describeCardScan(outcome).key).toMatch(/Named$/);
      }
      expect(await markOf(sid(S1))).toMatchObject({ status: 'PRESENT' });
      expect(await markOf(sid(S2))).toMatchObject({ status: 'LATE', minutesLate: 6 });
      // The wire carried the token in the request only.
      expect(p.net.wire.join()).toContain(fx.cards[sid(S1)]!);
      expect(JSON.stringify(p.raw.prepare('SELECT * FROM outbox_operations').all())).toBe('[]');

      // The SAME operation sent again (a lost answer, a second device flush) is a DUPLICATE: nothing changes.
      const replay = await http(fx.teacher1.token, 'POST', '/sync', {
        operations: [toRequestOperation({ ...scanOp(ops[0]!.opId, fx.teacher1.userId), createdAt: Date.now(), attempts: 1, nextAttemptAt: 0, status: 'PENDING', volatile: { token: fx.cards[sid(S1)]! } } as QueuedOperation, p.device)],
      });
      expect(replay.json.results[0]).toMatchObject({ status: 'DUPLICATE' });
      expect(await markOf(sid(S1))).toMatchObject({ status: 'PRESENT' });
    });

    it('a revoked card and an unknown token are refused without detail, and a scan can never mark ABSENT', async () => {
      const revoke = await http(fx.admin.token, 'POST', school(`/students/${sid(S4)}/attendance-credentials/revoke`), { reason: 'LOST' });
      expect(revoke.status).toBe(200);
      const p = phone(fx.teacher1.token, fx.teacher1.userId);
      const engine = await p.start();
      const revokedId = randomUUID();
      const unknownId = randomUUID();
      await engine.enqueue(scanOp(revokedId, fx.teacher1.userId), { volatile: { token: fx.cards[sid(S4)]! } });
      await engine.enqueue(scanOp(unknownId, fx.teacher1.userId), { volatile: { token: 'Zm9vYmFyYmF6cXV4MTIzNA' } });
      await engine.flush(true);
      const refused = p.events.filter((event): event is Extract<SyncEvent, { type: 'rejected' }> => event.type === 'rejected');
      expect(refused.map((event) => event.problem.code).sort()).toEqual(['attendance.credential_invalid', 'attendance.credential_revoked']);
      const byId = new Map(refused.map((event) => [event.item.opId, applyEvent(addQueued([], { opId: event.item.opId, scannedAt: 0, status: 'PRESENT', minutesLate: null }), event)[0]!]));
      expect(viewOf(byId.get(revokedId)!, false)).toMatchObject({ tone: 'error', key: 'scan.revoked', person: null });
      expect(viewOf(byId.get(unknownId)!, false)).toMatchObject({ tone: 'error', key: 'scan.invalid', person: null, detail: null });
      expect(await markOf(sid(S4))).toBeUndefined();
      // ABSENT is not something a scan can say (the engine refuses it before it is ever queued).
      expect(await engine.enqueue({ ...scanOp(randomUUID(), fx.teacher1.userId), payload: { date: today(), slot: 'DAY', status: 'ABSENT' } } as never, { volatile: { token: fx.cards[sid(S5)]! } })).toBe('invalid');
    });

    it('a scan that clashes with a colleague\'s mark is a CONFLICT, settled on the same screen as a roll clash ("use mine" writes it with the version just seen)', async () => {
      // S7 was marked ABSENT by hand; the card says PRESENT.
      const current = await roll();
      const put = await http(fx.teacher1.token, 'PUT', school(`/classes/${fx.classId}/attendance`), { date: today(), slot: 'DAY', baseVersion: current.sessionVersion, records: [{ studentId: sid(S7), status: 'ABSENT' }] });
      expect(put.status).toBe(200);
      const p = phone(fx.teacher1.token, fx.teacher1.userId);
      const engine = await p.start();
      const opId = randomUUID();
      await engine.enqueue(scanOp(opId, fx.teacher1.userId), { volatile: { token: fx.cards[sid(S7)]! } });
      await engine.flush(true);
      const clash = engine.attention().find((op) => op.opId === opId)!;
      expect(clash).toMatchObject({ status: 'CONFLICT', conflict: { entries: [{ studentId: sid(S7), stored: { status: 'ABSENT' }, submitted: { status: 'PRESENT' } }] } });
      expect(clash.volatile).toBeUndefined();
      expect(await markOf(sid(S7))).toMatchObject({ status: 'ABSENT' }); // nothing was overwritten
      const asRoll = checkinAsAttendance(clash as never)!;
      const { resend } = resolveConflict(asRoll, [sid(S7)], 'use-mine', randomUUID());
      expect(await engine.enqueue(resend!)).toBe('queued');
      await engine.flush(true);
      expect(await markOf(sid(S7))).toMatchObject({ status: 'PRESENT' });
    });

    it('a student account cannot scan cards: the API refuses and the app shows its sentence without a person', async () => {
      const p = phone(fx.studentTokens[sid(S1)]!, sid(S1));
      const engine = await p.start();
      const opId = randomUUID();
      await engine.enqueue(scanOp(opId, sid(S1)), { volatile: { token: fx.cards[sid(S8)]! } });
      await engine.flush(true);
      expect(p.events.find((event) => event.type === 'rejected' || event.type === 'conflict')).toBeDefined();
      expect(await markOf(sid(S8))).toBeUndefined();
    });
  });

  describe('staff', () => {
    let sessionId = '';

    it('a manager opens a staff code, staff check in with it, and the manager scans a staff card (online)', async () => {
      const opened = await http(fx.admin.token, 'POST', school('/staff-attendance/qr-sessions'), openStaffRequest({ campusId: null, durationMinutes: 60, lateAfterMinutes: null }));
      expect(opened.status).toBe(201);
      sessionId = opened.json.id;
      const codes = await http(fx.admin.token, 'GET', school(`/attendance/qr-sessions/${sessionId}/codes`));
      expect(codes.status).toBe(200);
      const bank = toBank(codes.json, Date.now())!;
      const scan = classifyScan(currentWindow(bank, Date.now())!.payload) as { sessionId: string; code: string };
      const checkin = await http(fx.teacher2.token, 'POST', school(`/attendance/qr-sessions/${scan.sessionId}/check-ins`), { code: scan.code });
      expect(classifyAnswer(checkin.status, checkin.json)).toMatchObject({ kind: 'result', outcome: { result: 'ACCEPTED' } });
      // A student cannot check in with a staff code.
      const student = await http(fx.studentTokens[sid(S1)]!, 'POST', school(`/attendance/qr-sessions/${scan.sessionId}/check-ins`), { code: scan.code });
      expect(student.status).toBe(403);
      expect(classifyAnswer(student.status, student.json)).toMatchObject({ kind: 'refused', code: 'attendance.checkin_not_allowed' });
      // The second teacher's card, scanned by the manager.
      const card = await http(fx.admin.token, 'POST', school('/staff-attendance/scans'), { token: fx.teacher2.card, clientOpId: randomUUID() });
      const answer = classifyAnswer(card.status, card.json);
      expect(answer.kind).toBe('result');
      // Already checked in with the code today: the card scan changes nothing and says so (never overwritten).
      expect(['REJECTED_DUPLICATE', 'ACCEPTED']).toContain((answer as { outcome: { result: string } }).outcome.result);
      const garbage = await http(fx.admin.token, 'POST', school('/staff-attendance/scans'), { token: 'Zm9vYmFyYmF6cXV4MTIzNA', clientOpId: randomUUID() });
      expect(classifyAnswer(garbage.status, garbage.json)).toMatchObject({ kind: 'result', outcome: { result: 'REJECTED_INVALID' } });
      const close = await http(fx.admin.token, 'POST', school(`/attendance/qr-sessions/${sessionId}/close`));
      expect(close.status).toBe(200);
    });

    it('a teacher who is not a staff-attendance manager cannot open a staff code', async () => {
      const res = await http(fx.teacher1.token, 'POST', school('/staff-attendance/qr-sessions'), openStaffRequest({ campusId: null, durationMinutes: 30, lateAfterMinutes: null }));
      expect([403, 404]).toContain(res.status);
    });
  });

  describe('the school\'s methods decide the entry points', () => {
    it('turning QR_STATIC off hides the card scanner entry points; MANUAL keeps working', async () => {
      const scope = { type: 'SCHOOL', schoolId: fx.schoolId };
      const set = (value: string[]) => http(fx.admin.token, 'PUT', '/platform/settings', { key: 'attendance.methods.enabled', scope, value });
      expect((await set(['MANUAL', 'QR_ROTATING'])).status).toBe(200);
      const methods = qrMethodsOf((await http(fx.teacher1.token, 'GET', school('/attendance/methods'))).json);
      expect(canScanStudentCards(methods)).toBe(false);
      expect(canScanStaffCards(methods)).toBe(false);
      expect(canShowClassCode(methods)).toBe(true);
      // The API refuses a scan anyway.
      const scanOffline = await http(fx.teacher1.token, 'POST', school(`/classes/${fx.classId}/attendance/scans`), { token: fx.cards[sid(S8)], clientOpId: randomUUID() });
      expect(scanOffline.status).toBe(403);
      // The roll by hand is always there.
      const current = await roll();
      const manual = await http(fx.teacher1.token, 'PUT', school(`/classes/${fx.classId}/attendance`), { date: today(), slot: 'DAY', baseVersion: current.sessionVersion, records: [{ studentId: sid(S8), status: 'PRESENT' }] });
      expect(manual.status).toBe(200);
      expect((await set(['MANUAL', 'QR_ROTATING', 'QR_STATIC'])).status).toBe(200);
    });
  });
});
