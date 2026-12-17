import type { components } from '@school/api-client';

type S = components['schemas'];

/** The tutor's verification as the API answers it (the requirements of the country with the tutor's own document for each). */
export type TutorVerification = S['TutorVerificationView'];
export type VerificationRequirement = S['TutorRequirementView'];

/** Where one document stands. `expired` is an accepted document whose last day has come: it counts for nothing and needs a new one. */
export type DocumentState = 'missing' | 'pending' | 'accepted' | 'expired' | 'rejected';

export function documentState(requirement: Pick<VerificationRequirement, 'document'>): DocumentState {
  const document = requirement.document;
  if (!document?.mediaId) return 'missing';
  if (document.status === 'ACCEPTED') return document.expired ? 'expired' : 'accepted';
  if (document.status === 'REJECTED') return 'rejected';
  return 'pending';
}

/** What the tutor can do with a requirement: a document is uploaded (or replaced) only while the API allows editing and it asks for one. */
export function canUpload(view: Pick<TutorVerification, 'canEditDocuments'>, requirement: Pick<VerificationRequirement, 'requiresDocument'>): boolean {
  return view.canEditDocuments === true && requirement.requiresDocument === true;
}

/** True when a document needs the tutor: it is missing (for a mandatory requirement), rejected or expired. */
export function needsAction(requirement: VerificationRequirement): boolean {
  const state = documentState(requirement);
  if (state === 'rejected' || state === 'expired') return true;
  return state === 'missing' && requirement.mandatory === true && requirement.requiresDocument === true;
}

export type VerificationStage = 'collecting' | 'waiting' | 'needsInfo' | 'verified' | 'rejected' | 'suspended';

/** Where the tutor stands, from the API's statuses (a suspension is the platform's act and comes first). */
export function verificationStage(view: Pick<TutorVerification, 'profileStatus' | 'requestStatus'>): VerificationStage {
  if (view.profileStatus === 'SUSPENDED') return 'suspended';
  switch (view.requestStatus) {
    case 'PENDING_REVIEW':
      return 'waiting';
    case 'NEEDS_INFO':
      return 'needsInfo';
    case 'REJECTED':
      return 'rejected';
    case 'VERIFIED':
      return 'verified';
    default:
      return view.profileStatus === 'VERIFIED' ? 'verified' : 'collecting';
  }
}

/** The reason codes a tutor is told (the same list as the web); anything else shows as OTHER. */
const REASONS = ['INCOMPLETE', 'UNREADABLE', 'MISMATCH', 'EXPIRED', 'NOT_ACCEPTED', 'NOT_ELIGIBLE', 'OTHER'] as const;
export type ReasonCode = (typeof REASONS)[number];

export function knownReason(code: string | null | undefined): ReasonCode | null {
  if (!code) return null;
  return (REASONS as readonly string[]).includes(code) ? (code as ReasonCode) : 'OTHER';
}
