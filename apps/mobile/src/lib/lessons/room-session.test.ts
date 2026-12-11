import { describe, expect, it, vi, type Mock } from 'vitest';

import type { RoomOptions } from './classroom';

import { createRoomSession, type JoinableMeeting } from './room-session';

interface Fake extends JoinableMeeting {
  leave: Mock<() => void>;
  join: Mock<() => Promise<void>>;
}

/** A promise that is settled by hand, so the test decides when the kit "finishes" starting or joining. */
function gate<T>() {
  let resolve!: (value: T) => void;
  let reject!: (error: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

function setup(over: { focused?: boolean } = {}) {
  const events: string[] = [];
  const meeting: Fake = { leave: vi.fn<() => void>(() => void events.push('meeting.leave')), join: vi.fn<() => Promise<void>>(async () => void events.push('meeting.join')) };
  const starting = gate<Fake | undefined>();
  let roomLeft: ((state: string | undefined) => void) | null = null;
  const stopListening = vi.fn();
  const deps = {
    isFocused: vi.fn(() => over.focused ?? true),
    start: vi.fn((_options: RoomOptions) => starting.promise),
    listen: vi.fn((_m: Fake, handler: (state: string | undefined) => void) => {
      roomLeft = handler;
      return stopListening;
    }),
    onTokenTaken: vi.fn(() => void events.push('token.taken')),
    onConnected: vi.fn(() => void events.push('connected')),
    onFailed: vi.fn(() => void events.push('failed')),
    onLeft: vi.fn(() => void events.push('left')),
  };
  const session = createRoomSession<Fake>(deps);
  return { session, deps, meeting, starting, events, stopListening, fireRoomLeft: (state?: string) => roomLeft?.(state) };
}

const flush = () => new Promise((resolve) => setTimeout(resolve, 0));

describe('the life of a seat', () => {
  it('hands the token to the kit once, drops the screen\'s copy, joins and reports connected', async () => {
    const { session, deps, meeting, starting, events } = setup();
    const begun = session.begin('secret');
    expect(deps.start).toHaveBeenCalledTimes(1);
    expect(deps.start.mock.calls[0]![0].authToken).toBe('secret');
    expect(deps.start.mock.calls[0]![0].defaults).toEqual({ audio: false, video: false });
    starting.resolve(meeting);
    await begun;
    expect(events).toEqual(['token.taken', 'meeting.join', 'connected']);
  });

  it('never hands a ticket to the kit from a screen that is not in front: the token is dropped and the screen is told it is left', async () => {
    const { session, deps, events } = setup({ focused: false });
    await session.begin('secret');
    expect(deps.start).not.toHaveBeenCalled();
    expect(events).toEqual(['token.taken', 'left']);
  });

  it('reports a failed start once, with no seat to leave', async () => {
    const { session, deps, starting } = setup();
    const begun = session.begin('t');
    starting.reject(new Error('x'));
    await begun;
    expect(deps.onFailed).toHaveBeenCalledTimes(1);
    expect(deps.onLeft).not.toHaveBeenCalled();
    starting.resolve(undefined);
  });

  it('reports a kit that declines to start as a failure', async () => {
    const { session, deps, starting } = setup();
    const begun = session.begin('t');
    starting.resolve(undefined);
    await begun;
    expect(deps.onFailed).toHaveBeenCalledTimes(1);
  });

  it('reports a failed join as a failure and ends the meeting it had', async () => {
    const { session, deps, meeting, starting } = setup();
    meeting.join.mockRejectedValueOnce(new Error('nope'));
    const begun = session.begin('t');
    starting.resolve(meeting);
    await begun;
    expect(deps.onFailed).toHaveBeenCalledTimes(1);
    expect(meeting.leave).toHaveBeenCalledTimes(1);
  });
});

describe('a leave is never lost', () => {
  it('a leave while the kit is still starting is acted on when the meeting exists: it is ended, never joined, never "connected"', async () => {
    const { session, deps, meeting, starting, events } = setup();
    const begun = session.begin('t');
    session.leave();
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
    starting.resolve(meeting);
    await begun;
    expect(meeting.join).not.toHaveBeenCalled();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(deps.onConnected).not.toHaveBeenCalled();
    expect(deps.onFailed).not.toHaveBeenCalled();
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
    expect(events.indexOf('left')).toBeLessThan(events.indexOf('meeting.leave'));
  });

  it('a leave while join() is pending ends the meeting once join finishes, and nothing is reported as connected', async () => {
    const { session, deps, meeting, starting } = setup();
    const joining = gate<void>();
    meeting.join.mockImplementationOnce(() => joining.promise);
    const begun = session.begin('t');
    starting.resolve(meeting);
    await flush();
    expect(meeting.join).toHaveBeenCalledTimes(1);
    session.leave();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
    joining.resolve();
    await begun;
    expect(deps.onConnected).not.toHaveBeenCalled();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
  });

  it('a join that fails after the person left is not a failure', async () => {
    const { session, deps, meeting, starting } = setup();
    const joining = gate<void>();
    meeting.join.mockImplementationOnce(() => joining.promise);
    const begun = session.begin('t');
    starting.resolve(meeting);
    await flush();
    session.leave();
    joining.reject(new Error('cancelled'));
    await begun;
    expect(deps.onFailed).not.toHaveBeenCalled();
  });

  it('a start that fails after the person left is not a failure either', async () => {
    const { session, deps, starting } = setup();
    const begun = session.begin('t');
    session.leave();
    starting.reject(new Error('x'));
    await begun;
    expect(deps.onFailed).not.toHaveBeenCalled();
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
  });

  it('a component that goes away during the start ends the meeting when it appears, without telling the gone screen', async () => {
    const { session, deps, meeting, starting } = setup();
    const begun = session.begin('t');
    session.dispose();
    starting.resolve(meeting);
    await begun;
    expect(meeting.join).not.toHaveBeenCalled();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(deps.onLeft).not.toHaveBeenCalled();
    expect(deps.onConnected).not.toHaveBeenCalled();
  });

  it('a component that goes away while connected ends the meeting once and stops listening', async () => {
    const { session, deps, meeting, starting, stopListening } = setup();
    const begun = session.begin('t');
    starting.resolve(meeting);
    await begun;
    session.dispose();
    session.dispose();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(stopListening).toHaveBeenCalled();
    expect(deps.onLeft).not.toHaveBeenCalled();
  });

  it('the Leave button, then the kit\'s own event, then the unmount end the meeting exactly once', async () => {
    const { session, deps, meeting, starting, fireRoomLeft } = setup();
    const begun = session.begin('t');
    starting.resolve(meeting);
    await begun;
    session.leave();
    fireRoomLeft('left');
    session.leave();
    session.dispose();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
  });

  it('a leave before anything ends nothing twice however often it is asked', () => {
    const { session, deps } = setup();
    session.leave();
    session.leave();
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
    expect(deps.onTokenTaken).toHaveBeenCalledTimes(1);
  });
});

describe('what the kit says about the room', () => {
  it('ends the seat when the kit says the room is over, but not for a dropped connection or a switch of meeting', async () => {
    const { session, deps, meeting, starting, fireRoomLeft } = setup();
    const begun = session.begin('t');
    starting.resolve(meeting);
    await begun;
    fireRoomLeft('disconnected');
    fireRoomLeft('connected-meeting');
    expect(meeting.leave).not.toHaveBeenCalled();
    fireRoomLeft('ended');
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(deps.onLeft).toHaveBeenCalledTimes(1);
  });
});
