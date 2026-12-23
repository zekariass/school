import { openDatabaseAsync, type SQLiteDatabase } from 'expo-sqlite';

import { prepareDatabase } from './migrations';

const DATABASE_NAME = 'school.db';

let opening: Promise<SQLiteDatabase> | undefined;

/**
 * The app database, opened once, with `secure_delete` on, and migrated to the latest schema (`prepareDatabase`). What it
 * holds about children is sealed by the storage adapters (`lib/seal`); the file itself is excluded from backups
 * (`plugins/with-data-protection.js`).
 */
export function getDatabase(): Promise<SQLiteDatabase> {
  opening ??= (async () => {
    const db = await openDatabaseAsync(DATABASE_NAME);
    await prepareDatabase(db);
    return db;
  })();
  // Allow a retry after a failure.
  opening.catch(() => {
    opening = undefined;
  });
  return opening;
}
