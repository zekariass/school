import { isSealed, sealContext, type DataSealer } from '@/lib/seal/sealer';

import type { CacheKind, CacheRow, CacheStorage } from './cache';

/** The subset of expo-sqlite's database the cache needs (so a test can back it with another SQLite). */
export interface CacheDatabase {
  runAsync(sql: string, params: (string | number | null)[]): Promise<unknown>;
  getAllAsync<T>(sql: string, params: (string | number | null)[]): Promise<T[]>;
}

/** Migration 4 of the local database: the offline read cache (see `cache.ts` for what may be stored). */
export const OFFLINE_CACHE_STATEMENTS: readonly string[] = [
  `CREATE TABLE offline_cache (
    owner_id TEXT NOT NULL,
    kind TEXT NOT NULL,
    scope TEXT NOT NULL,
    entry_key TEXT NOT NULL,
    data TEXT NOT NULL,
    fetched_at INTEGER NOT NULL,
    PRIMARY KEY (owner_id, kind, scope, entry_key)
  )`,
  'CREATE INDEX idx_offline_cache_scope ON offline_cache (owner_id, scope)',
];

/**
 * Migration 6 of the local database (U-55): the offline cache is sealed from now on, and SQL cannot seal, so the rows an
 * earlier build wrote in the clear are deleted (a cache: the class screens fetch them again on the next connection;
 * `secure_delete` in `database.ts` zeroes the freed cells and the file is vacuumed once after this migration).
 */
export const OFFLINE_CACHE_SEAL_STATEMENTS: readonly string[] = ['DELETE FROM offline_cache'];

interface Row {
  owner_id: string;
  kind: string;
  scope: string;
  entry_key: string;
  data: string;
  fetched_at: number;
}

const DELETE_ENTRY = 'DELETE FROM offline_cache WHERE owner_id = ? AND kind = ? AND scope = ? AND entry_key = ?';

/**
 * The offline cache on SQLite (U-55: sealed at rest). `data` (names, avatar media ids, marks, versions, reason codes, totals,
 * templates, subjects, groups) is AES-GCM ciphertext bound to its owner, kind, class and entry (`lib/seal/sealer.ts`), so an
 * entry copied to another row or user does not open. The key columns stay clear because the purges select by them: the owner
 * id, the kind, the class id, the entry key (a date and slot, or empty) and the time it was fetched; ids, a word, a date and a
 * number, never a name or a mark.
 *
 * An entry that does not open (the key was shredded at sign-out or reset, a damaged value) or that is still in the clear is
 * deleted and read as absent: the screen fetches it again. When the keystore itself cannot be read the read throws and nothing
 * is deleted.
 */
export function sqlCacheStorage(db: () => Promise<CacheDatabase>, sealer: DataSealer): CacheStorage {
  return {
    async get(ownerId, kind, scope, entryKey) {
      const database = await db();
      const rows = await database.getAllAsync<Row>('SELECT * FROM offline_cache WHERE owner_id = ? AND kind = ? AND scope = ? AND entry_key = ?', [ownerId, kind, scope, entryKey]);
      const row = rows[0];
      if (!row) return null;
      const data = isSealed(row.data) ? await sealer.open(row.data, sealContext.cache(row.owner_id, row.kind, row.scope, row.entry_key)) : null;
      if (data === null) {
        await database.runAsync(DELETE_ENTRY, [ownerId, kind, scope, entryKey]);
        return null;
      }
      return { ownerId: row.owner_id, kind: row.kind as CacheKind, scope: row.scope, entryKey: row.entry_key, data, fetchedAt: row.fetched_at };
    },
    async put(row: CacheRow) {
      const data = await sealer.seal(row.data, sealContext.cache(row.ownerId, row.kind, row.scope, row.entryKey));
      await (
        await db()
      ).runAsync(
        `INSERT INTO offline_cache (owner_id, kind, scope, entry_key, data, fetched_at) VALUES (?, ?, ?, ?, ?, ?)
         ON CONFLICT (owner_id, kind, scope, entry_key) DO UPDATE SET data = excluded.data, fetched_at = excluded.fetched_at`,
        [row.ownerId, row.kind, row.scope, row.entryKey, data, row.fetchedAt],
      );
    },
    async delete(ownerId, kind, scope, entryKey) {
      await (await db()).runAsync(DELETE_ENTRY, [ownerId, kind, scope, entryKey]);
    },
    async deleteScope(ownerId, scope) {
      await (await db()).runAsync("DELETE FROM offline_cache WHERE owner_id = ? AND scope = ? AND scope <> ''", [ownerId, scope]);
    },
    async deleteScopesExcept(ownerId, keep) {
      const marks = keep.map(() => '?').join(', ');
      await (
        await db()
      ).runAsync(`DELETE FROM offline_cache WHERE owner_id = ? AND scope <> ''${keep.length > 0 ? ` AND scope NOT IN (${marks})` : ''}`, [ownerId, ...keep]);
    },
    async deleteOlderThan(kind, cutoff) {
      await (await db()).runAsync('DELETE FROM offline_cache WHERE kind = ? AND fetched_at < ?', [kind, cutoff]);
    },
    async keepNewest(ownerId, kind, scope, count) {
      await (
        await db()
      ).runAsync(
        `DELETE FROM offline_cache
          WHERE owner_id = ? AND kind = ? AND scope = ?
            AND entry_key NOT IN (
              SELECT entry_key FROM offline_cache WHERE owner_id = ? AND kind = ? AND scope = ? ORDER BY fetched_at DESC LIMIT ?
            )`,
        [ownerId, kind, scope, ownerId, kind, scope, count],
      );
    },
    async scopes(ownerId) {
      const rows = await (await db()).getAllAsync<{ scope: string }>("SELECT DISTINCT scope FROM offline_cache WHERE owner_id = ? AND scope <> ''", [ownerId]);
      return rows.map((row) => row.scope);
    },
    async deleteOtherOwners(ownerId) {
      await (await db()).runAsync('DELETE FROM offline_cache WHERE owner_id <> ?', [ownerId]);
    },
    async clear() {
      await (await db()).runAsync('DELETE FROM offline_cache', []);
    },
  };
}
