import { describe, expect, it } from 'vitest';

import { isForOpenConversation } from '@/lib/messaging/notifications';
import { routeForPath } from '@/lib/notifications/routes';

import { inquiryIdFromPath } from './notifications';

const ID = '6d7d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed';
const OTHER = '7e8d6bcd-bbfd-4b2d-9b5d-ab8dfbbd4bed';
const HOME = '/(guardian)/home';

describe('inquiryIdFromPath', () => {
  it('reads the id of /tutor-inquiries/{id}', () => {
    expect(inquiryIdFromPath(`/tutor-inquiries/${ID}`)).toBe(ID);
  });
  it('rejects everything else', () => {
    for (const path of [`/tutor-inquiries/${ID}/x`, `/tutor-inquiries/${ID}?a=b`, '/tutor-inquiries', '/tutor-inquiries/blocks', `/messages/${ID}`, '', null, 3]) {
      expect(inquiryIdFromPath(path)).toBeNull();
    }
  });
});

describe('the three notification types open the conversation', () => {
  it.each(['TUTOR_INQUIRY_RECEIVED', 'TUTOR_INQUIRY_REPLY', 'TUTOR_INQUIRY_CLOSED'])('%s', (type) => {
    // the push carries the inquiry id and nothing else worth following: whatever else it names is not put in the route
    expect(routeForPath(`/tutor-inquiries/${ID}`, HOME, { type, inquiryId: ID, schoolId: OTHER, body: 'secret' })).toBe(`/tutor-inquiries/${ID}`);
    expect(routeForPath(`/tutor-inquiries/${ID}`, '/(teacher)/classes')).toBe(`/tutor-inquiries/${ID}`);
  });
  it('ignores a query or a hash, a bad id and a signed-out phone', () => {
    expect(routeForPath(`/tutor-inquiries/${ID}?text=hi#x`, HOME)).toBe(`/tutor-inquiries/${ID}`);
    expect(routeForPath('/tutor-inquiries/not-an-id', HOME)).toBeNull();
    expect(routeForPath(`/tutor-inquiries/${ID}`, null)).toBeNull();
  });
});

describe('the foreground banner', () => {
  it('stays quiet for the inquiry that is on screen only', () => {
    expect(isForOpenConversation({ path: `/tutor-inquiries/${ID}` }, ID)).toBe(true);
    expect(isForOpenConversation({ body: { path: `/tutor-inquiries/${ID}` } }, ID.toUpperCase())).toBe(true);
    expect(isForOpenConversation({ path: `/tutor-inquiries/${OTHER}` }, ID)).toBe(false);
    expect(isForOpenConversation({ path: `/tutor-inquiries/${ID}` }, null)).toBe(false);
  });
});
