import type { InquirerRole } from './types';

export { AGE_LABEL } from '@/lib/tutor-directory/labels';

/** What the tutor is shown of the family: a role label and the age band (never a name). */
export const ROLE_LABEL = {
  PARENT: 'mobile.tutorInquiries.role.PARENT',
  LEARNER: 'mobile.tutorInquiries.role.LEARNER',
} as const satisfies Record<InquirerRole, string>;

/** The two ways to say who a first message is for, with a sentence each. */
export const ROLE_CHOICE_LABEL = {
  PARENT: 'mobile.tutorInquiries.start.roleParent',
  LEARNER: 'mobile.tutorInquiries.start.roleLearner',
} as const satisfies Record<InquirerRole, string>;

export const STATE_LABEL = {
  open: 'mobile.tutorInquiries.state.open',
  readOnly: 'mobile.tutorInquiries.state.readOnly',
  closed: 'mobile.tutorInquiries.state.closed',
} as const;

export const CLOSED_LABEL = {
  blockedByMe: 'mobile.tutorInquiries.closedNote.blockedByMe',
  closedByMe: 'mobile.tutorInquiries.closedNote.closedByMe',
  closed: 'mobile.tutorInquiries.closedNote.closed',
} as const;

export const START_PROBLEM_LABEL = {
  roleRequired: 'mobile.tutorInquiries.start.problem.roleRequired',
  ageRequired: 'mobile.tutorInquiries.start.problem.ageRequired',
  bodyRequired: 'mobile.tutorInquiries.start.problem.bodyRequired',
  bodyTooLong: 'mobile.tutorInquiries.start.problem.bodyTooLong',
  noticeRequired: 'mobile.tutorInquiries.start.problem.noticeRequired',
} as const;

/** The role label of a block of the list: the API says TUTOR, PARENT, LEARNER or PERSON. */
export function blockedRoleLabel(role: string) {
  if (role === 'TUTOR') return 'mobile.tutorInquiries.blocks.roleTutor' as const;
  if (role === 'PARENT') return ROLE_LABEL.PARENT;
  if (role === 'LEARNER') return ROLE_LABEL.LEARNER;
  return 'mobile.tutorInquiries.blocks.rolePerson' as const;
}
