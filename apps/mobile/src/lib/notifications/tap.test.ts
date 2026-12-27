import { describe, expect, it } from 'vitest';

import { decideTap, type TapResponse } from './tap';

const DEFAULT_ACTION = 'expo.modules.notifications.actions.DEFAULT';
const ID = '3f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b';

const tap = (data: unknown, over: Partial<TapResponse> = {}): TapResponse => ({
  actionIdentifier: DEFAULT_ACTION,
  identifier: 'n1',
  date: 1000,
  data,
  ...over,
});

const base = { enabled: true, homeRoute: '/(guardian)/home', handledKey: null, defaultActionIdentifier: DEFAULT_ACTION };

describe('decideTap', () => {
  it('ignores a missing response and any action but the tap itself', () => {
    expect(decideTap({ ...base, response: undefined })).toEqual({ action: 'ignore' });
    expect(decideTap({ ...base, response: null })).toEqual({ action: 'ignore' });
    expect(decideTap({ ...base, response: tap({ path: '/notifications' }, { actionIdentifier: 'dismiss' }) })).toEqual({ action: 'ignore' });
  });

  it('opens the screen of a tap that arrives while the app is up (foreground and background)', () => {
    expect(decideTap({ ...base, response: tap({ path: '/notifications', notificationId: ID }) })).toEqual({
      action: 'open',
      key: 'n1:1000',
      notificationId: ID,
      route: '/notifications',
    });
  });

  it('keeps a cold-start tap until the session and its role are known, then opens it', () => {
    const response = tap({ path: '/messages/9f2b8c1e-5d4a-4e0b-9a7c-1b2d3e4f5a6b', notificationId: ID });
    expect(decideTap({ ...base, enabled: false, homeRoute: null, response })).toEqual({ action: 'wait' });
    expect(decideTap({ ...base, enabled: true, homeRoute: null, response })).toEqual({ action: 'wait' });
    const later = decideTap({ ...base, response });
    expect(later).toMatchObject({ action: 'open', notificationId: ID });
  });

  it('handles each tap once', () => {
    const response = tap({ path: '/notifications' });
    expect(decideTap({ ...base, handledKey: 'n1:1000', response })).toEqual({ action: 'ignore' });
    expect(decideTap({ ...base, handledKey: 'n1:999', response })).toMatchObject({ action: 'open' });
  });

  it('opens nowhere for a path the app does not know, but still marks the notification read', () => {
    expect(decideTap({ ...base, response: tap({ path: '/some/unknown/screen', notificationId: ID }) })).toEqual({
      action: 'open',
      key: 'n1:1000',
      notificationId: ID,
      route: null,
    });
    expect(decideTap({ ...base, response: tap({ path: 'https://evil.example', notificationId: ID }) })).toMatchObject({ route: null });
  });

  it('accepts the data as the push service delivers it (a JSON string body)', () => {
    expect(decideTap({ ...base, response: tap({ body: JSON.stringify({ path: '/notifications', notificationId: ID }) }) })).toMatchObject({
      action: 'open',
      route: '/notifications',
      notificationId: ID,
    });
  });
});
