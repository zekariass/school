import { createTranslator } from 'use-intl/core';
import { describe, expect, it } from 'vitest';

import { messages } from '@school/i18n';

import { catalogWithFallback, messageFallback, missingKeys, overlayMessages, type MessageTree } from './catalog';

const english: MessageTree = {
  nav: { classes: 'Classes', messages: 'Messages' },
  mobile: { feed: { title: 'Feed', empty: 'Nothing yet' }, greeting: 'Hello {name}' },
};

describe('overlayMessages', () => {
  it('keeps English for every message a language has not translated', () => {
    const partial: MessageTree = { nav: { classes: 'Klassen' }, mobile: { feed: { title: 'Futter' } } };
    expect(overlayMessages(english, partial)).toEqual({
      nav: { classes: 'Klassen', messages: 'Messages' },
      mobile: { feed: { title: 'Futter', empty: 'Nothing yet' }, greeting: 'Hello {name}' },
    });
  });

  it('treats an empty or blank translation as missing', () => {
    expect(overlayMessages(english, { nav: { classes: '', messages: '  ' } })).toEqual(english);
  });

  it('changes neither argument and ignores branches English does not have as messages', () => {
    const before = JSON.stringify(english);
    const result = overlayMessages(english, { extra: { only: 'here' } });
    expect(JSON.stringify(english)).toBe(before);
    expect(result).toHaveProperty('extra.only', 'here');
  });
});

describe('a partly translated language shows English, never a key', () => {
  const catalogs = { xx: { nav: { classes: 'Xclasses' } } as MessageTree };
  const merged = catalogWithFallback('xx', english, catalogs);
  const errors: unknown[] = [];
  const t = createTranslator({
    locale: 'en',
    messages: merged as never,
    onError: (error: unknown) => errors.push(error),
    getMessageFallback: messageFallback,
  } as never) as unknown as (key: string, values?: Record<string, string>) => string;

  it('uses the language where it has the message and English where it has not', () => {
    expect(t('nav.classes')).toBe('Xclasses');
    expect(t('nav.messages')).toBe('Messages');
    expect(t('mobile.feed.empty')).toBe('Nothing yet');
    expect(t('mobile.greeting', { name: 'Sara' })).toBe('Hello Sara');
    expect(errors).toEqual([]);
  });

  it('renders nothing (not the key) for a key neither catalog has', () => {
    const result = t('mobile.feed.doesNotExist');
    expect(result).toBe('');
    expect(result).not.toContain('mobile');
  });

  it('builds a language once', () => {
    expect(catalogWithFallback('xx', english, catalogs)).toBe(merged);
  });
});

describe('the shipped catalogs', () => {
  it('Amharic is complete today, so nothing falls back yet', () => {
    expect(missingKeys(messages.en as MessageTree, messages.am as MessageTree)).toEqual([]);
  });

  it('missingKeys lists what a translator still has to do', () => {
    expect(missingKeys(english, { nav: { classes: 'x' } })).toEqual(['nav.messages', 'mobile.feed.title', 'mobile.feed.empty', 'mobile.greeting']);
  });

  it('the catalog for English is English itself', () => {
    expect(catalogWithFallback('en', messages.en as MessageTree, { am: messages.am as MessageTree })).toEqual(messages.en);
  });

  it('a language with a missing key still resolves it from English (the real catalogs, one key removed)', () => {
    const am = JSON.parse(JSON.stringify(messages.am)) as MessageTree;
    delete (am['nav'] as MessageTree)['classes'];
    const merged = catalogWithFallback('am-test', messages.en as MessageTree, { 'am-test': am }) as MessageTree;
    expect((merged['nav'] as MessageTree)['classes']).toBe((messages.en.nav as MessageTree)['classes']);
    expect((merged['nav'] as MessageTree)['messages']).toBe((messages.am.nav as MessageTree)['messages']);
  });
});
