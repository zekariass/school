import { OFFLINE_CACHE_SEAL_STATEMENTS, OFFLINE_CACHE_STATEMENTS } from '@/lib/offline/cache-sql';
import { OUTBOX_SEALED_TOKEN_STATEMENTS, OUTBOX_STATEMENTS } from '@/lib/sync/outbox-sql';

/** Migration 2 as shipped with M6c (frozen: a later migration copies its rows and drops the table). */
const M6C_AWARD_QUEUE_STATEMENTS: readonly string[] = [
  `CREATE TABLE points_award_queue (
    seq INTEGER PRIMARY KEY AUTOINCREMENT,
    op_id TEXT NOT NULL UNIQUE,
    owner_id TEXT NOT NULL,
    school_id TEXT NOT NULL,
    class_id TEXT NOT NULL,
    category_id TEXT NOT NULL,
    student_ids TEXT NOT NULL,
    whole_class INTEGER NOT NULL,
    points INTEGER,
    created_at INTEGER NOT NULL,
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at INTEGER NOT NULL DEFAULT 0
  )`,
];

/**
 * Local SQLite schema versioning. `PRAGMA user_version` holds the number of the last
 * applied migration; migrations are an ordered, append-only list (never edit or
 * reorder a shipped one, add a new one).
 */
export interface Migration {
  /** 1-based, consecutive. */
  version: number;
  name: string;
  /** SQL statements run in one transaction together with the version bump. */
  statements: readonly string[];
}

/**
 * The local schema (see docs/Database_Design.md §4.6 for the server's `sync_operations`: it de-duplicates by
 * (user, device id, client operation id), so retries of an outbox row are idempotent).
 */
export const MIGRATIONS: readonly Migration[] = [
  {
    version: 1,
    name: 'create_sync_outbox',
    statements: [
      `CREATE TABLE sync_outbox (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        client_operation_id TEXT NOT NULL UNIQUE,
        operation_type TEXT NOT NULL,
        entity_type TEXT NOT NULL,
        entity_id TEXT,
        base_version INTEGER,
        payload TEXT NOT NULL,
        status TEXT NOT NULL DEFAULT 'PENDING',
        attempts INTEGER NOT NULL DEFAULT 0,
        last_error TEXT,
        created_at TEXT NOT NULL
      )`,
      'CREATE INDEX idx_sync_outbox_status ON sync_outbox (status, id)',
    ],
  },
  {
    // Awards waiting to be sent (M6c): ids, category, points, op id and times only. Cleared on sign-out.
    version: 2,
    name: 'create_points_award_queue',
    statements: M6C_AWARD_QUEUE_STATEMENTS,
  },
  {
    // The generic outbox (M7b): attendance marks and point awards over POST /sync. Takes over the M6c awards.
    version: 3,
    name: 'create_outbox_operations',
    statements: OUTBOX_STATEMENTS,
  },
  {
    // The offline read cache (M7b): roster, rolls, skills and totals per class, keyed by user, wiped at sign-out.
    version: 4,
    name: 'create_offline_cache',
    statements: OFFLINE_CACHE_STATEMENTS,
  },
  {
    // QR check-in (M7e): the sealed token of a queued card scan (ciphertext only, cleared when the scan is settled).
    version: 5,
    name: 'add_outbox_sealed_token',
    statements: OUTBOX_SEALED_TOKEN_STATEMENTS,
  },
  {
    // Data at rest (U-55): the cache is sealed from now on, so its clear rows go (fetched again); the outbox's clear rows are
    // sealed in place by `sqlOutboxStorage.load` (SQL cannot seal). `database.ts` vacuums once after this migration.
    version: 6,
    name: 'seal_offline_data',
    statements: OFFLINE_CACHE_SEAL_STATEMENTS,
  },
];

/** The migration after which the file is vacuumed once, so the clear text of earlier builds leaves the free pages. */
export const SEALED_SINCE_VERSION = 6;

/** Throws unless versions are 1, 2, 3, … with a name and at least one statement each. */
export function validateMigrations(migrations: readonly Migration[]): void {
  migrations.forEach((migration, index) => {
    const expected = index + 1;
    if (migration.version !== expected) {
      throw new Error(
        `Migration "${migration.name}" has version ${migration.version}, expected ${expected} (versions must be consecutive from 1).`,
      );
    }
    if (!migration.name.trim()) throw new Error(`Migration ${migration.version} has no name.`);
    if (migration.statements.length === 0 || migration.statements.some((s) => !s.trim())) {
      throw new Error(`Migration ${migration.version} ("${migration.name}") has no SQL statements.`);
    }
  });
}

/** Migrations newer than `currentVersion`, in order. Throws when the database is ahead of the app. */
export function pendingMigrations(migrations: readonly Migration[], currentVersion: number): Migration[] {
  validateMigrations(migrations);
  const latest = migrations.length;
  if (!Number.isInteger(currentVersion) || currentVersion < 0) {
    throw new Error(`Invalid database version ${currentVersion}.`);
  }
  if (currentVersion > latest) {
    throw new Error(
      `Database version ${currentVersion} is newer than this app understands (${latest}). Update the app.`,
    );
  }
  return migrations.slice(currentVersion);
}

/** The subset of expo-sqlite's SQLiteDatabase the runner needs (so it can be faked in tests). */
export interface MigrationDatabase {
  execAsync(sql: string): Promise<void>;
  getFirstAsync<T>(sql: string): Promise<T | null>;
  withTransactionAsync(task: () => Promise<void>): Promise<void>;
}

/** Applies pending migrations, each atomically with its version bump. Returns the final version. */
export async function runMigrations(
  db: MigrationDatabase,
  migrations: readonly Migration[] = MIGRATIONS,
): Promise<number> {
  const row = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');
  const pending = pendingMigrations(migrations, row?.user_version ?? 0);
  for (const migration of pending) {
    await db.withTransactionAsync(async () => {
      for (const statement of migration.statements) await db.execAsync(statement);
      // PRAGMA cannot take bound parameters; the version is a validated integer.
      await db.execAsync(`PRAGMA user_version = ${migration.version}`);
    });
  }
  return migrations.length;
}

/**
 * Opens the app database the way every connection must (U-55): write-ahead log, and `secure_delete` so a deleted or replaced
 * row is overwritten with zeros instead of lingering in a free page (it is a per-connection setting). Then migrates, and when
 * this start crossed migration {@link SEALED_SINCE_VERSION} (an earlier build had written clear rows) vacuums once and
 * truncates the log, so nothing of the clear text stays in the file.
 */
export async function prepareDatabase(db: MigrationDatabase, migrations: readonly Migration[] = MIGRATIONS): Promise<{ version: number; vacuumed: boolean }> {
  await db.execAsync('PRAGMA journal_mode = WAL');
  await db.execAsync('PRAGMA secure_delete = ON');
  const row = await db.getFirstAsync<{ user_version: number }>('PRAGMA user_version');
  const before = row?.user_version ?? 0;
  const version = await runMigrations(db, migrations);
  const vacuumed = before > 0 && before < SEALED_SINCE_VERSION && version >= SEALED_SINCE_VERSION;
  if (vacuumed) {
    await db.execAsync('VACUUM');
    await db.execAsync('PRAGMA wal_checkpoint(TRUNCATE)');
  }
  return { version, vacuumed };
}
