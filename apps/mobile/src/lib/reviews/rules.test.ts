import { describe, expect, it } from 'vitest';

import {
  authorLine,
  averageText,
  codePointCount,
  createBody,
  draftProblem,
  editBody,
  filledStars,
  gradeOf,
  isEditing,
  isRating,
  limitCodePoints,
  ownStatus,
  publicMinimum,
  ratingLine,
  replyProblem,
  reviewControl,
  reviewsAreOn,
  showsTutorRating,
  tutorReviewsState,
} from './rules';
import { REVIEW_TEXT_MAX } from './types';

const TEXTS = { parent: 'Parent', learner: 'Learner', ageBand: (band: string) => `Age ${band}` };

describe('what the family may do with a review (the API\'s state alone)', () => {
  it('draws nothing without a state (reviews are off in the country) and nothing when the adult may not review', () => {
    expect(reviewControl(undefined)).toBe('none');
    expect(reviewControl({})).toBe('none');
    expect(reviewControl({ canReview: false })).toBe('none');
    expect(reviewControl({ reviewUntil: '2026-12-20T00:00:00Z' })).toBe('none');
  });

  it('offers "Rate" only when the API says canReview', () => {
    expect(reviewControl({ canReview: true, reviewUntil: '2026-12-20T00:00:00Z' })).toBe('write');
  });

  it('shows the own review (whatever its status) and never offers a second one', () => {
    expect(reviewControl({ canReview: true, review: { id: 'r', rating: 4, status: 'PUBLISHED' } })).toBe('own');
    expect(reviewControl({ canReview: false, review: { id: 'r', rating: 4, status: 'WITHDRAWN' } })).toBe('own');
    expect(reviewControl({ review: { id: 'r', status: 'HIDDEN_BY_MODERATION' } })).toBe('own');
  });

  it('maps the status of the own review: published, hidden by a case, withdrawn (anything unknown reads as published)', () => {
    expect(ownStatus({ status: 'PUBLISHED' })).toBe('published');
    expect(ownStatus({ status: 'HIDDEN_BY_MODERATION' })).toBe('hidden');
    expect(ownStatus({ status: 'WITHDRAWN' })).toBe('withdrawn');
    expect(ownStatus({})).toBe('published');
  });

  it('is editing only when given a review with an id', () => {
    expect(isEditing(undefined)).toBe(false);
    expect(isEditing({ rating: 3 })).toBe(false);
    expect(isEditing({ id: 'r', rating: 3 })).toBe(true);
  });
});

describe('the tutor\'s Reviews screen', () => {
  it('is offered only once the API says reviews are on', () => {
    expect(reviewsAreOn(undefined)).toBe(false);
    expect(reviewsAreOn({})).toBe(false);
    expect(reviewsAreOn({ reviewsEnabled: false })).toBe(false);
    expect(reviewsAreOn({ reviewsEnabled: true })).toBe(true);
  });

  it('maps the summary to off, "once at least N families" (not public) and public', () => {
    expect(tutorReviewsState(undefined)).toBe('unknown');
    expect(tutorReviewsState({})).toBe('unknown');
    expect(tutorReviewsState({ reviewsEnabled: false, shownPublicly: false })).toBe('off');
    expect(tutorReviewsState({ reviewsEnabled: true, shownPublicly: false, publicMinimum: 3, count: 0 })).toBe('notPublic');
    expect(tutorReviewsState({ reviewsEnabled: true, shownPublicly: true, publicMinimum: 3, count: 4, average: 4.5 })).toBe('public');
  });

  it('names the minimum only when it is a positive whole number', () => {
    expect(publicMinimum({ publicMinimum: 3 })).toBe(3);
    expect(publicMinimum({ publicMinimum: 0 })).toBeNull();
    expect(publicMinimum({ publicMinimum: 2.5 })).toBeNull();
    expect(publicMinimum({})).toBeNull();
    expect(publicMinimum(undefined)).toBeNull();
  });

  it('draws the tutor\'s rating line only while public and with at least one review', () => {
    expect(showsTutorRating({ reviewsEnabled: true, shownPublicly: true, count: 3, average: 4 })).toBe(true);
    expect(showsTutorRating({ reviewsEnabled: true, shownPublicly: true, count: 0, average: 0 })).toBe(false);
    expect(showsTutorRating({ reviewsEnabled: true, shownPublicly: false, count: 5, average: 4 })).toBe(false);
    expect(showsTutorRating({ reviewsEnabled: false, shownPublicly: true, count: 5, average: 4 })).toBe(false);
    expect(showsTutorRating(undefined)).toBe(false);
  });
});

describe('ratings', () => {
  it('accepts whole numbers from 1 to 5 only', () => {
    for (const ok of [1, 2, 3, 4, 5]) expect(isRating(ok)).toBe(true);
    for (const bad of [0, 6, -1, 2.5, NaN, '3', null, undefined]) expect(isRating(bad)).toBe(false);
  });

  it('writes an average with one decimal, within 1 to 5', () => {
    expect(averageText(4.5)).toBe('4.5');
    expect(averageText(4)).toBe('4.0');
    expect(averageText(4.96)).toBe('5.0');
    expect(averageText(5.4)).toBe('5.0');
    expect(averageText(0.2)).toBe('1.0');
    expect(averageText(undefined)).toBe('');
    expect(averageText(Number.NaN)).toBe('');
  });

  it('draws whole stars for an average', () => {
    expect(filledStars(4.4)).toBe(4);
    expect(filledStars(4.5)).toBe(5);
    expect(filledStars(undefined)).toBe(0);
    expect(filledStars(9)).toBe(5);
  });

  it('draws nothing of a rating or a "recently booked" the API did not send (never a zero)', () => {
    expect(ratingLine(undefined, undefined)).toBeNull();
    expect(ratingLine({}, undefined)).toBeNull();
    expect(ratingLine({ count: 4 }, undefined)).toBeNull();
    expect(ratingLine(undefined, -1)).toBeNull();
    expect(ratingLine(undefined, 1.5)).toBeNull();
  });

  it('draws exactly what the API sent', () => {
    expect(ratingLine({ average: 4.25, count: 12 }, undefined)).toEqual({ average: '4.3', stars: 4, count: 12, recentlyBooked: null });
    expect(ratingLine(undefined, 7)).toEqual({ average: '', stars: 0, count: null, recentlyBooked: 7 });
    expect(ratingLine({ average: 5, count: 3 }, 5)).toEqual({ average: '5.0', stars: 5, count: 3, recentlyBooked: 5 });
  });
});

describe('the words (counted in code points, as the API counts them)', () => {
  it('counts an emoji and a letter outside the basic plane as one', () => {
    expect(codePointCount('abc')).toBe(3);
    expect(codePointCount('😀')).toBe(1);
    expect(codePointCount('😀'.repeat(10))).toBe(10);
    expect(codePointCount('አማርኛ')).toBe(4);
    expect(codePointCount('')).toBe(0);
  });

  it('accepts 1000 emoji (2000 UTF-16 units) and refuses 1001', () => {
    expect(draftProblem(5, '😀'.repeat(REVIEW_TEXT_MAX))).toBeNull();
    expect(draftProblem(5, '😀'.repeat(REVIEW_TEXT_MAX + 1))).toBe('tooLong');
    expect(draftProblem(5, 'a'.repeat(REVIEW_TEXT_MAX))).toBeNull();
    expect(draftProblem(5, 'a'.repeat(REVIEW_TEXT_MAX + 1))).toBe('tooLong');
  });

  it('does not count the spaces around the words', () => {
    expect(draftProblem(4, `  ${'a'.repeat(REVIEW_TEXT_MAX)}  `)).toBeNull();
  });

  it('needs a rating, and the words are optional', () => {
    expect(draftProblem(undefined, 'great')).toBe('rating');
    expect(draftProblem(0, '')).toBe('rating');
    expect(draftProblem(3, '')).toBeNull();
  });

  it('cuts at the limit in code points and never in the middle of an emoji', () => {
    expect(limitCodePoints('abcdef', 3)).toBe('abc');
    expect(limitCodePoints('😀😀😀', 2)).toBe('😀😀');
    expect(limitCodePoints('a😀b', 2)).toBe('a😀');
    expect(limitCodePoints('short', 10)).toBe('short');
    const long = '😀'.repeat(REVIEW_TEXT_MAX + 50);
    expect(codePointCount(limitCodePoints(long))).toBe(REVIEW_TEXT_MAX);
  });

  it('asks a reply to be 1 to 1000 code points', () => {
    expect(replyProblem('')).toBe('empty');
    expect(replyProblem('   ')).toBe('empty');
    expect(replyProblem('Thank you')).toBeNull();
    expect(replyProblem('😀'.repeat(REVIEW_TEXT_MAX))).toBeNull();
    expect(replyProblem('😀'.repeat(REVIEW_TEXT_MAX + 1))).toBe('tooLong');
  });
});

describe('the requests', () => {
  it('a new review carries the words only when there are any, trimmed', () => {
    expect(createBody(5, '')).toEqual({ rating: 5 });
    expect(createBody(5, '   ')).toEqual({ rating: 5 });
    expect(createBody(4, '  clear and kind ')).toEqual({ rating: 4, text: 'clear and kind' });
  });

  it('the one edit carries only what changed, and nothing when nothing did', () => {
    const current = { rating: 4, text: 'good' };
    expect(editBody(current, 4, 'good')).toBeNull();
    expect(editBody(current, 4, '  good  ')).toBeNull();
    expect(editBody(current, 5, 'good')).toEqual({ rating: 5 });
    expect(editBody(current, 4, 'very good')).toEqual({ text: 'very good' });
    expect(editBody(current, 2, 'poor')).toEqual({ rating: 2, text: 'poor' });
  });

  it('clears the words with clearText, never with an empty text', () => {
    expect(editBody({ rating: 4, text: 'good' }, 4, '')).toEqual({ clearText: true });
    expect(editBody({ rating: 4 }, 4, '')).toBeNull();
    expect(editBody({ rating: 4 }, 4, 'now words')).toEqual({ text: 'now words' });
  });
});

describe('who wrote a review (a label, never a name)', () => {
  it('reads the role, the curriculum level in the language, and the subject', () => {
    expect(authorLine({ authorRole: 'PARENT', grade: { en: 'Grade 5', am: 'ክፍል 5' }, subject: 'Mathematics' }, 'en', TEXTS)).toBe('Parent · Grade 5 · Mathematics');
    expect(authorLine({ authorRole: 'LEARNER', grade: { en: 'Grade 9', am: 'ክፍል 9' }, subject: 'Physics' }, 'am', TEXTS)).toBe('Learner · ክፍል 9 · Physics');
  });

  it('falls back to English, then to any name, for a level that has no name in the language', () => {
    expect(gradeOf({ en: 'Grade 5' }, 'am')).toBe('Grade 5');
    expect(gradeOf({ fr: 'Classe 5' }, 'am')).toBe('Classe 5');
    expect(gradeOf({}, 'en')).toBe('');
    expect(gradeOf(undefined, 'en')).toBe('');
  });

  it('uses the age band when there is no level, and leaves an unknown band out', () => {
    expect(authorLine({ authorRole: 'PARENT', ageBand: 'AGE_6_TO_9', subject: 'English' }, 'en', TEXTS)).toBe('Parent · Age AGE_6_TO_9 · English');
    expect(authorLine({ authorRole: 'PARENT', ageBand: 'SOMETHING_NEW', subject: 'English' }, 'en', TEXTS)).toBe('Parent · English');
  });

  it('prefers the level over the age band', () => {
    expect(authorLine({ authorRole: 'PARENT', ageBand: 'AGE_6_TO_9', grade: { en: 'Grade 2' }, subject: 'Art' }, 'en', TEXTS)).toBe('Parent · Grade 2 · Art');
  });

  it('reads an unknown or missing role as Parent (the safe default) and drops empty parts', () => {
    expect(authorLine({}, 'en', TEXTS)).toBe('Parent');
    expect(authorLine({ authorRole: 'SOMEONE' }, 'en', TEXTS)).toBe('Parent');
    expect(authorLine({ authorRole: 'LEARNER', subject: '  ' }, 'en', TEXTS)).toBe('Learner');
  });

  it('never prints a name, an id or anything else an answer might carry', () => {
    const answer = { authorRole: 'PARENT', grade: { en: 'Grade 5' }, subject: 'Maths', name: 'Hana Bekele', authorName: 'Hana', displayName: 'Hana B', authorId: '11111111-2222-3333-4444-555555555555', learner: { firstName: 'Abel' }, email: 'h@example.com' };
    const line = authorLine(answer, 'en', TEXTS);
    expect(line).toBe('Parent · Grade 5 · Maths');
    for (const secret of ['Hana', 'Bekele', 'Abel', '1111', '@']) expect(line).not.toContain(secret);
  });
});
