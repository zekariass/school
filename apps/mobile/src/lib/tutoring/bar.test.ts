import { describe, expect, it } from 'vitest';

import { barLayout } from './bar';

describe('the bar of a tutor profile', () => {
  it('books online lessons, with a compact message', () => {
    expect(barLayout({ online: true, home: false, canMessage: true })).toBe('online');
    expect(barLayout({ online: true, home: false, canMessage: false })).toBe('online');
  });

  it('asks for a home lesson when that is the only service', () => {
    expect(barLayout({ online: false, home: true, canMessage: false })).toBe('home');
    expect(barLayout({ online: false, home: true, canMessage: true })).toBe('home');
  });

  it('folds the home request and the message into "More options" when both kinds are offered', () => {
    expect(barLayout({ online: true, home: true, canMessage: true })).toBe('both');
    expect(barLayout({ online: true, home: true, canMessage: false })).toBe('both');
  });

  it('keeps a bar for the message alone, and none when there is nothing to do', () => {
    expect(barLayout({ online: false, home: false, canMessage: true })).toBe('message');
    expect(barLayout({ online: false, home: false, canMessage: false })).toBe('none');
  });
});
