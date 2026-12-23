/// <reference types="node" />
import { DatabaseSync } from 'node:sqlite';

import { describe, expect, it } from 'vitest';

import { rollFromApi } from '@/lib/attendance/roll-model';
import { MIGRATIONS, prepareDatabase, runMigrations, type Migration } from '@/lib/db/migrations';
import type { RosterEntry } from '@/lib/people/roster';
import { sealContext } from '@/lib/seal/sealer';
import { testCipher } from '@/lib/seal/test-cipher';
import { CLASS, SCHOOL, u } from '@/lib/sync/test-support';

import {
  cachedStudents,
  MAX_AGE_MS,
  OfflineCache,
  rollEntryKey,
  rollFromCache,
  rollMetaFromCache,
  rollToCache,
  ROLLS_PER_CLASS,
  rosterFromCache,
  rosterToCache,
  totalsFromCache,
  totalsToCache,
} from './cache';
import { sqlCacheStorage, type CacheDatabase } from './cache-sql';

const DAY = 24 * 60 * 60 * 1000;

async function setup(owner: string | null = 'teacher-1', migrations: readonly Migration[] = MIGRATIONS) {
  const raw = new DatabaseSync(':memory:');
  const db = {
    async runAsync(sql: string, params: (string | number | null)[]) {
      raw.prepare(sql).run(...params);
    },
    async getAllAsync<T>(sql: string, params: (string | number | null)[]) {
      return raw.prepare(sql).all(...params) as T[];
    },
    async execAsync(sql: string) {
      raw.exec(sql);
    },
    async getFirstAsync<T>(sql: string) {
      return (raw.prepare(sql).get() as T | undefined) ?? null;
    },
    async withTransactionAsync(task: () => Promise<void>) {
      raw.exec('BEGIN');
      await task();
      raw.exec('COMMIT');
    },
  } satisfies CacheDatabase & Record<string, unknown>;
  await runMigrations(db, migrations);
  const clock = { now: 1_000_000_000 };
  const state = { owner };
  const keys = testCipher();
  const storage = sqlCacheStorage(async () => db, keys.sealer);
  const cache = new OfflineCache(storage, () => state.owner, () => clock.now);
  return { raw, db, cache, clock, state, storage, keys };
}

const roster: RosterEntry[] = [
  {
    id: u(101),
    name: 'Abel Kebede Tadesse',
    firstName: 'Abel',
    avatarMediaId: u(300),
    avatarConfig: { color: '#336699', mood: 'happy' },
    accessLevel: 'FULL',
  },
];

describe('what the roster keeps offline', () => {
  it('is id, display name, avatar media id and a placeholder colour: nothing private', () => {
    const cached = rosterToCache(roster);
    expect(cached).toEqual([{ id: u(101), name: 'Abel Kebede Tadesse', avatarMediaId: u(300), avatarColor: '#336699' }]);
    expect(Object.keys(cached[0]!)).toEqual(['id', 'name', 'avatarMediaId', 'avatarColor']);
  });
  it('comes back as roster entries without private access', () => {
    expect(rosterFromCache(rosterToCache(roster))).toEqual([
      { id: u(101), name: 'Abel Kebede Tadesse', firstName: 'Abel', avatarMediaId: u(300), avatarConfig: { color: '#336699' }, accessLevel: 'BASIC' },
    ]);
  });
  it('drops malformed entries and a colour that is not a colour', () => {
    expect(cachedStudents([{ id: 'x', name: 'a' }, { id: u(1), name: 'b', avatarColor: 'javascript:1' }, null])).toEqual([
      { id: u(1), name: 'b', avatarMediaId: null, avatarColor: null },
    ]);
    expect(cachedStudents('nope')).toEqual([]);
  });
});

describe('the roll in the cache', () => {
  const api = {
    classId: CLASS,
    date: '2026-11-25',
    slot: 'DAY',
    slots: ['DAY'],
    timeZone: 'Africa/Addis_Ababa',
    locksAt: '2026-11-26T21:00:00Z',
    sessionVersion: 3,
    students: [
      {
        studentId: u(101),
        displayName: 'Abel',
        avatar: { id: u(300), variants: [{ url: 'https://signed.example/x?sig=abc' }] },
        record: { status: 'ABSENT', note: 'fever', version: 1, recordedBy: u(5) },
        suggestedStatus: 'EXCUSED',
        absence: { reportId: u(500), status: 'ACKNOWLEDGED', reasonCode: 'ILLNESS', note: 'flu', fromDate: '2026-11-25', toDate: '2026-11-25' },
      },
    ],
  };
  const snapshot = rollFromApi(api as never, SCHOOL);

  it('round-trips through JSON', () => {
    expect(rollFromCache(JSON.parse(JSON.stringify(rollToCache(snapshot))))).toEqual(snapshot);
  });

  it('never holds a signed link, a teacher\'s note or a parent\'s words', () => {
    const text = JSON.stringify(rollToCache(snapshot));
    for (const forbidden of ['https://', 'sig=', 'fever', 'flu', 'variants', 'note']) expect(text).not.toContain(forbidden);
    // The reason is kept as a code, so "parent reported illness" still works offline.
    expect(text).toContain('ILLNESS');
  });

  it('a synthetic roll is never stored as if the server had said it', () => {
    expect(rollToCache({ ...snapshot, synthetic: true }).synthetic).toBe(false);
  });

  it('rejects a damaged entry as a whole', () => {
    expect(rollFromCache({ ...rollToCache(snapshot), students: [{ studentId: 'x' }] })).toBeNull();
    expect(rollFromCache(null)).toBeNull();
    expect(rollFromCache({ classId: CLASS })).toBeNull();
  });

  it('keeps the lessons of the day with the roll: slots, subject names and times, nothing else', () => {
    const lessons = [{ slot: 'P1', periodNo: 1, subjectId: u(700), subjectName: 'Maths', startsAt: '2026-11-25T05:00:00Z', endsAt: '2026-11-25T05:45:00Z', state: 'SCHEDULED', teacherIds: [u(9)] }];
    const withLessons = { ...snapshot, slots: ['DAY', 'P1'], periods: lessons } as never;
    const stored = rollToCache(withLessons);
    expect(stored.periods).toEqual([{ slot: 'P1', periodNo: 1, subjectId: u(700), subjectName: 'Maths', startsAt: '2026-11-25T05:00:00Z', endsAt: '2026-11-25T05:45:00Z', state: 'SCHEDULED' }]);
    expect(rollFromCache(JSON.parse(JSON.stringify(stored)))?.periods).toEqual(stored.periods);
    // a damaged lesson is dropped, the roll stays usable
    expect(rollFromCache({ ...stored, periods: [{ slot: 'P1' }, 5] })?.periods).toEqual([]);
    // an older copy without lessons reads as none
    expect(rollFromCache({ ...stored, periods: undefined })?.periods).toEqual([]);
  });

  it('reads the zone and slots of a class', () => {
    expect(rollMetaFromCache({ timeZone: 'Africa/Addis_Ababa', slots: ['DAY', 'PM'] })).toEqual({ timeZone: 'Africa/Addis_Ababa', slots: ['DAY', 'PM'], date: null, timetabled: false });
    expect(rollMetaFromCache({ timeZone: 'Africa/Addis_Ababa', slots: ['DAY', 'P1'], date: '2026-11-25', timetabled: true })).toEqual({
      timeZone: 'Africa/Addis_Ababa',
      slots: ['DAY', 'P1'],
      date: '2026-11-25',
      timetabled: true,
    });
    expect(rollMetaFromCache({ timeZone: 'x', slots: [] })).toBeNull();
  });
});

describe('totals', () => {
  it('are numbers per student id', () => {
    expect(totalsToCache([{ studentId: u(1), total: 5 }, { studentId: u(2) }])).toEqual({ [u(1)]: 5, [u(2)]: 0 });
    expect(totalsFromCache({ [u(1)]: 5, [u(2)]: 'x' })).toEqual({ [u(1)]: 5 });
  });
});

describe('OfflineCache', () => {
  it('stores and returns an entry for the signed-in user only', async () => {
    const t = await setup('teacher-1');
    await t.cache.put('roster', CLASS, '', rosterToCache(roster));
    expect((await t.cache.get('roster', CLASS))?.data).toEqual(rosterToCache(roster));
    t.state.owner = 'teacher-2';
    expect(await t.cache.get('roster', CLASS)).toBeNull();
    t.state.owner = null;
    expect(await t.cache.get('roster', CLASS)).toBeNull();
    await t.cache.put('roster', CLASS, '', []);
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 1 });
  });

  it('does not return, and deletes, an entry older than the maximum age of its kind', async () => {
    const t = await setup();
    await t.cache.put('roll', CLASS, rollEntryKey('2026-11-25', 'DAY'), {}, t.clock.now);
    await t.cache.put('totals', CLASS, '', {}, t.clock.now);
    t.clock.now += MAX_AGE_MS.totals + 1;
    expect(await t.cache.get('totals', CLASS)).toBeNull();
    expect(await t.cache.get('roll', CLASS, rollEntryKey('2026-11-25', 'DAY'))).not.toBeNull();
    t.clock.now += MAX_AGE_MS.roll;
    expect(await t.cache.get('roll', CLASS, rollEntryKey('2026-11-25', 'DAY'))).toBeNull();
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 0 });
  });

  it('keeps only the newest rolls of a class', async () => {
    const t = await setup();
    for (let day = 1; day <= ROLLS_PER_CLASS + 3; day++) {
      t.clock.now += 1000;
      await t.cache.put('roll', CLASS, rollEntryKey(`2026-11-${String(day).padStart(2, '0')}`, 'DAY'), {}, t.clock.now);
    }
    const rows = t.raw.prepare("SELECT entry_key FROM offline_cache WHERE kind = 'roll'").all() as { entry_key: string }[];
    expect(rows).toHaveLength(ROLLS_PER_CLASS);
    expect(rows.map((row) => row.entry_key)).not.toContain('2026-11-01|DAY');
    expect(rows.map((row) => row.entry_key)).toContain(`2026-11-${ROLLS_PER_CLASS + 3}|DAY`);
  });

  it('purges the classes a teacher no longer teaches, after a successful refresh of their class list', async () => {
    const t = await setup();
    const kept = u(901);
    const gone = u(902);
    for (const scope of [kept, gone]) {
      for (const kind of ['roster', 'roll', 'rollmeta', 'categories', 'totals', 'templates'] as const) await t.cache.put(kind, scope, '', {});
    }
    await t.cache.put('classes', '', '', [{ id: kept }, { id: gone }]);
    await t.cache.purgeClassesExcept([kept]);
    const scopes = (t.raw.prepare('SELECT DISTINCT scope FROM offline_cache').all() as { scope: string }[]).map((row) => row.scope).sort();
    expect(scopes).toEqual(['', kept].sort());
    // Every kind of the kept class stays, and the class list itself.
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache WHERE scope = ?').get(kept)).toEqual({ n: 6 });
    expect(await t.cache.get('classes', '')).not.toBeNull();
    await t.cache.purgeClassesExcept([]);
    expect(t.raw.prepare("SELECT COUNT(*) AS n FROM offline_cache WHERE scope <> ''").get()).toEqual({ n: 0 });
  });

  it('forgets a whole class when the API says it is gone (403/404)', async () => {
    const t = await setup();
    await t.cache.put('roster', CLASS, '', []);
    await t.cache.put('roll', CLASS, 'k', {});
    await t.cache.put('roster', u(902), '', []);
    await t.cache.forgetClass(CLASS);
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 1 });
  });

  it('tidy() removes other users\' entries and anything past its age', async () => {
    const t = await setup('teacher-1');
    await t.cache.put('roster', CLASS, '', []);
    await t.cache.put('totals', CLASS, '', {}, t.clock.now - MAX_AGE_MS.totals - DAY);
    t.state.owner = 'teacher-2';
    await t.cache.put('roster', CLASS, '', []);
    t.state.owner = 'teacher-1';
    await t.cache.tidy();
    const rows = t.raw.prepare('SELECT owner_id, kind FROM offline_cache').all();
    expect(rows).toEqual([{ owner_id: 'teacher-1', kind: 'roster' }]);
  });

  it('clear() wipes everything: sign-out and the end of a session leave nothing behind', async () => {
    const t = await setup();
    await t.cache.put('roster', CLASS, '', rosterToCache(roster));
    await t.cache.put('classes', '', '', []);
    await t.cache.clear();
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 0 });
  });

  it('survives a damaged entry', async () => {
    const t = await setup();
    t.raw.prepare("INSERT INTO offline_cache VALUES ('teacher-1', 'roster', ?, '', '{not json', ?)").run(CLASS, t.clock.now);
    expect(await t.cache.get('roster', CLASS)).toBeNull();
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 0 });
  });

  it('is migration 4, holds data per user and has no column for signed links', async () => {
    expect(MIGRATIONS[3]?.name).toBe('create_offline_cache');
    const t = await setup();
    const columns = (t.raw.prepare('PRAGMA table_info(offline_cache)').all() as { name: string }[]).map((c) => c.name);
    expect(columns).toEqual(['owner_id', 'kind', 'scope', 'entry_key', 'data', 'fetched_at']);
  });
});

describe('the cache at rest (U-55)', () => {
  const NAME = 'Abebech Gobena';

  it('holds names, marks and totals only as ciphertext; the key columns stay ids, a kind, a date and slot and a time', async () => {
    const t = await setup();
    await t.cache.put('roster', CLASS, '', rosterToCache(roster));
    const api = {
      classId: CLASS,
      date: '2026-11-25',
      slot: 'DAY',
      slots: ['DAY'],
      timeZone: 'UTC',
      sessionVersion: 3,
      students: [{ studentId: u(102), displayName: NAME, record: { status: 'ABSENT', version: 7 }, absence: { reportId: u(500), status: 'ACKNOWLEDGED', reasonCode: 'ILLNESS', fromDate: '2026-11-25', toDate: '2026-11-25' } }],
    };
    await t.cache.put('roll', CLASS, rollEntryKey('2026-11-25', 'DAY'), rollToCache(rollFromApi(api as never, SCHOOL)));
    await t.cache.put('totals', CLASS, '', { [u(101)]: 4242 });
    const disk = JSON.stringify(t.raw.prepare('SELECT * FROM offline_cache').all());
    for (const secret of [NAME, 'Abel', 'ABSENT', 'ILLNESS', '4242', u(300), u(102), 'avatarMediaId']) expect(disk).not.toContain(secret);
    const rows = t.raw.prepare('SELECT owner_id, kind, scope, entry_key, data FROM offline_cache ORDER BY kind').all() as Record<string, string>[];
    expect(rows.map((row) => [row.owner_id, row.kind, row.scope, row.entry_key])).toEqual([
      ['teacher-1', 'roll', CLASS, '2026-11-25|DAY'],
      ['teacher-1', 'roster', CLASS, ''],
      ['teacher-1', 'totals', CLASS, ''],
    ]);
    for (const row of rows) expect(row.data).toMatch(/^s1:[A-Za-z0-9+/=]+$/);
    // And it reads back as it went in.
    expect(rosterFromCache((await t.cache.get('roster', CLASS))?.data)[0]).toMatchObject({ id: u(101), name: 'Abel Kebede Tadesse', avatarMediaId: u(300) });
    expect(rollFromCache((await t.cache.get('roll', CLASS, rollEntryKey('2026-11-25', 'DAY')))?.data)?.students[0]).toMatchObject({ name: NAME, record: { status: 'ABSENT' } });
  });

  it('an entry moved to another class, kind or user does not open, and is deleted rather than shown', async () => {
    const t = await setup();
    await t.cache.put('roster', CLASS, '', rosterToCache(roster));
    const sealed = (t.raw.prepare('SELECT data FROM offline_cache').get() as { data: string }).data;
    const other = u(555);
    t.raw.prepare("INSERT INTO offline_cache VALUES ('teacher-1', 'roster', ?, '', ?, ?)").run(other, sealed, t.clock.now);
    t.raw.prepare("INSERT INTO offline_cache VALUES ('teacher-2', 'roster', ?, '', ?, ?)").run(CLASS, sealed, t.clock.now);
    expect(await t.cache.get('roster', other)).toBeNull();
    t.state.owner = 'teacher-2';
    expect(await t.cache.get('roster', CLASS)).toBeNull();
    expect(t.raw.prepare('SELECT owner_id, scope FROM offline_cache').all()).toEqual([{ owner_id: 'teacher-1', scope: CLASS }]);
  });

  it('after the key is shredded (sign-out) or reset, every entry reads as absent and is dropped as lost, never guessed', async () => {
    const t = await setup();
    await t.cache.put('roster', CLASS, '', rosterToCache(roster));
    await t.cache.put('totals', CLASS, '', { [u(101)]: 3 });
    t.keys.lose();
    expect(await t.cache.get('roster', CLASS)).toBeNull();
    expect(await t.cache.get('totals', CLASS)).toBeNull();
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 0 });
    // New entries are sealed under the new key and read normally.
    await t.cache.put('totals', CLASS, '', { [u(101)]: 4 });
    expect((await t.cache.get('totals', CLASS))?.data).toEqual({ [u(101)]: 4 });
  });

  it('when the keystore cannot be read, the read fails and nothing is deleted (it is tried again later)', async () => {
    const t = await setup();
    await t.cache.put('roster', CLASS, '', rosterToCache(roster));
    t.keys.fail();
    await expect(t.cache.get('roster', CLASS)).rejects.toThrow();
    await expect(t.cache.put('totals', CLASS, '', {})).rejects.toThrow();
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 1 });
    t.keys.fail(false);
    expect(rosterFromCache((await t.cache.get('roster', CLASS))?.data)).toHaveLength(roster.length);
  });

  it('migration 6 deletes the clear rows an earlier build wrote, and the file is vacuumed once', async () => {
    // An installed build before U-55: migrations 1 to 5, a clear roster on the disk.
    const t = await setup('teacher-1', MIGRATIONS.slice(0, 5));
    t.raw.prepare("INSERT INTO offline_cache VALUES ('teacher-1', 'roster', ?, '', ?, ?)").run(CLASS, JSON.stringify([{ id: u(101), name: NAME }]), t.clock.now);
    expect(MIGRATIONS[5]?.name).toBe('seal_offline_data');
    expect(await prepareDatabase(t.db)).toEqual({ version: MIGRATIONS.length, vacuumed: true });
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 0 });
    expect(t.raw.prepare('PRAGMA secure_delete').get()).toEqual({ secure_delete: 1 });
    // A later start does not vacuum again; a clean install never needs to.
    expect(await prepareDatabase(t.db)).toEqual({ version: MIGRATIONS.length, vacuumed: false });
    const fresh = await setup('teacher-1', []);
    expect(await prepareDatabase(fresh.db)).toEqual({ version: MIGRATIONS.length, vacuumed: false });
  });

  it('a clear value that slipped in after the migration is never shown: it is deleted', async () => {
    const t = await setup();
    t.raw.prepare("INSERT INTO offline_cache VALUES ('teacher-1', 'totals', ?, '', ?, ?)").run(CLASS, JSON.stringify({ [u(101)]: 9 }), t.clock.now);
    expect(await t.cache.get('totals', CLASS)).toBeNull();
    expect(t.raw.prepare('SELECT COUNT(*) AS n FROM offline_cache').get()).toEqual({ n: 0 });
  });

  it('binds each entry to its row (the context names owner, kind, class and entry)', () => {
    expect(sealContext.cache('teacher-1', 'roll', CLASS, '2026-11-25|DAY')).toBe(`cache|teacher-1|roll|${CLASS}|2026-11-25|DAY`);
  });
});

describe('what stays out of the cache', () => {
  it('has no kind for a student record, a login code, a note or a signed media link', () => {
    // `subjects` (ids and names of the class's subjects) and `groups` (a saved group's id, name and member ids) are
    // M7d's: neither holds anything about a child beyond ids. Staff attendance has no kind: it is online only.
    expect(Object.keys(MAX_AGE_MS).sort()).toEqual(['categories', 'classes', 'groups', 'roll', 'rollmeta', 'roster', 'subjects', 'templates', 'totals']);
  });
});

