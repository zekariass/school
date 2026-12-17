import { describe, expect, it } from 'vitest';

import { groupDisputeState } from './rules';

/** M47c: the family's report of a held class is shown as the API states it. */
describe('group session dispute state', () => {
  it('follows the API: none, open, or the outcome', () => {
    expect(groupDisputeState({})).toBe('none');
    expect(groupDisputeState({ dispute: { status: 'OPEN', reasonCode: 'OTHER' } })).toBe('open');
    expect(groupDisputeState({ dispute: { status: 'DECIDED', outcome: 'REFUNDED' } })).toBe('refunded');
    expect(groupDisputeState({ dispute: { status: 'DECIDED', outcome: 'COMPLETED' } })).toBe('completed');
  });
});
