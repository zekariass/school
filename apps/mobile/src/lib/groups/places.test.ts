import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  VENUE_LIMITS,
  areaNameOf,
  canPublishHome,
  canRequest,
  cancelKind,
  defaultHomeArea,
  deliveryOf,
  homeAreaOptions,
  homePriceLine,
  isHomeClass,
  knownClosedBy,
  knownPlaceReason,
  knownPlaceStatus,
  placeActions,
  placeBody,
  placeCounts,
  placeParams,
  placeProblemOf,
  placeSendsBackToTimes,
  placeTone,
  placesAreOff,
  requestStateAfter,
  rosterActions,
  venueEditable,
  venueProblem,
  venueToSend,
} from './places';
import { EMPTY_CLASS, EMPTY_GROUP_FILTERS, activeGroupFilters, classProblems, draftOfClass, toClassCreate, toClassUpdate, toGroupParams, type ClassDraft } from './rules';
import { FAMILY_PLACE_REASONS, PLACE_STATUSES, TUTOR_PLACE_REASONS, type ClassMine } from './types';

const ID = '3f9c2a10-1d2e-4b7a-9c11-0a1b2c3d4e5f';
const AREA = '0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70';
const SUBJECT = '0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f71';

const problem = (status: number, code?: string) => new ApiRequestError(status, code ? ({ type: 'about:blank', title: 'x', status, code } as never) : undefined);

describe('requesting a place in a class at a home (D66: no money, the tutor answers)', () => {
  it('sends ids only: the learner and the weekly time, no area, name, time or price', () => {
    expect(placeBody({ learnerId: 'l', sectionId: 's' })).toEqual({ learnerId: 'l', sectionId: 's' });
    expect(Object.keys(placeBody({ learnerId: 'l', sectionId: 's' })).sort()).toEqual(['learnerId', 'sectionId']);
  });

  it('can be sent only with a learner chosen, a time still offered with a place left, and nothing in flight or sent', () => {
    const ok = { learnerId: 'l', timeOffered: true, full: false, pending: false, sent: false };
    expect(canRequest(ok)).toBe(true);
    expect(canRequest({ ...ok, learnerId: '' })).toBe(false);
    expect(canRequest({ ...ok, timeOffered: false })).toBe(false);
    expect(canRequest({ ...ok, full: true })).toBe(false);
    expect(canRequest({ ...ok, pending: true })).toBe(false);
    expect(canRequest({ ...ok, sent: true })).toBe(false);
  });

  it('reads every refusal of the API and sends the family back to the times only when the time is gone', () => {
    expect(placeProblemOf(problem(409, 'tutoring.section_full'))).toBe('sectionFull');
    expect(placeProblemOf(problem(409, 'tutoring.enrolment_closed'))).toBe('closed');
    expect(placeProblemOf(problem(409, 'tutoring.already_enrolled'))).toBe('alreadyRequested');
    expect(placeProblemOf(problem(409, 'tutoring.learner_busy'))).toBe('learnerBusy');
    expect(placeProblemOf(problem(422, 'tutoring.learner_not_eligible'))).toBe('notEligible');
    expect(placeProblemOf(problem(403, 'tutoring.home_disabled'))).toBe('homeDisabled');
    expect(placeProblemOf(problem(409, 'tutoring.group_place_expired'))).toBe('expired');
    expect(placeProblemOf(problem(429))).toBe('rateLimited');
    expect(placeProblemOf(problem(404))).toBe('gone');
    expect(placeProblemOf(new Error('offline'))).toBe('other');
    expect(['sectionFull', 'closed', 'gone'].every((kind) => placeSendsBackToTimes(kind as never))).toBe(true);
    expect(['alreadyRequested', 'learnerBusy', 'notEligible', 'homeDisabled', 'expired', 'rateLimited', 'other'].some((kind) => placeSendsBackToTimes(kind as never))).toBe(false);
  });

  it('moves the screen on from the last answer: sent, back to the times, or still the form', () => {
    expect(requestStateAfter({ ok: true })).toBe('sent');
    expect(requestStateAfter({ ok: false, error: problem(409, 'tutoring.section_full') })).toBe('times');
    expect(requestStateAfter({ ok: false, error: problem(422, 'tutoring.learner_not_eligible') })).toBe('form');
    expect(requestStateAfter({ ok: false, error: new Error('offline') })).toBe('form');
  });
});

describe('what a family and a tutor may do with a place (the API\'s flags and states, never a role)', () => {
  it('offers withdraw and the venue only as the place\'s capabilities say, and the venue only once accepted', () => {
    expect(placeActions({ status: 'REQUESTED', capabilities: { canCancel: true, canReadVenue: false } })).toEqual({ cancel: true, venue: false });
    expect(placeActions({ status: 'REQUESTED', capabilities: { canCancel: true, canReadVenue: true } }).venue).toBe(false);
    expect(placeActions({ status: 'ACCEPTED', capabilities: { canCancel: true, canReadVenue: true } })).toEqual({ cancel: true, venue: true });
    expect(placeActions({ status: 'ACCEPTED', capabilities: {} })).toEqual({ cancel: false, venue: false });
    expect(placeActions({ status: 'ACCEPTED' })).toEqual({ cancel: false, venue: false });
    expect(placeActions({ status: 'CANCELLED', capabilities: { canCancel: false, canReadVenue: false } })).toEqual({ cancel: false, venue: false });
  });

  it('says withdraw for a request and end for a place', () => {
    expect(cancelKind('REQUESTED')).toBe('withdraw');
    expect(cancelKind('ACCEPTED')).toBe('end');
  });

  it('lets the tutor accept or decline a request and remove an accepted place, nothing else', () => {
    expect(rosterActions({ status: 'REQUESTED' })).toEqual({ accept: true, decline: true, remove: false });
    expect(rosterActions({ status: 'ACCEPTED' })).toEqual({ accept: false, decline: false, remove: true });
    for (const status of ['DECLINED', 'CANCELLED', 'COMPLETED'] as const) expect(rosterActions({ status })).toEqual({ accept: false, decline: false, remove: false });
  });

  it('counts waiting requests and accepted places of a roster', () => {
    expect(placeCounts(undefined)).toEqual({ waiting: 0, accepted: 0 });
    expect(placeCounts([{ status: 'REQUESTED' }, { status: 'REQUESTED' }, { status: 'ACCEPTED' }, { status: 'COMPLETED' }, { status: 'DECLINED' }])).toEqual({ waiting: 2, accepted: 2 });
  });

  it('knows every state and reason, and reads an unknown one as a plain request or "the class time ended"', () => {
    for (const status of PLACE_STATUSES) expect(knownPlaceStatus(status)).toBe(status);
    expect(knownPlaceStatus('NEW_STATE')).toBe('REQUESTED');
    for (const reason of [...FAMILY_PLACE_REASONS, ...TUTOR_PLACE_REASONS]) expect(knownPlaceReason(reason)).toBe(reason);
    expect(knownPlaceReason('EXPIRED')).toBe('EXPIRED');
    expect(knownPlaceReason('PLATFORM_ERROR')).toBe('SYSTEM');
    expect(knownPlaceReason(undefined)).toBe('SYSTEM');
    expect(knownClosedBy('TUTOR')).toBe('TUTOR');
    expect(knownClosedBy('ROBOT')).toBeNull();
  });

  it('offers each side only its own closed list of reasons', () => {
    expect(FAMILY_PLACE_REASONS).toEqual(['CHANGED_MIND', 'SCHEDULE_CONFLICT', 'FOUND_ANOTHER', 'OTHER']);
    expect(TUTOR_PLACE_REASONS).toEqual(['NOT_AVAILABLE', 'NOT_A_FIT', 'CLASS_FULL', 'OTHER']);
  });

  it('tones the states: accepted and completed are good, declined and ended are not', () => {
    expect(placeTone('ACCEPTED')).toBe('good');
    expect(placeTone('COMPLETED')).toBe('good');
    expect(placeTone('DECLINED')).toBe('bad');
    expect(placeTone('CANCELLED')).toBe('bad');
    expect(placeTone('REQUESTED')).toBe('neutral');
  });

  it('puts only the place\'s id in a route', () => {
    expect(placeParams(ID)).toEqual({ placeId: ID });
  });

  it('treats a refusal of the list (home tutorials off) as "nothing here", not as a failed page', () => {
    expect(placesAreOff(problem(403, 'tutoring.home_disabled'))).toBe(true);
    expect(placesAreOff(problem(404))).toBe(true);
    expect(placesAreOff(problem(500))).toBe(false);
    expect(placesAreOff(new Error('offline'))).toBe(false);
  });
});

describe('the venue the tutor gives', () => {
  it('takes 5 to 300 characters of plain text and sends the trimmed words', () => {
    expect(VENUE_LIMITS).toEqual({ min: 5, max: 300 });
    expect(venueProblem('abcd')).toBe('short');
    expect(venueProblem('   abcd   ')).toBe('short');
    expect(venueProblem('abcde')).toBeNull();
    expect(venueProblem('x'.repeat(300))).toBeNull();
    expect(venueProblem('x'.repeat(301))).toBe('long');
    expect(venueToSend('  Block 4, Room 2  ')).toBe('Block 4, Room 2');
    expect(venueToSend('abc')).toBeNull();
  });

  it('is needed before a weekly time of a home class is published, and can be given while the time lives', () => {
    expect(canPublishHome({ venueGiven: true })).toBe(true);
    expect(canPublishHome({ venueGiven: false })).toBe(false);
    expect(canPublishHome({})).toBe(false);
    expect(venueEditable('DRAFT')).toBe(true);
    expect(venueEditable('RUNNING')).toBe(true);
    expect(venueEditable('COMPLETED')).toBe(false);
    expect(venueEditable('CANCELLED')).toBe(false);
  });
});

describe('the area and the price line of a class at a home', () => {
  const services: Parameters<typeof homeAreaOptions>[0] = [
    { deliveryMode: 'ONLINE', status: 'ACTIVE', locations: [{ area: { id: 'x', name: { en: 'Not this' } } }] },
    { deliveryMode: 'HOME', status: 'ACTIVE', locations: [{ area: { id: AREA, name: { en: 'Bole', am: 'ቦሌ' } } }, { area: { id: AREA, name: { en: 'Bole' } } }] },
    { deliveryMode: 'HOME', status: 'PAUSED', locations: [{ area: { id: 'y', name: { en: 'Paused' } } }] },
  ];

  it('offers the areas of the tutor\'s ACTIVE home services, each once, in the person\'s language', () => {
    expect(homeAreaOptions(services, (names) => names?.am ?? names?.en ?? '')).toEqual([{ value: AREA, label: 'ቦሌ' }]);
    expect(homeAreaOptions(undefined, () => '')).toEqual([]);
  });

  it('starts a new class with the only area there is, never choosing among several', () => {
    expect(defaultHomeArea([{ value: AREA }])).toBe(AREA);
    expect(defaultHomeArea([{ value: 'a' }, { value: 'b' }])).toBe('');
    expect(defaultHomeArea([])).toBe('');
  });

  it('names an area in the person\'s language, else English, else the first name there is, else nothing', () => {
    expect(areaNameOf({ id: AREA, name: { en: 'Bole', am: 'ቦሌ' } }, 'am')).toBe('ቦሌ');
    expect(areaNameOf({ id: AREA, name: { en: 'Bole' } }, 'am')).toBe('Bole');
    expect(areaNameOf({ id: AREA, name: { fr: 'Bolé' } }, 'am')).toBe('Bolé');
    expect(areaNameOf(undefined, 'en')).toBe('');
  });

  it('shows "arranged with the tutor" without a price and "paid directly to the tutor" with an informative one', () => {
    expect(homePriceLine(undefined)).toBe('arranged');
    expect(homePriceLine(0)).toBe('informative');
    expect(homePriceLine(1500)).toBe('informative');
  });

  it('knows a class at a home, and treats one that says nothing as online', () => {
    expect(isHomeClass('HOME')).toBe(true);
    expect(isHomeClass('ONLINE')).toBe(false);
    expect(isHomeClass(undefined)).toBe(false);
    expect(deliveryOf({ deliveryMode: 'HOME' })).toBe('HOME');
    expect(deliveryOf({})).toBe('ONLINE');
  });
});

describe('the search: online unless the family asks for a place (D66)', () => {
  it('asks for nothing special by default, so the API answers the online classes', () => {
    expect(toGroupParams(EMPTY_GROUP_FILTERS, undefined)).toEqual({});
    expect(EMPTY_GROUP_FILTERS.atHome).toBe(false);
  });

  it('asks explicitly for HOME with "At a place", counts it as a filter, and sends no classroom format with it', () => {
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, atHome: true }, undefined)).toEqual({ deliveryMode: 'HOME' });
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, atHome: true, mediaFormat: 'AUDIO' }, undefined)).toEqual({ deliveryMode: 'HOME' });
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, mediaFormat: 'AUDIO' }, undefined)).toEqual({ mediaFormat: 'AUDIO' });
    expect(activeGroupFilters({ ...EMPTY_GROUP_FILTERS, atHome: true })).toBe(1);
    // the price range of online classes is not sent with a search for places (they have no price through the platform)
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, atHome: true, minPrice: '10', maxPrice: '20' }, { code: 'ETB', minorUnits: 2 } as never)).toEqual({ deliveryMode: 'HOME' });
    expect(toGroupParams({ ...EMPTY_GROUP_FILTERS, minPrice: '10', maxPrice: '20' }, { code: 'ETB', minorUnits: 2 } as never)).toEqual({ minPrice: 1000, maxPrice: 2000 });
    expect(activeGroupFilters(EMPTY_GROUP_FILTERS)).toBe(0);
  });
});

describe('the tutor\'s form for a class at a place', () => {
  const home: ClassDraft = { ...EMPTY_CLASS, title: 'Maths at home', description: 'Small group', subjectId: SUBJECT, delivery: 'HOME', areaId: AREA, audience: 'ADULTS', minutes: '60' };

  it('needs an area and no price: the price is optional and only informative', () => {
    expect(classProblems(home, 2, [60])).toEqual([]);
    expect(classProblems({ ...home, areaId: '' }, 2, [60])).toEqual(['areaRequired']);
    expect(classProblems({ ...home, price: '0' }, 2, [60])).toEqual(['priceInvalid']);
    expect(classProblems({ ...home, price: '12.50' }, 2, [60])).toEqual([]);
    // an online class still needs its price
    expect(classProblems({ ...home, delivery: 'ONLINE', areaId: '' }, 2, [60])).toEqual(['priceInvalid']);
  });

  it('creates a HOME class with its area, no media format and no price unless one was typed', () => {
    const body = toClassCreate(home, 2);
    expect(body).toMatchObject({ deliveryMode: 'HOME', areaId: AREA, ageGroups: ['ADULT'] });
    expect(body).not.toHaveProperty('mediaFormat');
    expect(body).not.toHaveProperty('pricePerSessionMinor');
    expect(toClassCreate({ ...home, price: '12.50' }, 2).pricePerSessionMinor).toBe(1250);
  });

  it('creates an online class as before: a media format and a price, no area', () => {
    const body = toClassCreate({ ...home, delivery: 'ONLINE', areaId: '', price: '10' }, 2);
    expect(body).toMatchObject({ mediaFormat: 'VIDEO', pricePerSessionMinor: 1000 });
    expect(body).not.toHaveProperty('deliveryMode');
    expect(body).not.toHaveProperty('areaId');
  });

  it('changes a HOME class: the area may move, the price may be taken away, a media format is never sent', () => {
    const mine: ClassMine = { id: 'c', title: 'Maths at home', description: 'Small group', subjectId: SUBJECT, deliveryMode: 'HOME', area: { id: AREA }, ageGroups: ['ADULT'], pricePerSessionMinor: 1250, sessionMinutes: 60, minLearners: 2, maxLearners: 8 };
    const draft = draftOfClass(mine, 'ETB', 2);
    expect(draft).toMatchObject({ delivery: 'HOME', areaId: AREA });
    expect(toClassUpdate(draft, mine, 2)).toBeNull();
    expect(toClassUpdate({ ...draft, price: '' }, mine, 2)).toEqual({ removePrice: true });
    expect(toClassUpdate({ ...draft, areaId: SUBJECT }, mine, 2)).toEqual({ areaId: SUBJECT });
    expect(toClassUpdate({ ...draft, mediaFormat: 'AUDIO' }, mine, 2)).toBeNull();
  });
});
