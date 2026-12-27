import { describe, expect, it } from 'vitest';

import { certificateFixture } from './fixtures';
import { allOn, selectedCertificates, toggleOff } from './selection';

const a = certificateFixture({ studentId: 'a' });
const b = certificateFixture({ studentId: 'b' });
const c = certificateFixture({ studentId: 'c' });

describe('the holders of a class sheet', () => {
  it('are all on by default', () => {
    expect(selectedCertificates([a, b, c], new Set())).toEqual([a, b, c]);
    expect(allOn(new Set(), [a, b, c])).toBe(true);
  });
  it('can be switched off and on again, without changing the set it was given', () => {
    const off = toggleOff(new Set(), 'b');
    expect(selectedCertificates([a, b, c], off)).toEqual([a, c]);
    expect(allOn(off, [a, b, c])).toBe(false);
    const back = toggleOff(off, 'b');
    expect(selectedCertificates([a, b, c], back)).toEqual([a, b, c]);
    expect(off.has('b')).toBe(true);
  });
  it('shows a holder who appears later as on', () => {
    expect(selectedCertificates([a, b, c], toggleOff(new Set(), 'a'))).toEqual([b, c]);
  });
});
