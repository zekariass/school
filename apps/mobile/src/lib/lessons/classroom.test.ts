import { describe, expect, it, vi } from 'vitest';

import {
  BACKGROUND_GRACE_MS,
  CLIENT_PARAMS,
  MEETING_DEFAULTS,
  ROOM_MODULES,
  bindLeave,
  classroomReducer,
  createBackgroundGuard,
  isTerminalLeaveState,
  knownSeatRole,
  roomControls,
  roomOptions,
  type BackgroundTimers,
  type ClassroomPhase,
} from './classroom';

describe('what the room is started with', () => {
  it('has the camera and the microphone off until the person turns them on', () => {
    expect(MEETING_DEFAULTS).toEqual({ audio: false, video: false });
    expect(roomOptions('tok').defaults).toEqual({ audio: false, video: false });
  });

  it('starts the kit with every module that carries messages, files, polls, plugins, recordings or streams off', () => {
    expect(ROOM_MODULES).toMatchObject({ chat: false, poll: false, plugin: false, recording: false, livestream: false, connectedMeetings: false, tracing: false, devTools: { logs: false } });
    expect((Object.values(ROOM_MODULES) as unknown[]).filter((value) => value === true)).toEqual([]);
    expect(roomOptions('tok').modules).toBe(ROOM_MODULES);
  });

  it('carries the token once, in the one field the kit reads, and nothing else about the person', () => {
    expect(Object.keys(roomOptions('tok')).sort()).toEqual(['authToken', 'defaults', 'modules']);
    expect(roomOptions('tok').authToken).toBe('tok');
  });

  it('keeps no foreground service on Android and resets the client after leaving', () => {
    expect(CLIENT_PARAMS).toEqual({ resetOnLeave: true, keepAliveService: { enabled: false } });
  });
});

describe('what a seat may do in the room', () => {
  it('never offers chat, polls, files, plugins, screen sharing or recording to any seat', () => {
    for (const role of ['HOST', 'LEARNER', 'OBSERVER'] as const) {
      for (const format of ['VIDEO', 'AUDIO', undefined] as const) {
        const controls = roomControls(role, format);
        expect(controls).toMatchObject({ chat: false, polls: false, files: false, plugins: false, screenShare: false, recording: false, leave: true });
      }
    }
  });

  it('gives the host and the learner the microphone and the camera, and an audio lesson no camera', () => {
    expect(roomControls('HOST', 'VIDEO')).toMatchObject({ microphone: true, camera: true });
    expect(roomControls('LEARNER', 'VIDEO')).toMatchObject({ microphone: true, camera: true });
    expect(roomControls('LEARNER', undefined)).toMatchObject({ microphone: true, camera: true });
    expect(roomControls('HOST', 'AUDIO')).toMatchObject({ microphone: true, camera: false });
  });

  it('draws other people\'s video only in a video lesson (an audio lesson shows names only)', () => {
    expect(roomControls('HOST', 'VIDEO').showVideo).toBe(true);
    expect(roomControls('OBSERVER', 'VIDEO').showVideo).toBe(true);
    expect(roomControls('LEARNER', undefined).showVideo).toBe(true);
    for (const role of ['HOST', 'LEARNER', 'OBSERVER'] as const) expect(roomControls(role, 'AUDIO').showVideo).toBe(false);
  });

  it('lets an observer only watch', () => {
    expect(roomControls('OBSERVER', 'VIDEO')).toMatchObject({ microphone: false, camera: false });
  });

  it('reads an unknown role as the learner (the most limited speaking seat)', () => {
    expect(knownSeatRole('HOST')).toBe('HOST');
    expect(knownSeatRole('OBSERVER')).toBe('OBSERVER');
    expect(knownSeatRole('LEARNER')).toBe('LEARNER');
    expect(knownSeatRole('ADMIN')).toBe('LEARNER');
    expect(knownSeatRole(undefined)).toBe('LEARNER');
  });
});

describe('the screen states', () => {
  const run = (events: Parameters<typeof classroomReducer>[1][], from: ClassroomPhase = 'intro') => events.reduce(classroomReducer, from);

  it('walks intro, joining, connecting, in and left for the provider whose kit the app has', () => {
    expect(run([{ type: 'join' }])).toBe('joining');
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'REALTIMEKIT' }, kitAvailable: true }])).toBe('connecting');
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'REALTIMEKIT' }, kitAvailable: true }, { type: 'connected' }])).toBe('in');
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'REALTIMEKIT' }, kitAvailable: true }, { type: 'connected' }, { type: 'leave' }])).toBe('left');
  });

  it('shows a placeholder room straight away for the simulated provider', () => {
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'SIMULATED' }, kitAvailable: false }])).toBe('in');
  });

  it('says "update the app" when the kit is not in the installed app or the provider is not known', () => {
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'REALTIMEKIT' }, kitAvailable: false }])).toBe('update');
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'SOMETHING_NEW' }, kitAvailable: true }])).toBe('update');
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: {}, kitAvailable: true }])).toBe('update');
  });

  it('can try again after a failure, and a failure to connect is a failure', () => {
    expect(run([{ type: 'join' }, { type: 'joinFailed' }])).toBe('failed');
    expect(run([{ type: 'join' }, { type: 'joinFailed' }, { type: 'join' }])).toBe('joining');
    expect(run([{ type: 'join' }, { type: 'ticket', ticket: { provider: 'REALTIMEKIT' }, kitAvailable: true }, { type: 'connectFailed' }])).toBe('failed');
  });

  it('leaves from every state and never comes back to life after leaving', () => {
    for (const phase of ['intro', 'joining', 'connecting', 'in', 'failed', 'update'] as const) expect(classroomReducer(phase, { type: 'leave' })).toBe('left');
    for (const event of [{ type: 'join' }, { type: 'connected' }, { type: 'joinFailed' }, { type: 'connectFailed' }, { type: 'ticket', ticket: { provider: 'SIMULATED' }, kitAvailable: true }] as const) {
      expect(classroomReducer('left', event)).toBe('left');
    }
  });

  it('ignores an event that does not apply (no second join while joining, no ticket without a join)', () => {
    expect(classroomReducer('joining', { type: 'join' })).toBe('joining');
    expect(classroomReducer('in', { type: 'join' })).toBe('in');
    expect(classroomReducer('intro', { type: 'ticket', ticket: { provider: 'SIMULATED' }, kitAvailable: true })).toBe('intro');
    expect(classroomReducer('intro', { type: 'connected' })).toBe('intro');
  });
});

describe('leaving ends the seat exactly once, on every exit', () => {
  const setup = (leave: () => Promise<void> | void = () => undefined) => {
    const order: string[] = [];
    const meeting = {
      leave: vi.fn(() => {
        order.push('leave');
        return leave();
      }),
    };
    const hooks = {
      dropTicket: vi.fn(() => order.push('drop')),
      onLeft: vi.fn(() => order.push('left')),
    };
    return { meeting, hooks, order, bound: bindLeave(meeting, hooks) };
  };

  it('drops the token first, then ends the meeting, then tells the screen', () => {
    const { bound, order } = setup();
    bound.leave();
    expect(order).toEqual(['drop', 'leave', 'left']);
    expect(bound.left()).toBe(true);
  });

  it.each([
    ['the Leave button', (b: ReturnType<typeof bindLeave>) => b.leave()],
    ['the kit saying the room is left', (b: ReturnType<typeof bindLeave>) => b.leave()],
    ['the screen losing focus', (b: ReturnType<typeof bindLeave>) => b.leave()],
    ['the app staying in the background', (b: ReturnType<typeof bindLeave>) => b.leave()],
    ['the component going away', (b: ReturnType<typeof bindLeave>) => b.dispose()],
  ])('ends the meeting on %s', (_name, exit) => {
    const { bound, meeting, hooks } = setup();
    exit(bound);
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(hooks.dropTicket).toHaveBeenCalledTimes(1);
  });

  it('ends it once however many exits fire (the button, then the kit event, then the unmount)', () => {
    const { bound, meeting, hooks } = setup();
    bound.leave();
    bound.leave();
    bound.dispose();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(hooks.onLeft).toHaveBeenCalledTimes(1);
    expect(hooks.dropTicket).toHaveBeenCalledTimes(1);
  });

  it('ends the meeting when the component goes away, without telling a screen that is gone', () => {
    const { bound, meeting, hooks } = setup();
    bound.dispose();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
    expect(hooks.dropTicket).toHaveBeenCalledTimes(1);
    expect(hooks.onLeft).not.toHaveBeenCalled();
    bound.leave();
    expect(meeting.leave).toHaveBeenCalledTimes(1);
  });

  it('survives a kit that throws or rejects, and still drops the token and tells the screen', async () => {
    const throwing = setup(() => {
      throw new Error('boom');
    });
    expect(() => throwing.bound.leave()).not.toThrow();
    expect(throwing.hooks.dropTicket).toHaveBeenCalled();
    expect(throwing.hooks.onLeft).toHaveBeenCalled();

    const rejecting = setup(() => Promise.reject(new Error('nope')));
    expect(() => rejecting.bound.leave()).not.toThrow();
    await Promise.resolve();
    expect(rejecting.hooks.onLeft).toHaveBeenCalled();
  });

  it('treats a dropped connection and a switch of meeting as not leaving, and everything else as leaving', () => {
    expect(isTerminalLeaveState('disconnected')).toBe(false);
    expect(isTerminalLeaveState('connected-meeting')).toBe(false);
    for (const state of ['left', 'ended', 'kicked', 'rejected', 'failed', 'stageLeft', undefined]) expect(isTerminalLeaveState(state)).toBe(true);
  });
});

describe('the app in the background', () => {
  function clock() {
    let now = 1_000_000;
    let next = 1;
    const timers = new Map<number, { at: number; callback: () => void }>();
    const api: BackgroundTimers & { advance: (ms: number) => void; pending: () => number } = {
      now: () => now,
      setTimer: (callback, ms) => {
        const id = next++;
        timers.set(id, { at: now + ms, callback });
        return id;
      },
      clearTimer: (handle) => {
        timers.delete(handle as number);
      },
      advance: (ms) => {
        now += ms;
        for (const [id, timer] of [...timers]) {
          if (timer.at <= now) {
            timers.delete(id);
            timer.callback();
          }
        }
      },
      pending: () => timers.size,
    };
    return api;
  }

  it('gives the seat up after the grace in the background', () => {
    const timers = clock();
    const onExpire = vi.fn();
    const guard = createBackgroundGuard({ graceMs: BACKGROUND_GRACE_MS, timers, onExpire });
    guard.change('background');
    timers.advance(BACKGROUND_GRACE_MS - 1);
    expect(onExpire).not.toHaveBeenCalled();
    timers.advance(1);
    expect(onExpire).toHaveBeenCalledTimes(1);
  });

  it('keeps the seat through a short trip to the background', () => {
    const timers = clock();
    const onExpire = vi.fn();
    const guard = createBackgroundGuard({ graceMs: BACKGROUND_GRACE_MS, timers, onExpire });
    guard.change('background');
    timers.advance(5_000);
    guard.change('active');
    timers.advance(BACKGROUND_GRACE_MS * 2);
    expect(onExpire).not.toHaveBeenCalled();
    expect(timers.pending()).toBe(0);
  });

  it('gives the seat up on return when the phone stopped the app before the timer could fire', () => {
    const timers = clock();
    const onExpire = vi.fn();
    const guard = createBackgroundGuard({ graceMs: BACKGROUND_GRACE_MS, timers, onExpire });
    guard.change('background');
    // The timer never ran (the app was suspended): it is gone and only the clock moved.
    timers.clearTimer(1);
    timers.advance(BACKGROUND_GRACE_MS + 1);
    expect(onExpire).not.toHaveBeenCalled();
    guard.change('active');
    expect(onExpire).toHaveBeenCalledTimes(1);
  });

  it('does not count the transient inactive state as the background', () => {
    const timers = clock();
    const onExpire = vi.fn();
    const guard = createBackgroundGuard({ graceMs: BACKGROUND_GRACE_MS, timers, onExpire });
    guard.change('inactive');
    timers.advance(BACKGROUND_GRACE_MS * 3);
    guard.change('active');
    expect(onExpire).not.toHaveBeenCalled();
  });

  it('starts one timer however often it is told about the background, and clears it when disposed', () => {
    const timers = clock();
    const guard = createBackgroundGuard({ graceMs: BACKGROUND_GRACE_MS, timers, onExpire: vi.fn() });
    guard.change('background');
    guard.change('background');
    expect(timers.pending()).toBe(1);
    guard.dispose();
    expect(timers.pending()).toBe(0);
  });

  it('leaves for a grace short enough that nobody stays in a lesson unseen', () => {
    expect(BACKGROUND_GRACE_MS).toBeLessThanOrEqual(60_000);
  });
});
