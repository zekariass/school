import { describe, expect, it } from 'vitest';

import { safetyLine } from './safety';

describe('safetyLine', () => {
  it('shows the countrys text exactly as the API sent it (trimmed)', () => {
    expect(safetyLine({ countryPending: false, country: 'XX', infoPending: false, text: '  Call the helpline.\n' })).toEqual({
      kind: 'text',
      text: 'Call the helpline.',
    });
  });

  it('waits while the country or its text is being asked for', () => {
    expect(safetyLine({ countryPending: true })).toEqual({ kind: 'loading' });
    expect(safetyLine({ countryPending: false, country: 'XX', infoPending: true })).toEqual({ kind: 'loading' });
  });

  it('falls back to the generic sentence when the call failed, the country has no text or no country is known', () => {
    expect(safetyLine({ countryPending: false, country: 'XX', infoPending: false, text: null })).toEqual({ kind: 'fallback' });
    expect(safetyLine({ countryPending: false, country: 'XX', infoPending: false, text: '   ' })).toEqual({ kind: 'fallback' });
    expect(safetyLine({ countryPending: false, country: null, infoPending: false })).toEqual({ kind: 'fallback' });
  });
});
