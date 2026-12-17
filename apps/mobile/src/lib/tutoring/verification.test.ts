import { describe, expect, it } from 'vitest';

import { canUpload, documentState, knownReason, needsAction, verificationStage, type VerificationRequirement } from './verification';

const requirement = (over: Partial<VerificationRequirement> = {}): VerificationRequirement => ({ code: 'POLICE', name: 'Police', mandatory: false, requiresDocument: true, requiredForMinors: true, ...over });

describe('documentState', () => {
  it('reads the document of a requirement', () => {
    expect(documentState(requirement())).toBe('missing');
    expect(documentState(requirement({ document: { mediaId: 'm', status: 'PENDING', expired: false } }))).toBe('pending');
    expect(documentState(requirement({ document: { mediaId: 'm', status: 'ACCEPTED', expired: false } }))).toBe('accepted');
    expect(documentState(requirement({ document: { mediaId: 'm', status: 'REJECTED', expired: false } }))).toBe('rejected');
  });

  it('calls an accepted document that has expired expired, and only that one', () => {
    expect(documentState(requirement({ document: { mediaId: 'm', status: 'ACCEPTED', expired: true } }))).toBe('expired');
    expect(documentState(requirement({ document: { mediaId: 'm', status: 'PENDING', expired: true } }))).toBe('pending');
  });
});

describe('needsAction', () => {
  it('flags a rejected or an expired document and a missing mandatory one', () => {
    expect(needsAction(requirement({ document: { mediaId: 'm', status: 'ACCEPTED', expired: true } }))).toBe(true);
    expect(needsAction(requirement({ document: { mediaId: 'm', status: 'REJECTED', expired: false } }))).toBe(true);
    expect(needsAction(requirement({ mandatory: true }))).toBe(true);
    expect(needsAction(requirement())).toBe(false);
    expect(needsAction(requirement({ document: { mediaId: 'm', status: 'ACCEPTED', expired: false } }))).toBe(false);
    expect(needsAction(requirement({ mandatory: true, requiresDocument: false }))).toBe(false);
  });
});

describe('canUpload', () => {
  it('needs the API to allow editing and the requirement to ask for a document', () => {
    expect(canUpload({ canEditDocuments: true }, { requiresDocument: true })).toBe(true);
    expect(canUpload({ canEditDocuments: false }, { requiresDocument: true })).toBe(false);
    expect(canUpload({ canEditDocuments: true }, { requiresDocument: false })).toBe(false);
    expect(canUpload({}, { requiresDocument: true })).toBe(false);
  });
});

describe('verificationStage', () => {
  it('follows the request, a suspension first', () => {
    expect(verificationStage({ profileStatus: 'SUSPENDED', requestStatus: 'VERIFIED' })).toBe('suspended');
    expect(verificationStage({ profileStatus: 'PENDING_REVIEW', requestStatus: 'PENDING_REVIEW' })).toBe('waiting');
    expect(verificationStage({ profileStatus: 'PENDING_REVIEW', requestStatus: 'NEEDS_INFO' })).toBe('needsInfo');
    expect(verificationStage({ profileStatus: 'REJECTED', requestStatus: 'REJECTED' })).toBe('rejected');
    expect(verificationStage({ profileStatus: 'VERIFIED', requestStatus: 'VERIFIED' })).toBe('verified');
    expect(verificationStage({ profileStatus: 'VERIFIED' })).toBe('verified');
    expect(verificationStage({ profileStatus: 'UNVERIFIED' })).toBe('collecting');
  });
});

describe('knownReason', () => {
  it('knows the codes a tutor is told and falls back to OTHER', () => {
    expect(knownReason('EXPIRED')).toBe('EXPIRED');
    expect(knownReason('SOMETHING_NEW')).toBe('OTHER');
    expect(knownReason(null)).toBeNull();
    expect(knownReason(undefined)).toBeNull();
  });
});
