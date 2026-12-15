import { describe, expect, it } from 'vitest';

import { availableDaysSummary, bookingBlock, cardKinds, cardSubjects, defaultService, firstWithMore, isLongText, groupByLevel, individualServices, lowestPrice, pricesByLength, serviceKind, splitQualifications, tutorShareUrl } from './lessons';

const ID = '0b0a3b34-6f7a-4f5e-9a1f-5a1d9a3f2c11';

describe('the kinds of lesson', () => {
  it('are online with video, online with audio, or at home', () => {
    expect(serviceKind({ deliveryMode: 'ONLINE', mediaFormat: 'VIDEO' })).toBe('ONLINE_VIDEO');
    expect(serviceKind({ deliveryMode: 'ONLINE', mediaFormat: 'AUDIO' })).toBe('ONLINE_AUDIO');
    expect(serviceKind({ deliveryMode: 'HOME' })).toBe('HOME');
  });

  it('are listed once, in a fixed order, individual lessons only', () => {
    expect(
      cardKinds([
        { deliveryMode: 'HOME', teachingType: 'INDIVIDUAL' },
        { deliveryMode: 'ONLINE', mediaFormat: 'AUDIO', teachingType: 'INDIVIDUAL' },
        { deliveryMode: 'ONLINE', mediaFormat: 'VIDEO', teachingType: 'GROUP' },
        { deliveryMode: 'ONLINE', mediaFormat: 'AUDIO', teachingType: 'INDIVIDUAL' },
      ]),
    ).toEqual(['ONLINE_AUDIO', 'HOME']);
    expect(cardKinds(undefined)).toEqual([]);
  });
});

describe('prices', () => {
  it('are shown shortest lesson first, none dropped', () => {
    expect(pricesByLength([{ durationMinutes: 60, priceMinor: 900 }, { durationMinutes: 30, priceMinor: 500 }]).map((p) => p.durationMinutes)).toEqual([30, 60]);
  });

  it('start from the cheapest lesson of one currency', () => {
    const low = lowestPrice([
      { prices: [{ durationMinutes: 60, priceMinor: 900, currencyCode: 'XTS' }] },
      { prices: [{ durationMinutes: 30, priceMinor: 500, currencyCode: 'XTS' }, { durationMinutes: 30, priceMinor: 1, currencyCode: 'XXX' }] },
    ]);
    expect(low).toEqual({ durationMinutes: 30, priceMinor: 500, currencyCode: 'XTS' });
    expect(lowestPrice([])).toBeUndefined();
  });
});

describe('services', () => {
  it('leave out group classes and open on a bookable one', () => {
    const services = [{ teachingType: 'GROUP' as const, canBook: true }, { teachingType: 'INDIVIDUAL' as const, canBook: false }, { teachingType: 'INDIVIDUAL' as const, canBook: true }];
    expect(individualServices(services)).toHaveLength(2);
    expect(defaultService(individualServices(services))).toBe(services[2]);
    expect(defaultService([services[1]!])).toBe(services[1]);
    expect(defaultService([])).toBeUndefined();
  });

  it('say why Continue is off: the tutor or the marketplace cannot be booked, or booking opens soon', () => {
    expect(bookingBlock({ canBook: false })).toBe('cannotBook');
    expect(bookingBlock({ canBook: true })).toBeNull();
    expect(bookingBlock(undefined)).toBe('cannotBook');
  });

  it('names the reason the API gives, whatever canBook says', () => {
    for (const reason of ['MARKETPLACE_OFF', 'MINORS_REQUIREMENTS_MISSING', 'SERVICE_PAUSED', 'PAYMENTS_OFF'] as const) {
      expect(bookingBlock({ canBook: false, bookingUnavailableReason: reason })).toBe(reason);
    }
    expect(bookingBlock({ canBook: false, bookingUnavailableReason: 'SOMETHING_NEW' as never })).toBe('cannotBook');
  });
});

describe('subjects by level', () => {
  const levels = [
    { id: 'l7', name: { en: 'Grade 7' }, sequence: 7, versionId: 'v' },
    { id: 'l8', name: { en: 'Grade 8' }, sequence: 8, versionId: 'v' },
    { id: 'l9', name: { en: 'Grade 9' }, sequence: 9, versionId: 'v' },
  ];

  it('puts a subject under every level of its range, in level order', () => {
    const { groups, withoutLevel } = groupByLevel(
      [
        { name: 'Maths', curriculumSubject: { id: 's' }, levelFrom: { id: 'l7', name: { en: 'Grade 7' }, sequence: 7 }, levelTo: { id: 'l9', name: { en: 'Grade 9' }, sequence: 9 } },
        { name: 'Reading', levelFrom: { id: 'l8', name: { en: 'Grade 8' }, sequence: 8 } },
        { name: 'Chess' },
      ],
      levels,
      () => 'v',
      'en',
    );
    expect(groups.map((g) => [g.name, g.subjects])).toEqual([
      ['Grade 7', ['Maths']],
      ['Grade 8', ['Maths', 'Reading']],
      ['Grade 9', ['Maths']],
    ]);
    expect(withoutLevel).toEqual(['Chess']);
  });
});

describe('qualifications', () => {
  it('split into education and certifications, keeping the API\'s order', () => {
    const { education, certifications } = splitQualifications([{ type: 'CERTIFICATE', title: 'a' }, { type: 'DEGREE', title: 'b' }, { type: 'TEACHING_LICENSE', title: 'c' }, { type: 'DIPLOMA', title: 'd' }]);
    expect(education.map((q) => q.title)).toEqual(['b', 'd']);
    expect(certifications.map((q) => q.title)).toEqual(['a', 'c']);
  });
});

describe('the shared link', () => {
  it('holds only the site address, the language and the tutor id', () => {
    expect(tutorShareUrl('https://school.example', 'en', ID)).toBe(`https://school.example/en/tutor-directory/${ID}`);
    expect(tutorShareUrl('https://school.example/', 'am', ID)).toBe(`https://school.example/am/tutor-directory/${ID}`);
    expect(tutorShareUrl(' http://192.168.1.5:3100 ', 'en', ID)).toBe(`http://192.168.1.5:3100/en/tutor-directory/${ID}`);
  });

  it('is not offered without a usable address, language or id', () => {
    expect(tutorShareUrl(undefined, 'en', ID)).toBeNull();
    expect(tutorShareUrl('', 'en', ID)).toBeNull();
    expect(tutorShareUrl('javascript:alert(1)', 'en', ID)).toBeNull();
    expect(tutorShareUrl('https://school.example/path?x=1', 'en', ID)).toBeNull();
    expect(tutorShareUrl('https://school.example', 'en/../x', ID)).toBeNull();
    expect(tutorShareUrl('https://school.example', 'en', 'not-an-id')).toBeNull();
    expect(tutorShareUrl('https://school.example', 'en', undefined)).toBeNull();
  });
});

describe('the card\'s grades and days', () => {
  it('writes each subject with the levels the tutor linked, else the plain names', () => {
    const levelFrom = { id: 'a', name: { en: 'Grade 7' }, sequence: 7 };
    const levelTo = { id: 'b', name: { en: 'Grade 9' }, sequence: 9 };
    expect(cardSubjects({ subjectLevels: [{ name: 'Maths', levelFrom, levelTo }, { name: 'Reading', levelFrom, levelTo: levelFrom }, { name: 'Chess' }], subjects: ['x'] }, 'en')).toEqual([
      { name: 'Maths', from: 'Grade 7', to: 'Grade 9' },
      { name: 'Reading', from: 'Grade 7', to: '' },
      { name: 'Chess', from: '', to: '' },
    ]);
    expect(cardSubjects({ subjects: ['Maths', 'Art'] }, 'en')).toEqual([{ name: 'Maths', from: '', to: '' }, { name: 'Art', from: '', to: '' }]);
  });

  it('summarises the ISO days: real ones, once, in week order, and every day', () => {
    expect(availableDaysSummary([6, 3, 3, 0, 9])).toEqual({ all: false, days: [3, 6] });
    expect(availableDaysSummary([1, 2, 3, 4, 5, 6, 7])).toEqual({ all: true, days: [1, 2, 3, 4, 5, 6, 7] });
    expect(availableDaysSummary(undefined)).toEqual({ all: false, days: [] });
  });
});

describe('a compact list', () => {
  it('keeps the first items and counts the rest', () => {
    expect(firstWithMore(['a', 'b', 'c', 'd'], 2)).toEqual({ shown: ['a', 'b'], more: 2 });
    expect(firstWithMore(['a', 'b'], 2)).toEqual({ shown: ['a', 'b'], more: 0 });
    expect(firstWithMore([], 2)).toEqual({ shown: [], more: 0 });
    expect(firstWithMore(['a'], 0)).toEqual({ shown: [], more: 1 });
  });
});

describe('folding a long text', () => {
  it('folds only a long text or one with many line breaks', () => {
    expect(isLongText(undefined)).toBe(false);
    expect(isLongText('Short bio.')).toBe(false);
    expect(isLongText('x'.repeat(240))).toBe(false);
    expect(isLongText('x'.repeat(241))).toBe(true);
    expect(isLongText('a\nb\nc\nd')).toBe(false);
    expect(isLongText('a\nb\nc\nd\ne')).toBe(true);
  });
});
