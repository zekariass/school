import { describe, expect, it } from 'vitest';

import { BACKGROUND_ID, EMBLEM_ID, LOGO_ID, SIGNATURE_ID, certificateFixture } from './fixtures';
import { documentOf, imageRequests, modelOf, pagePoints, prepare } from './document';

const WITH_ART = certificateFixture(
  { school: { id: '33333333-3333-4333-8333-333333333333', name: 'Sample School', logoMediaId: LOGO_ID, timeZone: 'Africa/Addis_Ababa', calendarCode: 'GREGORIAN' } },
  { backgroundMediaId: BACKGROUND_ID, emblemMediaId: EMBLEM_ID, signatures: [{ name: 'A. Principal', title: 'Principal', artMediaId: SIGNATURE_ID }] },
);

describe('modelOf', () => {
  it('says the catalog sentences of the certificate language, with the date in the school\'s zone', () => {
    const model = modelOf(certificateFixture());
    expect(model.headline).toBe('Certificate of Achievement');
    expect(model.earned).toBe('for earning the badge');
    expect(model.dateLine).toBe('Awarded on December 23, 2026');
    expect(model.studentName).toBe('Sample Student');
  });

  it('uses the school\'s own texts where it wrote some, and Amharic defaults for an Amharic certificate', () => {
    expect(modelOf(certificateFixture({}, { texts: { headline: 'Well done' } })).headline).toBe('Well done');
    const am = modelOf(certificateFixture({ language: 'am' }));
    expect(am.headline).not.toBe('Certificate of Achievement');
    expect(am.headline.length).toBeGreaterThan(3);
  });

  it('prints no date line when the template hides the date', () => {
    const hidden = certificateFixture({}, { options: { showLogo: true, showSchoolName: true, showBadgeIcon: true, showBadgeDescription: false, showDate: false } });
    expect(modelOf(hidden).dateLine).toBeNull();
  });
});

describe('the pictures a certificate needs', () => {
  it('names the logo, the background, the emblem and the signatures, by kind', () => {
    expect(imageRequests(modelOf(WITH_ART))).toEqual([
      { mediaId: LOGO_ID, kind: 'logo' },
      { mediaId: BACKGROUND_ID, kind: 'background' },
      { mediaId: EMBLEM_ID, kind: 'emblem' },
      { mediaId: SIGNATURE_ID, kind: 'signature' },
    ]);
    expect(imageRequests(modelOf(certificateFixture()))).toEqual([]);
  });
});

describe('documentOf', () => {
  it('is one document, one certificate per sheet, with the pictures inline and the title fixed', () => {
    const second = { ...WITH_ART, studentId: '99999999-9999-4999-8999-999999999999', studentName: 'Other Student' };
    const prepared = prepare([WITH_ART, second]);
    const pictures = new Map<string, string | null>([
      [LOGO_ID, 'data:image/jpeg;base64,AAAA'],
      [BACKGROUND_ID, 'data:image/jpeg;base64,BBBB'],
      [EMBLEM_ID, null],
      [SIGNATURE_ID, 'data:image/jpeg;base64,CCCC'],
    ]);
    const html = documentOf(prepared, pictures);
    expect(html.startsWith('<!doctype html>')).toBe(true);
    expect(html.match(/<article class="cert"/g)).toHaveLength(2);
    expect(html).toContain('<title>Certificate</title>');
    expect(html).not.toMatch(/<title>[^<]*Student/);
    expect(html).toContain('Sample Student');
    expect(html).toContain('Other Student');
    expect(html).toContain('data:image/jpeg;base64,AAAA');
    expect(html).toContain('data:image/jpeg;base64,CCCC');
    // The emblem could not be fetched: the certificate still prints, without it.
    expect(html).not.toContain('class="cert__emblem"');
    expect(html).toContain('@page');
  });

  it('escapes what a school typed', () => {
    const hostile = certificateFixture({ studentName: '<script>alert(1)</script>' });
    const html = documentOf(prepare([hostile]), new Map());
    expect(html).not.toContain('<script>alert(1)</script>');
    expect(html).toContain('&lt;script&gt;');
  });

  it('writes the title in the certificate\'s language', () => {
    const html = documentOf(prepare([certificateFixture({ language: 'am' })]), new Map());
    expect(html).not.toContain('<title>Certificate</title>');
  });
});

describe('pagePoints', () => {
  it('gives the sheet in points for the PDF (72 per inch)', () => {
    expect(pagePoints(modelOf(certificateFixture()))).toEqual({ width: 842, height: 595 });
    expect(pagePoints(modelOf(certificateFixture({}, { pageSize: 'LETTER', orientation: 'PORTRAIT' })))).toEqual({ width: 612, height: 792 });
  });
});
