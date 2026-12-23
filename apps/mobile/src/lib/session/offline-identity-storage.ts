import { dataSealer } from '@/lib/seal/device';
import { sealedKeyValue } from '@/lib/seal/sealed-kv';
import { kv } from '@/lib/storage';

/**
 * Where the remembered profile (`offline-identity.ts`: display name and role codes) is kept: the kv store, sealed with the
 * device's data key (U-55), so the shred at sign-out makes any copy left on the disk unreadable. A clear value written by a
 * build before U-55 is read once and written back sealed, so a teacher who updates the app while offline still opens it.
 */
export const offlineIdentityStorage = sealedKeyValue(kv, dataSealer, { clearValues: 'convert' });
