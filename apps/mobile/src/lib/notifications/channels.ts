/** The channels of one notification type as `GET /me/notification-preferences` returns them. */
export type ChannelView = { channel: string; enabled: boolean; locked: boolean };

export type ChannelSwitch = { enabled: boolean; locked: boolean };

/**
 * The switch of one channel of a type, or null when the API does not offer that channel for the type (no EMAIL entry: the type is
 * never e-mailed through the generic channel, so the screen shows no e-mail switch). Nothing is derived: `locked` and `enabled`
 * are the API's (the account-security notices are on and locked; everything else is off until the person switches it on).
 */
export function channelSwitch(channels: readonly ChannelView[], channel: 'PUSH' | 'EMAIL'): ChannelSwitch | null {
  const found = channels.find((c) => c.channel === channel);
  return found ? { enabled: found.enabled, locked: found.locked } : null;
}
