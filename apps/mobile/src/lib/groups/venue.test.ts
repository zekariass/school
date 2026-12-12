import { MutationObserver, QueryClient } from '@tanstack/query-core';
import { describe, expect, it } from 'vitest';

import { createCaptureLock } from '@/lib/payouts/capture';

import { VENUE_CAPTURE_KEY, VENUE_SHOWN_MS, dropsVenueIn, revealVenue, saveVenueThrough, shownForMs, toShownVenue, venueReadOptions, venueSaveOptions } from './venue';

/** The venue is a canary: it must never be found in the client's caches after the reveal has copied it and reset. */
const CANARY = 'Zz-Canary Lane 77, Gate 3 (venue canary)';

const settle = () => new Promise((resolve) => setTimeout(resolve, 5));
const everything = (client: QueryClient) => JSON.stringify([client.getMutationCache().getAll().map((mutation) => mutation.state), client.getQueryCache().getAll().map((query) => query.state)]);

/** A screenshot lock that records the order of events with the read. */
function recorder() {
  const log: string[] = [];
  const lock = createCaptureLock({ prevent: async (key) => void log.push(`prevent:${key}`), allow: async (key) => void log.push(`allow:${key}`) }, VENUE_CAPTURE_KEY);
  return { log, lock };
}

describe('reading a venue through the one-shot mutation', () => {
  const answer = { sectionId: 's', venue: CANARY, readableUntil: '2026-12-20T00:00:00Z' };

  it('leaves nothing in the query cache or the mutation cache after a success (a real MutationObserver)', async () => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, venueReadOptions(async () => answer));
    const { lock } = recorder();
    const result = await revealVenue({ lock, run: () => observer.mutate(), reset: () => observer.reset(), isCurrent: () => true });
    expect(result.kind).toBe('shown');
    // The copy the component keeps in its own state is the only holder.
    expect(result.kind === 'shown' ? result.shown.venue : '').toBe(CANARY);
    await settle();
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(client.getQueryCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
  });

  it('leaves nothing after a refusal, also when the error echoes the venue', async () => {
    const client = new QueryClient();
    const observer = new MutationObserver(client, venueReadOptions(async () => Promise.reject(new Error(`refused ${CANARY}`))));
    const { lock } = recorder();
    const result = await revealVenue({ lock, run: () => observer.mutate(), reset: () => observer.reset(), isCurrent: () => true });
    expect(result.kind).toBe('failed');
    await settle();
    expect(client.getMutationCache().getAll()).toEqual([]);
    expect(everything(client)).not.toContain('anary');
  });

  it('fails at once offline instead of waiting with its variables (networkMode always), and leaves nothing', async () => {
    const options = venueReadOptions(async () => answer);
    expect(options.networkMode).toBe('always');
    expect(options.gcTime).toBe(0);
    expect(options.retry).toBe(false);
    const client = new QueryClient();
    const observer = new MutationObserver(client, venueReadOptions(async () => Promise.reject(new TypeError('Network request failed'))));
    const { lock } = recorder();
    const result = await revealVenue({ lock, run: () => observer.mutate(), reset: () => observer.reset(), isCurrent: () => true });
    expect(result.kind).toBe('failed');
    await settle();
    expect(client.getMutationCache().getAll()).toEqual([]);
  });

  it('shows nothing for an answer without a venue', () => {
    expect(toShownVenue({})).toBeNull();
    expect(toShownVenue({ sectionId: 's', venue: '' })).toBeNull();
    expect(toShownVenue(answer)).toEqual({ venue: CANARY, readableUntil: '2026-12-20T00:00:00Z' });
  });
});

describe('protection comes before the venue (capture-before-mount ordering)', () => {
  it('turns screenshot protection on before the venue is asked for, and keeps it on while it is shown', async () => {
    const { lock, log } = recorder();
    const result = await revealVenue({
      lock,
      run: async () => {
        log.push('read');
        return { venue: CANARY };
      },
      reset: () => log.push('reset'),
      isCurrent: () => true,
    });
    expect(result.kind).toBe('shown');
    expect(log).toEqual([`prevent:${VENUE_CAPTURE_KEY}`, 'read', 'reset']);
    expect(lock.isHeld()).toBe(true);
    // Hiding gives it back, once.
    await lock.release();
    await lock.release();
    expect(log.filter((line) => line.startsWith('allow'))).toEqual([`allow:${VENUE_CAPTURE_KEY}`]);
  });

  it('fails closed: when protection cannot be turned on the venue is never asked for', async () => {
    let asked = false;
    const lock = createCaptureLock({ prevent: async () => Promise.reject(new Error('unavailable')), allow: async () => undefined }, VENUE_CAPTURE_KEY);
    const result = await revealVenue({
      lock,
      run: async () => {
        asked = true;
        return { venue: CANARY };
      },
      reset: () => undefined,
      isCurrent: () => true,
    });
    expect(result).toEqual({ kind: 'unprotected' });
    expect(asked).toBe(false);
  });

  it('gives protection back when nothing is shown: a refusal, an empty answer, or a screen that was left while the answer was on its way', async () => {
    for (const run of [async () => Promise.reject(new Error('refused')), async () => ({})]) {
      const { lock, log } = recorder();
      await revealVenue({ lock, run, reset: () => undefined, isCurrent: () => true });
      expect(log).toEqual([`prevent:${VENUE_CAPTURE_KEY}`, `allow:${VENUE_CAPTURE_KEY}`]);
    }
    const { lock, log } = recorder();
    const result = await revealVenue({ lock, run: async () => ({ venue: CANARY }), reset: () => undefined, isCurrent: () => false });
    // A late answer is dropped: it is never returned, so no screen can show it.
    expect(result).toEqual({ kind: 'dropped' });
    expect(JSON.stringify(result)).not.toContain('anary');
    expect(log).toEqual([`prevent:${VENUE_CAPTURE_KEY}`, `allow:${VENUE_CAPTURE_KEY}`]);
    expect(lock.isHeld()).toBe(false);
  });

  it('drops the answer when protection was given back while the read was on its way, even if the screen is still in front', async () => {
    // The person pressed Hide (or the app was put away) mid-read: `hide()` released the lock, but `isCurrent` is still true.
    const { lock, log } = recorder();
    const result = await revealVenue({
      lock,
      run: async () => {
        await lock.release();
        return { venue: CANARY };
      },
      reset: () => undefined,
      isCurrent: () => true,
    });
    expect(result).toEqual({ kind: 'dropped' });
    expect(JSON.stringify(result)).not.toContain('anary');
    expect(lock.isHeld()).toBe(false);
    expect(log).toEqual([`prevent:${VENUE_CAPTURE_KEY}`, `allow:${VENUE_CAPTURE_KEY}`]);
  });

  it('shows the venue only with the screen in front AND protection on', async () => {
    const { lock } = recorder();
    const result = await revealVenue({ lock, run: async () => ({ venue: CANARY }), reset: () => undefined, isCurrent: () => true });
    expect(result.kind).toBe('shown');
    expect(lock.isHeld()).toBe(true);
  });

  it('resets the mutation whatever happened, before anything is handed to the screen', async () => {
    for (const run of [async () => ({ venue: CANARY }), async () => Promise.reject(new Error('x'))]) {
      const { lock } = recorder();
      let resets = 0;
      await revealVenue({ lock, run, reset: () => resets++, isCurrent: () => true });
      expect(resets).toBe(1);
    }
  });
});

describe('giving a venue (the tutor)', () => {
  it('goes through a mutation that is reset after a success and after a failure, so the typed place never stays', async () => {
    for (const fail of [false, true]) {
      const client = new QueryClient();
      const observer = new MutationObserver(client, venueSaveOptions(async (venue: string) => (fail ? Promise.reject(new Error(`bad ${venue}`)) : { id: 'x' })));
      const result = await saveVenueThrough({ run: (venue) => observer.mutate(venue), reset: () => observer.reset() }, CANARY);
      expect(result.ok).toBe(!fail);
      await settle();
      expect(client.getMutationCache().getAll()).toEqual([]);
      expect(everything(client)).not.toContain('anary');
    }
  });

  it('fails at once offline and never retries', () => {
    const options = venueSaveOptions(async () => ({}));
    expect(options).toMatchObject({ gcTime: 0, retry: false, networkMode: 'always' });
  });
});

describe('how long and when a venue stays on the screen', () => {
  it('shows it for two minutes at most, less when its reading window closes sooner, and drops it with the app', () => {
    const now = Date.parse('2026-12-10T10:00:00Z');
    expect(VENUE_SHOWN_MS).toBe(2 * 60_000);
    expect(shownForMs(undefined, now)).toBe(VENUE_SHOWN_MS);
    expect(shownForMs('2026-12-10T10:00:30Z', now)).toBe(30_000);
    expect(shownForMs('2026-12-10T09:00:00Z', now)).toBe(0);
    expect(dropsVenueIn('active')).toBe(false);
    expect(dropsVenueIn('inactive')).toBe(true);
    expect(dropsVenueIn('background')).toBe(true);
  });
});
