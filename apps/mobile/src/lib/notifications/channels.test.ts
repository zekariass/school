import { describe, expect, it } from 'vitest';

import { channelSwitch } from './channels';

const post = [
  { channel: 'IN_APP', enabled: true, locked: true },
  { channel: 'PUSH', enabled: true, locked: false },
  { channel: 'EMAIL', enabled: false, locked: false },
];
const security = [
  { channel: 'IN_APP', enabled: true, locked: true },
  { channel: 'PUSH', enabled: true, locked: true },
  { channel: 'EMAIL', enabled: true, locked: true },
];
const announcement = [
  { channel: 'IN_APP', enabled: true, locked: true },
  { channel: 'PUSH', enabled: true, locked: false },
];

describe('channelSwitch', () => {
  it('shows e-mail off and free for an ordinary type', () => {
    expect(channelSwitch(post, 'EMAIL')).toEqual({ enabled: false, locked: false });
    expect(channelSwitch(post, 'PUSH')).toEqual({ enabled: true, locked: false });
  });

  it('shows the account-security notice as on and locked', () => {
    expect(channelSwitch(security, 'EMAIL')).toEqual({ enabled: true, locked: true });
  });

  it('shows no e-mail switch for a type the API does not offer it for', () => {
    expect(channelSwitch(announcement, 'EMAIL')).toBeNull();
    expect(channelSwitch(announcement, 'PUSH')).not.toBeNull();
  });
});
