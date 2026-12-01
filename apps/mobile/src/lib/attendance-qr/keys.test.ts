import { describe, expect, it } from 'vitest';

import { isPersistableQuery } from '@/lib/query/persistence';

import { ATTENDANCE_QR_ROOT, isPersistableAttendanceQrQuery, methodsKey, sessionKey } from './keys';

describe('QR check-in query keys', () => {
  it('every key sits under one private root and carries ids only', () => {
    for (const key of [methodsKey('school-1'), sessionKey('school-1', 'session-1')]) {
      expect(key[0]).toBe(ATTENDANCE_QR_ROOT);
      expect(JSON.stringify(key)).not.toMatch(/token|code|payload/i);
    }
  });

  it('keeps a session and its live list (children and staff names) out of the persisted cache', () => {
    expect(isPersistableAttendanceQrQuery(sessionKey('s', 'x'))).toBe(false);
    expect(isPersistableAttendanceQrQuery(methodsKey('s'))).toBe(false);
    expect(isPersistableAttendanceQrQuery(['classes', 'mine'])).toBe(true);
  });

  it('and the one predicate the app persists with refuses them too', () => {
    expect(isPersistableQuery(sessionKey('s', 'x'))).toBe(false);
    expect(isPersistableQuery(methodsKey('s'))).toBe(false);
  });
});
