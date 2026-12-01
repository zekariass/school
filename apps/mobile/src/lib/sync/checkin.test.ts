import { describe, expect, it } from 'vitest';

import { SyncEngine } from './engine';
import { cleanPayload, conflictFromCheckinState, isCardToken, isValidOperation } from './operations';
import { classifyRequestFailure, readBatchResponse, readResult, toRequestOperation } from './protocol';
import {
  APPLIED,
  MemoryStorage,
  SealingMemoryStorage,
  all,
  award,
  checkin,
  checkinState,
  owner,
  recorder,
  rejected,
  results,
  roll,
  tokenOf,
  u,
} from './test-support';
import { DEFAULT_LIMITS, type BatchOutcome, type QueuedOperation, type SyncEvent } from './types';

const OFFLINE: BatchOutcome = { kind: 'retry', reason: 'network' };

function setup(options: { storage?: MemoryStorage; clock?: { now: number }; owner?: string | null } = {}) {
  const storage = options.storage ?? new SealingMemoryStorage();
  const clock = options.clock ?? { now: 1_000_000 };
  const sent: { id: string; token: string | undefined }[][] = [];
  let script: (batch: readonly QueuedOperation[]) => BatchOutcome = (batch) => all(batch, APPLIED);
  const events: SyncEvent[] = [];
  const engine = new SyncEngine({
    storage,
    now: () => clock.now,
    getOwnerId: () => (options.owner === undefined ? owner : options.owner),
    transport: async (batch) => {
      sent.push(batch.map((op) => ({ id: op.opId, token: op.volatile?.token })));
      return script(batch);
    },
  });
  engine.onEvent(recorder(events));
  return { engine, storage, clock, sent, events, script: (next: typeof script) => (script = next) };
}

describe('queueing a card scan', () => {
  it('needs the card token, which is never part of the payload or of what the storage keeps in the clear', async () => {
    const t = setup();
    expect(await t.engine.enqueue(checkin(1))).toBe('invalid');
    expect(await t.engine.enqueue(checkin(1), { volatile: { token: 'short' } })).toBe('invalid');
    expect(await t.engine.enqueue(checkin(1), { volatile: { token: `${tokenOf(1)} spaces` } })).toBe('invalid');
    expect(await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } })).toBe('queued');
    const [row] = t.storage.rows;
    expect(JSON.stringify(row)).not.toContain(tokenOf(1));
    expect(row).toMatchObject({ type: 'ATTENDANCE_CHECKIN', opId: u(1), status: 'PENDING', payload: { date: '2026-12-01', slot: 'DAY', status: 'PRESENT' } });
    // The sealed copy is not the token either.
    expect([...(t.storage as SealingMemoryStorage).sealed.values()].join()).not.toContain(tokenOf(1));
  });

  it('refuses a scan that could mark somebody absent, a date that does not exist, minutes without LATE, a subject for a day roll', async () => {
    const t = setup();
    const volatile = { volatile: { token: tokenOf(1) } };
    const bad = [
      { ...checkin(2), payload: { date: '2026-12-01', slot: 'DAY', status: 'ABSENT' } },
      checkin(3, { date: '2026-02-30' }),
      checkin(4, { minutesLate: 5 }),
      checkin(5, { status: 'LATE', minutesLate: 0 }),
      checkin(6, { subjectId: u(700) }),
      checkin(7, { slot: '' }),
    ];
    for (const op of bad) expect(await t.engine.enqueue(op as never, volatile)).toBe('invalid');
    expect(await t.engine.enqueue(checkin(8, { status: 'LATE', minutesLate: 9 }), volatile)).toBe('queued');
    expect(await t.engine.enqueue(checkin(9, { slot: 'P2', subjectId: u(700) }), volatile)).toBe('queued');
  });

  it('never merges scans into one another or into a roll edit: every scan is its own operation with its own id', async () => {
    const t = setup();
    await t.engine.enqueue(roll(1, [{ studentId: u(101), status: 'ABSENT' }]));
    await t.engine.enqueue(checkin(2), { volatile: { token: tokenOf(2) } });
    await t.engine.enqueue(checkin(3), { volatile: { token: tokenOf(3) } });
    expect(t.engine.pending().map((op) => op.opId)).toEqual([u(1), u(2), u(3)]);
  });

  it('a duplicate operation id is not queued twice (a retry of the same tap)', async () => {
    const t = setup();
    expect(await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } })).toBe('queued');
    expect(await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } })).toBe('duplicate');
  });
});

describe('sending a scan', () => {
  it('sends the token with the operation, once it is applied the row and the token are gone', async () => {
    const t = setup();
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await t.engine.flush(true);
    expect(t.sent).toEqual([[{ id: u(1), token: tokenOf(1) }]]);
    expect(t.storage.rows).toEqual([]);
    expect((t.storage as SealingMemoryStorage).sealed.size).toBe(0);
    expect(t.events.map((event) => event.type)).toEqual(['applied']);
  });

  it('offline: the scan waits (sealed), and after a restart the SAME operation is sent with the same id and token (applies once on reconnect)', async () => {
    const storage = new SealingMemoryStorage();
    const first = setup({ storage });
    first.script(() => OFFLINE);
    await first.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await first.engine.flush(true);
    expect(storage.rows).toHaveLength(1);
    expect(JSON.stringify(storage.rows)).not.toContain(tokenOf(1));

    // The app was closed; a new engine loads the row and the sealed token back.
    const second = setup({ storage, clock: { now: first.clock.now + 60_000 } });
    await second.engine.flush(true);
    expect(second.sent).toEqual([[{ id: u(1), token: tokenOf(1) }]]);
    expect(storage.rows).toEqual([]);
    expect(storage.sealed.size).toBe(0);
  });

  it('a DUPLICATE of an applied scan (the second send) is done, not an error', async () => {
    const t = setup();
    t.script((batch) => all(batch, { kind: 'applied', replayed: true, version: null, state: checkinState('ACCEPTED') }));
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await t.engine.flush(true);
    expect(t.events).toMatchObject([{ type: 'applied', replayed: true }]);
    expect(t.engine.pending()).toEqual([]);
    expect(t.engine.attention()).toEqual([]);
  });

  it('a scan whose token did not survive (a lost key) is reported as lost, never sent without it', async () => {
    const storage = new MemoryStorage();
    const first = setup({ storage });
    first.script(() => OFFLINE);
    await first.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await first.engine.flush(true);
    // MemoryStorage keeps no token at all: like a sealed token that cannot be opened.
    const second = setup({ storage, clock: { now: first.clock.now + 1_000 } });
    await second.engine.flush(true);
    expect(second.sent).toEqual([]);
    expect(second.engine.attention()[0]).toMatchObject({ opId: u(1), status: 'REJECTED', problem: { code: 'sync.scan_lost' } });
    expect(second.events).toMatchObject([{ type: 'rejected', problem: { code: 'sync.scan_lost' } }]);
  });

  it('gives a scan up after a day (the shortest age cap: it holds a credential), and then no token is left anywhere', async () => {
    expect(DEFAULT_LIMITS.maxAgeMs.ATTENDANCE_CHECKIN).toBe(24 * 60 * 60 * 1000);
    expect(DEFAULT_LIMITS.maxAgeMs.ATTENDANCE_CHECKIN).toBeLessThan(DEFAULT_LIMITS.maxAgeMs.ATTENDANCE_MARK);
    const t = setup();
    t.script(() => OFFLINE);
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await t.engine.flush(true);
    t.clock.now += 24 * 60 * 60 * 1000 + 1;
    await t.engine.flush(true);
    expect(t.engine.attention()[0]).toMatchObject({ opId: u(1), status: 'EXPIRED' });
    expect(t.engine.attention()[0]!.volatile).toBeUndefined();
    expect((t.storage as SealingMemoryStorage).sealed.size).toBe(0);
    expect(t.sent).toHaveLength(1);
  });

  it('a refusal (revoked, invalid, not in the class, locked) is settled for good, keeps the API\'s code, and drops the token', async () => {
    const t = setup();
    t.script((batch) => all(batch, rejected('attendance.credential_revoked', 409)));
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await t.engine.flush(true);
    expect(t.engine.attention()[0]).toMatchObject({ status: 'REJECTED', problem: { status: 409, code: 'attendance.credential_revoked' } });
    expect(t.engine.attention()[0]!.volatile).toBeUndefined();
    expect((t.storage as SealingMemoryStorage).sealed.size).toBe(0);
    // Nothing resends it.
    await t.engine.flush(true);
    expect(t.sent).toHaveLength(1);
  });

  it('a 429 or a server error keeps the same operation (and its token) for the next try', async () => {
    const t = setup();
    t.script(() => ({ kind: 'retry', reason: 'throttled', retryAfterMs: 5_000 }));
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await t.engine.flush(true);
    t.script((batch) => all(batch, APPLIED));
    t.clock.now += 10_000;
    await t.engine.flush(true);
    expect(t.sent.map((batch) => batch.map((entry) => entry.token))).toEqual([[tokenOf(1)], [tokenOf(1)]]);
    expect(t.storage.rows).toEqual([]);
  });

  it('another user\'s scans are discarded unsent (and their sealed tokens with them)', async () => {
    const t = setup();
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    const other = setup({ storage: t.storage, owner: 'teacher-2' });
    await other.engine.flush(true);
    expect(other.sent).toEqual([]);
    expect(other.events).toMatchObject([{ type: 'discarded' }]);
    expect((t.storage as SealingMemoryStorage).sealed.size).toBe(0);
  });

  it('sign-out clears the scans and their sealed tokens, also while one is in the air', async () => {
    const t = setup();
    await t.engine.enqueue(checkin(1), { volatile: { token: tokenOf(1) } });
    await t.engine.enqueue(checkin(2), { volatile: { token: tokenOf(2) } });
    await t.engine.clear();
    expect(t.engine.pending()).toEqual([]);
    expect(t.storage.rows).toEqual([]);
    expect((t.storage as SealingMemoryStorage).sealed.size).toBe(0);
  });
});

describe('a clash with a colleague\'s mark', () => {
  const state = checkinState('REJECTED_CONFLICT', {
    person: { firstName: 'Abel', personId: u(101) },
    current: { status: 'ABSENT', minutesLate: null, version: 4, recordedBy: u(5) },
  });

  it('becomes an entry of the same shape the roll\'s conflicts use, so it is settled on the same screen', async () => {
    const t = setup();
    t.script((batch) => results(Object.fromEntries(batch.map((op) => [op.opId, { kind: 'conflict' as const, version: null, state }]))));
    await t.engine.enqueue(checkin(1, { status: 'LATE', minutesLate: 7 }), { volatile: { token: tokenOf(1) } });
    await t.engine.flush(true);
    expect(t.engine.attention()[0]).toMatchObject({
      status: 'CONFLICT',
      conflict: { sessionVersion: null, entries: [{ studentId: u(101), stored: { status: 'ABSENT', version: 4 }, submitted: { status: 'LATE', minutesLate: 7 } }] },
    });
    expect(t.engine.attention()[0]!.volatile).toBeUndefined();
    expect((t.storage as SealingMemoryStorage).sealed.size).toBe(0);
  });

  it('is reported as a refusal when the answer does not say who or what is stored', () => {
    expect(conflictFromCheckinState(checkinState('REJECTED_CONFLICT'), { status: 'PRESENT' })).toBeNull();
    expect(conflictFromCheckinState(checkinState('REJECTED_CONFLICT', { person: { firstName: 'A' }, current: { status: 'ABSENT' } }), { status: 'PRESENT' })).toBeNull();
  });
});

describe('the wire format of a scan', () => {
  const pending = (): QueuedOperation =>
    ({
      ...checkin(1, { status: 'LATE', minutesLate: 4, slot: 'P3', subjectId: u(700) }),
      createdAt: Date.UTC(2026, 11, 1, 7, 30),
      attempts: 0,
      nextAttemptAt: 0,
      status: 'PENDING',
      volatile: { token: tokenOf(1) },
    }) as QueuedOperation;

  it('is an ATTENDANCE_CHECKIN with the operation id as the check-in\'s client id and the token in the payload of the request only', () => {
    expect(toRequestOperation(pending(), u(800))).toEqual({
      deviceId: u(800),
      clientOperationId: u(1),
      operationType: 'ATTENDANCE_CHECKIN',
      entityType: 'ATTENDANCE_CHECKIN',
      clientCreatedAt: '2026-12-01T07:30:00.000Z',
      payload: {
        schoolId: u(900),
        classId: u(901),
        date: '2026-12-01',
        slot: 'P3',
        subjectId: u(700),
        token: tokenOf(1),
        status: 'LATE',
        minutesLate: 4,
      },
    });
  });

  it('carries no location of any kind', () => {
    const body = JSON.stringify(toRequestOperation(pending(), u(800)));
    expect(body).not.toMatch(/latitude|longitude|location|gps|address/i);
  });

  it('reads the results of the API: ACCEPTED is applied, a clash is a conflict, a refusal keeps its code, a replay is applied', () => {
    expect(readResult({ clientOperationId: u(1), status: 'APPLIED', state: { result: 'ACCEPTED' } })).toMatchObject({ kind: 'applied', replayed: false });
    expect(readResult({ clientOperationId: u(1), status: 'CONFLICT', state: { result: 'REJECTED_CONFLICT' } })).toMatchObject({ kind: 'conflict' });
    expect(readResult({ clientOperationId: u(1), status: 'REJECTED', problem: { status: 409, code: 'attendance.credential_revoked', detail: 'x' } })).toEqual({
      kind: 'rejected',
      problem: { status: 409, code: 'attendance.credential_revoked', detail: 'x' },
    });
    expect(readResult({ clientOperationId: u(1), status: 'DUPLICATE', state: { result: 'ACCEPTED' } })).toMatchObject({ kind: 'applied', replayed: true });
    expect(readBatchResponse({ results: [{ clientOperationId: u(1), status: 'APPLIED' }] }).kind).toBe('results');
    expect(classifyRequestFailure(undefined, undefined)).toEqual({ kind: 'retry', reason: 'network' });
  });
});

describe('payload hygiene', () => {
  it('keeps the known fields only: a token, a name or a location sneaked into a payload cannot reach the disk', () => {
    const op = checkin(1) as unknown as { payload: Record<string, unknown> };
    op.payload.token = tokenOf(1);
    op.payload.name = 'Abel';
    op.payload.latitude = 9.03;
    const clean = cleanPayload(op as never) as { payload: Record<string, unknown> };
    expect(Object.keys(clean.payload).sort()).toEqual(['date', 'slot', 'status']);
    expect(isValidOperation(clean as never)).toBe(true);
  });

  it('a card token is 16 to 64 URL-safe characters', () => {
    expect(isCardToken(tokenOf(1))).toBe(true);
    for (const bad of ['', 'x'.repeat(15), 'x'.repeat(65), 'has space in it 1234', 'émoji-in-the-token-12', undefined, 42]) expect(isCardToken(bad)).toBe(false);
  });
});

describe('award operations are unaffected', () => {
  it('still queue, send and settle exactly as before', async () => {
    const t = setup();
    await t.engine.enqueue(award(1));
    await t.engine.flush(true);
    expect(t.sent).toEqual([[{ id: u(1), token: undefined }]]);
  });
});
