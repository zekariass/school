import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import { createBody, draftOf, floorFor, isValid, newDraft, priceProblemOf, serviceOf, serviceProblems, switchAvailable, timeOffBody, timeOffProblem, updateBody } from './service-form';
import type { ServiceView, ServicesView } from './types';

const DURATIONS = [30, 60];
const floors = [{ mediaFormat: 'VIDEO' as const, durationMinutes: 30, floorMinor: 500 }];

const online = () => ({ ...newDraft('ONLINE', DURATIONS), subjectIds: ['s1'], prices: [{ duration: 30, amount: '6.00' }, { duration: 60, amount: '' }] });

describe('a new online service', () => {
  it('has a row for every length the platform allows', () => {
    expect(newDraft('ONLINE', DURATIONS).prices).toEqual([{ duration: 30, amount: '' }, { duration: 60, amount: '' }]);
  });

  it('needs a subject and at least one price', () => {
    expect(serviceProblems(newDraft('ONLINE', DURATIONS), 2, floors).form).toEqual(['subjectsRequired', 'pricesRequired']);
    expect(isValid(serviceProblems(online(), 2, floors))).toBe(true);
  });

  it('marks an amount that is not an amount in the decimals of the currency', () => {
    const draft = { ...online(), prices: [{ duration: 30, amount: '6.005' }, { duration: 60, amount: 'abc' }] };
    expect(serviceProblems(draft, 2, floors).priceInvalid).toEqual([30, 60]);
    expect(serviceProblems({ ...draft, prices: [{ duration: 30, amount: '6.5' }] }, 0, floors).priceInvalid).toEqual([30]);
  });

  it('shows the floor before the API refuses: only an online price under it', () => {
    const low = { ...online(), prices: [{ duration: 30, amount: '4.99' }] };
    expect(serviceProblems(low, 2, floors).belowFloor).toEqual([30]);
    expect(serviceProblems({ ...low, prices: [{ duration: 30, amount: '5.00' }] }, 2, floors).belowFloor).toEqual([]);
    expect(floorFor(floors, 'AUDIO', 30)).toBeUndefined();
    expect(floorFor(floors, 'VIDEO', 30)).toBe(500);
    // a home lesson has no floor, and a draft without the API's floors never invents one
    expect(serviceProblems({ ...low, deliveryMode: 'HOME', locationIds: ['p'] }, 2, floors).belowFloor).toEqual([]);
    expect(serviceProblems(low, 2, undefined).belowFloor).toEqual([]);
  });

  it('keeps the limits of the API', () => {
    const draft = { ...online(), description: 'x'.repeat(1001), minNoticeHours: '721', bookingHorizonDays: '0', bufferMinutes: '121', subjectIds: Array.from({ length: 21 }, (_, i) => `s${i}`) };
    expect(serviceProblems(draft, 2, floors).form).toEqual(['subjectsMany', 'descriptionLong', 'noticeInvalid', 'horizonInvalid', 'bufferInvalid']);
  });

  it('needs a place for a home service, at most five', () => {
    const home = { ...newDraft('HOME', DURATIONS), subjectIds: ['s'], prices: [{ duration: 30, amount: '3' }] };
    expect(serviceProblems(home, 2, floors).form).toEqual(['placesRequired']);
    expect(serviceProblems({ ...home, locationIds: ['1', '2', '3', '4', '5', '6'] }, 2, floors).form).toEqual(['placesMany']);
    expect(serviceProblems({ ...home, travelDescription: 'x'.repeat(201), locationIds: ['1'] }, 2, floors).form).toEqual(['travelLong']);
  });
});

describe('what is sent to offer a service', () => {
  it('holds amounts in minor units, only the lengths priced, and leaves empty fields to the API\'s defaults', () => {
    expect(createBody({ ...online(), description: ' Maths help ' }, 2)).toEqual({
      deliveryMode: 'ONLINE',
      mediaFormat: 'VIDEO',
      description: 'Maths help',
      subjectIds: ['s1'],
      prices: [{ durationMinutes: 30, priceMinor: 600 }],
    });
  });

  it('sends the places and the travel note of a home service, and no media format', () => {
    const body = createBody({ ...newDraft('HOME', DURATIONS), subjectIds: ['s'], locationIds: ['p'], travelDescription: ' by bus ', ageGroups: ['PRIMARY'], minNoticeHours: '12', prices: [{ duration: 60, amount: '10' }] }, 2);
    expect(body).toEqual({ deliveryMode: 'HOME', subjectIds: ['s'], ageGroups: ['PRIMARY'], minNoticeHours: 12, locationIds: ['p'], travelDescription: 'by bus', prices: [{ durationMinutes: 60, priceMinor: 1000 }] });
  });
});

describe('what is sent to change a service', () => {
  const saved: ServiceView = {
    id: 'x',
    deliveryMode: 'ONLINE',
    mediaFormat: 'VIDEO',
    description: 'Old',
    subjects: [{ id: 's1' }],
    ageGroups: ['PRIMARY'],
    minNoticeHours: 12,
    bookingHorizonDays: 30,
    bufferMinutes: 10,
    prices: [{ durationMinutes: 30, priceMinor: 600, currencyCode: 'XTS' }],
  };
  const start = () => draftOf(saved, DURATIONS, 'XTS', 2);

  it('reads a saved service back as the amounts a person typed', () => {
    expect(start().prices).toEqual([{ duration: 30, amount: '6.00' }, { duration: 60, amount: '' }]);
    expect(draftOf({ ...saved, prices: [{ durationMinutes: 30, priceMinor: 600 }] }, DURATIONS, 'XTS', 0).prices[0]).toEqual({ duration: 30, amount: '600' });
  });

  it('is nothing when nothing changed', () => {
    expect(updateBody(start(), saved, 'XTS', 2)).toBeNull();
  });

  it('holds only the changes, replaces a whole list and clears what was emptied', () => {
    expect(updateBody({ ...start(), description: '' }, saved, 'XTS', 2)).toEqual({ clearDescription: true });
    expect(updateBody({ ...start(), subjectIds: ['s2', 's1'] }, saved, 'XTS', 2)).toEqual({ subjectIds: ['s2', 's1'] });
    expect(updateBody({ ...start(), ageGroups: [] }, saved, 'XTS', 2)).toEqual({ clearAgeGroups: true });
    expect(updateBody({ ...start(), minNoticeHours: '24' }, saved, 'XTS', 2)).toEqual({ minNoticeHours: 24 });
    expect(updateBody({ ...start(), prices: [{ duration: 30, amount: '7' }, { duration: 60, amount: '12' }] }, saved, 'XTS', 2)).toEqual({
      prices: [{ durationMinutes: 30, priceMinor: 700 }, { durationMinutes: 60, priceMinor: 1200 }],
    });
  });
});

describe('the page', () => {
  const view = (homeEnabled: boolean): ServicesView => ({ homeEnabled, services: [{ id: '1', deliveryMode: 'HOME' }] });

  it('finds the service of a mode', () => {
    expect(serviceOf(view(true), 'HOME')?.id).toBe('1');
    expect(serviceOf(view(true), 'ONLINE')).toBeUndefined();
  });

  it('turns the group switches off, home only where it is open and there is a place', () => {
    expect(switchAvailable('INDIVIDUAL_ONLINE', view(false), 0)).toBe(true);
    expect(switchAvailable('INDIVIDUAL_HOME', view(false), 2)).toBe(false);
    expect(switchAvailable('INDIVIDUAL_HOME', view(true), 0)).toBe(false);
    expect(switchAvailable('INDIVIDUAL_HOME', view(true), 1)).toBe(true);
    expect(switchAvailable('GROUP_ONLINE', view(true), 1)).toBe(false);
    expect(switchAvailable('GROUP_HOME', view(true), 1)).toBe(false);
  });
});

describe('the API\'s price refusals', () => {
  const problem = (extra: Record<string, unknown>) => new ApiRequestError(422, { code: 'tutoring.price_below_floor', status: 422, title: 't', type: 'about:blank', ...extra });

  it('are read with the amounts the API announced', () => {
    expect(priceProblemOf(problem({ floorMinor: 500, durationMinutes: 30, currencyCode: 'XTS' }))).toEqual({ code: 'tutoring.price_below_floor', floorMinor: 500, durationMinutes: 30, currencyCode: 'XTS' });
    expect(priceProblemOf(problem({ code: 'tutoring.fx_rate_missing' }))).toEqual({ code: 'tutoring.fx_rate_missing' });
  });

  it('are nothing for any other error', () => {
    expect(priceProblemOf(problem({ code: 'tutor.service_exists' }))).toBeNull();
    expect(priceProblemOf(new ApiRequestError(500))).toBeNull();
    expect(priceProblemOf(new Error('x'))).toBeNull();
  });
});

describe('time off', () => {
  const today = '2026-12-10';
  const day = { startsOn: '2026-12-12', endsOn: '2026-12-12', startTime: '', endTime: '' };

  it('is days off or one day\'s hours', () => {
    expect(timeOffProblem(day, today)).toBeNull();
    expect(timeOffProblem({ ...day, endsOn: '2026-12-20' }, today)).toBeNull();
    expect(timeOffProblem({ ...day, startTime: '09:00', endTime: '12:00' }, today)).toBeNull();
  });

  it('refuses a range that ends before it starts, ends in the past, or lasts over a year', () => {
    expect(timeOffProblem({ ...day, endsOn: '2026-12-11' }, today)).toBe('endBeforeStart');
    expect(timeOffProblem({ startsOn: '2026-12-01', endsOn: '2026-12-09', startTime: '', endTime: '' }, today)).toBe('pastDate');
    expect(timeOffProblem({ ...day, endsOn: '2028-01-01' }, today)).toBe('tooLong');
  });

  it('wants both times, on one day, in order', () => {
    expect(timeOffProblem({ ...day, startTime: '09:00' }, today)).toBe('windowBoth');
    expect(timeOffProblem({ ...day, endsOn: '2026-12-13', startTime: '09:00', endTime: '10:00' }, today)).toBe('windowOneDay');
    expect(timeOffProblem({ ...day, startTime: '10:00', endTime: '09:00' }, today)).toBe('windowOrder');
  });

  it('sends the times only when there are some', () => {
    expect(timeOffBody(day)).toEqual({ startsOn: '2026-12-12', endsOn: '2026-12-12' });
    expect(timeOffBody({ ...day, startTime: '09:00', endTime: '12:00' })).toEqual({ startsOn: '2026-12-12', endsOn: '2026-12-12', startTime: '09:00', endTime: '12:00' });
  });
});
