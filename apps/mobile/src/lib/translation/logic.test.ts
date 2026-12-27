import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { isPersistableTranslationQuery, translationCapabilitiesKey } from './keys';
import { areaOn, failureOf, fromItemView, fromTextView, labelOf, providerKey, targetLanguages } from './logic';

// Fixture languages only: the app takes them from the API (the school country's list), never from code.
const caps = {
  provider: 'google',
  languages: ['xa', 'xb', 'xc-YY'],
  defaultLanguage: 'xb',
  areas: { feed: true, messaging: false, announcements: true, calendar: true, assignments: true },
};

describe('where Translate is offered', () => {
  it('only for an area the API reports on, and never without a provider', () => {
    expect(areaOn(caps, 'feed')).toBe(true);
    expect(areaOn(caps, 'messaging')).toBe(false);
    expect(areaOn({ ...caps, provider: null }, 'feed')).toBe(false);
    expect(areaOn(undefined, 'feed')).toBe(false);
    expect(targetLanguages({ ...caps, provider: null }, 'feed')).toEqual([]);
    expect(targetLanguages(caps, 'messaging')).toEqual([]);
  });

  it("offers the country's languages without the text's own, the reader's default first", () => {
    expect(targetLanguages(caps, 'feed')).toEqual(['xb', 'xa', 'xc-YY']);
    expect(targetLanguages(caps, 'feed', 'xb')).toEqual(['xa', 'xc-YY']);
    expect(targetLanguages(caps, 'feed', 'XC')).toEqual(['xb', 'xa']);
    expect(targetLanguages({ ...caps, defaultLanguage: 'zz' }, 'feed')).toEqual(['xa', 'xb', 'xc-YY']);
  });
});

describe('the label of a translation', () => {
  it("says a person's translation is the school's", () => {
    expect(labelOf({ machineTranslated: false, provider: null, sourceLanguage: 'xa' })).toEqual({ kind: 'human' });
  });

  it("names the provider (the answer's, else the school's) and the detected language", () => {
    expect(labelOf({ machineTranslated: true, provider: 'openai', sourceLanguage: 'xa' })).toEqual({ kind: 'from', sourceLanguage: 'xa', provider: 'openai' });
    expect(labelOf({ machineTranslated: true, provider: null, sourceLanguage: null }, 'google')).toEqual({ kind: 'machine', provider: 'google' });
    expect(providerKey('Something-else')).toBe('other');
    expect(providerKey(undefined)).toBe('other');
  });

  it('reads both answer shapes', () => {
    expect(fromTextView({ text: 'T', targetLanguage: 'xa', cached: true } as never)).toMatchObject({ body: 'T', machineTranslated: true });
    expect(fromItemView({ title: 'A', body: null, targetLanguage: 'xa', machineTranslated: false })).toMatchObject({ title: 'A', body: null, machineTranslated: false });
  });
});

describe('a failed translation', () => {
  it("shows the API's sentence and the seconds to wait after a 429", () => {
    const limited = new ApiRequestError(429, { type: 'about:blank', title: 'T', status: 429, detail: 'Too many', code: 'translation.rate_limited' } as never, { retryAfterSeconds: 30 });
    expect(failureOf(limited)).toEqual({ detail: 'Too many', retryAfter: 30 });
    const down = new ApiRequestError(503, { type: 'about:blank', title: 'T', status: 503, detail: 'Not now' } as never, { retryAfterSeconds: 30 });
    expect(failureOf(down)).toEqual({ detail: 'Not now', retryAfter: null });
    expect(failureOf(new Error('offline'))).toEqual({ detail: null, retryAfter: null });
  });
});

describe('what is kept on the phone', () => {
  it('keeps nothing of translation in the persisted cache', () => {
    expect(isPersistableTranslationQuery(translationCapabilitiesKey('s1'))).toBe(false);
    expect(isPersistableTranslationQuery(['other'])).toBe(true);
  });
});
