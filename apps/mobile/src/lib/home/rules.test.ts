import { describe, expect, it } from 'vitest';

import { ApiRequestError } from '@/lib/api-error';

import {
  ADDRESS_MAX,
  ADDRESS_MIN,
  QUARTER_MARKS,
  REQUIREMENTS_MAX,
  addressProblem,
  addressToSend,
  allSelected,
  areaNameOf,
  areaOptions,
  blankRow,
  buildProposal,
  buildRequest,
  chooseAgreed,
  closedLine,
  currentTimes,
  dayRange,
  defaultArea,
  defaultLength,
  emptyDraft,
  hasExpired,
  hasRequestProblems,
  homeProblemOf,
  isEnded,
  isGone,
  isOpen,
  knownAgeBand,
  knownReason,
  knownStatus,
  lengthsFor,
  minutesOf,
  requestProblems,
  requirementsRemaining,
  rowInstant,
  startRow,
  statusTone,
  timeKey,
  timeOptions,
  timeProblems,
  toggled,
  withOfferedLength,
  type RequestContext,
  type RequestDraft,
} from './rules';
import { AGE_BANDS, ALL_REASONS, FAMILY_REASONS, HOME_STATUSES, TUTOR_CANCEL_REASONS, TUTOR_DECLINE_REASONS } from './types';

const ZONE = 'Africa/Nairobi'; // UTC+3, no clock changes
const NOW = Date.parse('2027-06-01T06:00:00Z'); // 09:00 on 2027-06-01 in Nairobi
const ctx: RequestContext = { tutorId: 't1', serviceId: 's1', zone: ZONE, now: NOW };
const problem = (status: number | undefined, code?: string) => new ApiRequestError(status, code ? ({ type: 'x', title: 'T', status: status ?? 0, code } as never) : undefined);

const good = (overrides: Partial<RequestDraft> = {}): RequestDraft => ({
  learnerId: 'l1',
  areaId: 'a1',
  times: [{ date: '2027-06-02', time: '16:00', minutes: 60 }],
  requirements: '',
  ...overrides,
});

describe('the time of a row (the person\'s own wall clock)', () => {
  it('turns a day, a start and the zone into the instant', () => {
    expect(rowInstant({ date: '2027-06-02', time: '16:00', minutes: 60 }, ZONE)?.toISOString()).toBe('2027-06-02T13:00:00.000Z');
  });

  it('is null while the row is incomplete or malformed', () => {
    expect(rowInstant({ date: '', time: '16:00', minutes: 60 }, ZONE)).toBeNull();
    expect(rowInstant({ date: '2027-06-02', time: '', minutes: 60 }, ZONE)).toBeNull();
    expect(rowInstant({ date: '2027-06-02', time: '25:00', minutes: 60 }, ZONE)).toBeNull();
    expect(rowInstant({ date: '2027-13-40', time: '10:00', minutes: 60 }, ZONE)).toBeNull();
  });

  it('is null for a time a clock change skips (the instant would not be the one chosen)', () => {
    // 2027-03-14 02:30 does not exist in New York.
    expect(rowInstant({ date: '2027-03-14', time: '02:30', minutes: 60 }, 'America/New_York')).toBeNull();
    expect(rowInstant({ date: '2027-03-14', time: '03:30', minutes: 60 }, 'America/New_York')?.toISOString()).toBe('2027-03-14T07:30:00.000Z');
  });

  it('reads minutes of an HH:mm start', () => {
    expect(minutesOf('00:00')).toBe(0);
    expect(minutesOf('16:45')).toBe(1005);
    expect(minutesOf('24:00')).toBeNull();
    expect(minutesOf('9:00')).toBeNull();
  });

  it('offers every quarter hour of a day, once', () => {
    expect(QUARTER_MARKS).toHaveLength(96);
    expect(QUARTER_MARKS[0]).toBe('00:00');
    expect(QUARTER_MARKS[95]).toBe('23:45');
    expect(new Set(QUARTER_MARKS).size).toBe(96);
  });
});

describe('the form\'s checks', () => {
  it('passes a complete form', () => {
    expect(hasRequestProblems(requestProblems(good(), ctx))).toBe(false);
  });

  it('wants a child, an area and a time', () => {
    const problems = requestProblems(good({ learnerId: '', areaId: '', times: [blankRow(60)] }), ctx);
    expect(problems.learner).toBe(true);
    expect(problems.area).toBe(true);
    expect(problems.noTimes).toBe(true);
  });

  it('flags a row without a start as incomplete (the phone starts a row on the earliest day)', () => {
    const draft = emptyDraft('2027-06-02', 60);
    expect(requestProblems(draft, ctx).rows).toEqual(['incomplete']);
  });

  it('names what is wrong with a time', () => {
    const rows = (time: { date: string; time: string }, extra: Partial<RequestContext> = {}) => timeProblems([{ ...time, minutes: 60 }], { ...ctx, ...extra }).rows[0];
    expect(rows({ date: '2027-06-01', time: '08:00' })).toBe('past');
    expect(rows({ date: '2027-06-02', time: '08:00' }, { minNoticeHours: 48 })).toBe('tooSoon');
    expect(rows({ date: '2027-09-01', time: '08:00' }, { horizonDays: 30 })).toBe('tooFar');
    expect(rows({ date: '2027-06-02', time: '08:00' })).toBeNull();
  });

  it('refuses the same time twice', () => {
    const times = [
      { date: '2027-06-02', time: '16:00', minutes: 60 },
      { date: '2027-06-02', time: '16:00', minutes: 90 },
    ];
    expect(timeProblems(times, ctx).rows).toEqual([null, 'duplicate']);
  });

  it('counts the requirements by their trimmed length', () => {
    expect(requestProblems(good({ requirements: 'x'.repeat(REQUIREMENTS_MAX) }), ctx).requirementsTooLong).toBe(false);
    expect(requestProblems(good({ requirements: 'x'.repeat(REQUIREMENTS_MAX + 1) }), ctx).requirementsTooLong).toBe(true);
    expect(requirementsRemaining('  abc  ')).toBe(REQUIREMENTS_MAX - 3);
  });
});

describe('the request the form sends', () => {
  it('is null while there is a problem', () => {
    expect(buildRequest(good({ learnerId: '' }), ctx)).toBeNull();
  });

  it('holds ids, the area, instants (UTC) earliest first and trimmed requirements; never an address', () => {
    const body = buildRequest(
      good({
        requirements: '  Maths, grade 7  ',
        times: [
          { date: '2027-06-03', time: '10:00', minutes: 90 },
          { date: '2027-06-02', time: '16:00', minutes: 60 },
        ],
      }),
      ctx,
    );
    expect(body).toEqual({
      tutorId: 't1',
      serviceId: 's1',
      learnerId: 'l1',
      areaId: 'a1',
      preferredTimes: [
        { startsAt: '2027-06-02T13:00:00.000Z', durationMinutes: 60 },
        { startsAt: '2027-06-03T07:00:00.000Z', durationMinutes: 90 },
      ],
      requirements: 'Maths, grade 7',
    });
    expect(JSON.stringify(body)).not.toMatch(/address/i);
  });

  it('leaves empty requirements out', () => {
    expect(buildRequest(good({ requirements: '   ' }), ctx)).not.toHaveProperty('requirements');
  });

  it('sends the instant of the time on the person\'s wall in THEIR zone, not the phone\'s', () => {
    expect(timeOptions([{ date: '2027-06-02', time: '16:00', minutes: 60 }], 'America/New_York')[0]?.startsAt).toBe('2027-06-02T20:00:00.000Z');
  });
});

describe('the tutor\'s proposal', () => {
  const tctx = { zone: ZONE, now: NOW };
  it('is null for no time or a problem, else the times as options', () => {
    expect(buildProposal([], tctx)).toBeNull();
    expect(buildProposal([{ date: '2027-05-30', time: '10:00', minutes: 60 }], tctx)).toBeNull();
    expect(buildProposal([{ date: '2027-06-02', time: '10:00', minutes: 60 }], tctx)).toEqual([{ startsAt: '2027-06-02T07:00:00.000Z', durationMinutes: 60 }]);
  });
});

describe('lengths, areas and days', () => {
  it('offers the service\'s lengths, else the platform\'s, else the request\'s, else an hour', () => {
    expect(lengthsFor([90, 60, 60], [30, 45])).toEqual([60, 90]);
    expect(lengthsFor([], [45, 30])).toEqual([30, 45]);
    expect(lengthsFor(undefined, undefined, [120, undefined, 60])).toEqual([60, 120]);
    expect(lengthsFor(undefined, undefined)).toEqual([60]);
  });

  it('starts a row on an hour when offered, else the shortest, and replaces a length that is not offered', () => {
    expect(defaultLength([30, 60, 90])).toBe(60);
    expect(defaultLength([45, 90])).toBe(45);
    expect(withOfferedLength({ date: 'd', time: 't', minutes: 75 }, [60, 90]).minutes).toBe(60);
    expect(withOfferedLength({ date: 'd', time: 't', minutes: 90 }, [60, 90]).minutes).toBe(90);
    expect(withOfferedLength(startRow('d', null), [45, 90]).minutes).toBe(45);
  });

  it('lists each area of the service once and starts on the only one', () => {
    const options = areaOptions([{ area: { id: 'a', name: { en: 'Bole' } } }, { area: { id: 'a', name: { en: 'Bole' } } }, { area: { id: 'b', name: { en: 'Kirkos' } } }, {}], (name) => name?.en ?? '');
    expect(options).toEqual([
      { value: 'a', label: 'Bole' },
      { value: 'b', label: 'Kirkos' },
    ]);
    expect(defaultArea(options)).toBe('');
    expect(defaultArea([options[0]!])).toBe('a');
  });

  it('names the tutor\'s area from the tutor\'s own places, or nothing', () => {
    const places = [{ area: { id: 'a', name: { en: 'Bole' } } }];
    expect(areaNameOf('a', places, (name) => name?.en ?? '')).toBe('Bole');
    expect(areaNameOf('zzz', places, (name) => name?.en ?? '')).toBe('');
    expect(areaNameOf(undefined, undefined, () => '')).toBe('');
  });

  it('limits the days a row can reach by the service\'s notice and horizon', () => {
    expect(dayRange('2027-06-01', undefined, undefined)).toEqual({ first: '2027-06-01', last: '2028-05-31' });
    expect(dayRange('2027-06-01', 48, 30)).toEqual({ first: '2027-06-03', last: '2027-07-01' });
    expect(dayRange('2027-06-01', 6, 14)).toEqual({ first: '2027-06-01', last: '2027-06-15' });
  });
});

describe('the address form', () => {
  it('takes plain text of 5 to 300 characters once trimmed', () => {
    expect(addressProblem('')).toBe('required');
    expect(addressProblem('   ')).toBe('required');
    expect(addressProblem('a'.repeat(ADDRESS_MIN - 1))).toBe('short');
    expect(addressProblem('a'.repeat(ADDRESS_MIN))).toBeNull();
    expect(addressProblem('a'.repeat(ADDRESS_MAX))).toBeNull();
    expect(addressProblem('a'.repeat(ADDRESS_MAX + 1))).toBe('long');
  });

  it('sends the trimmed text, or nothing', () => {
    expect(addressToSend('  Bole, house 12  ')).toBe('Bole, house 12');
    expect(addressToSend('abc')).toBeNull();
  });
});

describe('proposals: which times are agreed', () => {
  const times = [
    { startsAt: '2027-06-02T13:00:00Z', durationMinutes: 60 },
    { startsAt: '2027-06-03T07:00:00Z', durationMinutes: 90 },
    { startsAt: '2027-06-04T07:00:00Z', durationMinutes: 60 },
  ];

  it('sends nothing when every time is ticked (the API reads that as all of them)', () => {
    expect(chooseAgreed(times, allSelected(times))).toEqual({ ok: true, times: undefined });
  });

  it('sends exactly the subset, as the API gave the times', () => {
    const selected = toggled(allSelected(times), timeKey(times[1]!));
    expect(chooseAgreed(times, selected)).toEqual({
      ok: true,
      times: [
        { startsAt: '2027-06-02T13:00:00Z', durationMinutes: 60 },
        { startsAt: '2027-06-04T07:00:00Z', durationMinutes: 60 },
      ],
    });
  });

  it('is no answer while nothing is ticked, and ticking again brings a time back', () => {
    expect(chooseAgreed(times, new Set())).toEqual({ ok: false });
    const one = toggled(new Set(), timeKey(times[0]!));
    expect(chooseAgreed(times, one)).toEqual({ ok: true, times: [{ startsAt: '2027-06-02T13:00:00Z', durationMinutes: 60 }] });
  });

  it('does not change the set it is given', () => {
    const base = allSelected(times);
    toggled(base, timeKey(times[0]!));
    expect(base.size).toBe(3);
  });

  it('shows the agreed times, else the proposed ones while proposed, else the preferred', () => {
    const a = [{ startsAt: 'a' }];
    const p = [{ startsAt: 'p' }];
    const f = [{ startsAt: 'f' }];
    expect(currentTimes({ status: 'ACCEPTED', agreedTimes: a, proposedTimes: p, preferredTimes: f }).kind).toBe('agreed');
    expect(currentTimes({ status: 'PROPOSED', proposedTimes: p, preferredTimes: f }).kind).toBe('proposed');
    expect(currentTimes({ status: 'REQUESTED', proposedTimes: p, preferredTimes: f }).kind).toBe('preferred');
    expect(currentTimes({ status: 'CANCELLED' }).times).toEqual([]);
  });
});

describe('states, reasons and who ended a request', () => {
  it('knows every status, and shows an unknown one as waiting', () => {
    for (const status of HOME_STATUSES) expect(knownStatus(status)).toBe(status);
    expect(knownStatus('SOMETHING_NEW')).toBe('REQUESTED');
    expect(knownStatus(undefined)).toBe('REQUESTED');
  });

  it('colours by outcome, never by the words', () => {
    expect(statusTone('ACCEPTED')).toBe('good');
    expect(statusTone('COMPLETED')).toBe('good');
    expect(statusTone('DECLINED')).toBe('bad');
    expect(statusTone('CANCELLED')).toBe('bad');
    expect(statusTone('REQUESTED')).toBe('neutral');
    expect(statusTone('PROPOSED')).toBe('neutral');
  });

  it('tells what is over and what is open', () => {
    expect(isEnded('COMPLETED')).toBe(true);
    expect(isEnded('ACCEPTED')).toBe(false);
    expect(isOpen('PROPOSED')).toBe(true);
    expect(isOpen('DECLINED')).toBe(false);
  });

  it('keeps the reason lists per role inside the words the screens have', () => {
    for (const list of [FAMILY_REASONS, TUTOR_DECLINE_REASONS, TUTOR_CANCEL_REASONS]) for (const code of list) expect(ALL_REASONS).toContain(code);
    // EXPIRED is the system's own: nobody picks it.
    for (const list of [FAMILY_REASONS, TUTOR_DECLINE_REASONS, TUTOR_CANCEL_REASONS]) expect(list as readonly string[]).not.toContain('EXPIRED');
    // The role lists differ: a tutor cannot say "I changed my mind", a family cannot say "outside the area I cover".
    expect(FAMILY_REASONS as readonly string[]).not.toContain('OUTSIDE_AREA');
    expect(TUTOR_DECLINE_REASONS as readonly string[]).not.toContain('CHANGED_MIND');
    expect(TUTOR_CANCEL_REASONS as readonly string[]).not.toContain('SUBJECT_NOT_OFFERED');
  });

  it('shows a code the app does not know as another reason or age', () => {
    expect(knownReason('NEW_CODE')).toBe('OTHER');
    expect(knownReason('EXPIRED')).toBe('EXPIRED');
    expect(knownAgeBand('NEW')).toBe('UNKNOWN');
    for (const band of AGE_BANDS) expect(knownAgeBand(band)).toBe(band);
  });

  it('says who ended a request, worded for the side that reads it', () => {
    expect(closedLine({ closedBy: 'SYSTEM', reasonCode: 'EXPIRED' }, 'family')).toBe('expired');
    expect(closedLine({ closedBy: 'SYSTEM', reasonCode: 'UNAVAILABLE' }, 'tutor')).toBe('bySystem');
    expect(closedLine({ closedBy: 'TUTOR' }, 'family')).toBe('byTutor');
    expect(closedLine({ closedBy: 'FAMILY' }, 'family')).toBe('byFamily');
    expect(closedLine({ closedBy: 'FAMILY' }, 'tutor')).toBe('byFamilyForTutor');
    expect(closedLine({ closedBy: 'TUTOR' }, 'tutor')).toBe('byYou');
    expect(closedLine({}, 'tutor')).toBe('generic');
  });

  it('treats a request as expired from its own clock, while it waits', () => {
    const at = '2027-06-02T00:00:00Z';
    expect(hasExpired(at, 'REQUESTED', Date.parse(at) - 1)).toBe(false);
    expect(hasExpired(at, 'REQUESTED', Date.parse(at))).toBe(true);
    expect(hasExpired(at, 'PROPOSED', Date.parse(at) + 1)).toBe(true);
    expect(hasExpired(at, 'ACCEPTED', Date.parse(at) + 1)).toBe(false);
    expect(hasExpired(undefined, 'REQUESTED', NOW)).toBe(false);
  });
});

describe('how a refusal reads', () => {
  it('is one sentence for any 404, whatever the code', () => {
    expect(homeProblemOf(problem(404))).toBe('notAvailable');
    expect(homeProblemOf(problem(404, 'tutoring.home_tutor_not_found'))).toBe('notAvailable');
    expect(isGone(problem(404))).toBe(true);
    expect(isGone(problem(409))).toBe(false);
  });

  it('knows the address key being missing, an existing request, busy times and a lesson that did not happen yet', () => {
    expect(homeProblemOf(problem(503, 'tutoring.encryption_unavailable'))).toBe('keyMissing');
    expect(homeProblemOf(problem(409, 'tutoring.home_request_exists'))).toBe('exists');
    expect(homeProblemOf(problem(409, 'tutoring.home_times_busy'))).toBe('busy');
    expect(homeProblemOf(problem(409, 'tutoring.home_not_finished'))).toBe('notFinished');
    expect(homeProblemOf(problem(409, 'tutoring.home_request_expired'))).toBe('expired');
    expect(homeProblemOf(problem(429))).toBe('rateLimited');
    expect(homeProblemOf(problem(500))).toBe('other');
    expect(homeProblemOf(new Error('x'))).toBe('other');
  });
});
