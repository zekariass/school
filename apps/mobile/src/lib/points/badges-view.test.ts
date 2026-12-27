import { describe, expect, it } from 'vitest';
import { badgesView } from './badges-view';

const badge = { badgeId: 'b1', name: 'Reading Champion' };
const ids = { schoolId: 's1', studentId: 'st1' };

describe('badgesView', () => {
  it('gives the badges and the certificate ids when the API allows printing', () => {
    expect(badgesView({ badges: [badge], certificatesAvailable: true }, ids)).toEqual({ badges: [badge], certificates: ids });
  });

  it('gives the badges without a certificate when the API does not allow it', () => {
    expect(badgesView({ badges: [badge], certificatesAvailable: false }, ids)).toEqual({ badges: [badge], certificates: undefined });
  });

  it('gives no certificate while an id is unknown', () => {
    expect(badgesView({ badges: [badge], certificatesAvailable: true }, { schoolId: undefined, studentId: 'st1' })?.certificates).toBeUndefined();
  });

  it('shows nothing without an answer or without a badge', () => {
    expect(badgesView(undefined, ids)).toBeNull();
    expect(badgesView({ badges: [], certificatesAvailable: true }, ids)).toBeNull();
  });
});
