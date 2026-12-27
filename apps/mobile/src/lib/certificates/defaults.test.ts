import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { baseLanguage, certificateWords } from './defaults';

describe('certificateWords', () => {
  it('reads the catalog of the certificate language, not the app language', () => {
    const am = certificateWords('am');
    expect(am.catalogLanguage).toBe('am');
    expect(am.defaults.headline).toBe(messages.am.certificates.defaults.headline);
    expect(am.documentTitle).toBe(messages.am.certificates.defaults.documentTitle);
    const en = certificateWords('en');
    expect(en.defaults.headline).toBe('Certificate of Achievement');
    expect(en.defaults.headline).not.toBe(am.defaults.headline);
  });

  it('lays English under a language the app has no catalog for', () => {
    const om = certificateWords('om');
    expect(om.catalogLanguage).toBe('en');
    expect(om.defaults).toEqual({ headline: 'Certificate of Achievement', presented: 'This certificate is proudly presented to', earned: 'for earning the badge' });
    expect(om.awardedOn('1 May 2026')).toBe('Awarded on 1 May 2026');
  });

  it('puts the formatted date into the language\'s own sentence', () => {
    expect(certificateWords('en').awardedOn('1 May 2026')).toBe('Awarded on 1 May 2026');
    expect(certificateWords('am').awardedOn('X')).toContain('X');
    expect(certificateWords('am').awardedOn('X')).not.toContain('Awarded');
  });

  it('reads a regional tag as its language, in any case', () => {
    expect(baseLanguage('am-ET')).toBe('am');
    expect(baseLanguage(' AM_et ')).toBe('am');
    expect(certificateWords('am-ET').catalogLanguage).toBe('am');
  });

  it('gives a fixed document title that names nobody', () => {
    expect(certificateWords('en').documentTitle).toBe('Certificate');
  });
});
