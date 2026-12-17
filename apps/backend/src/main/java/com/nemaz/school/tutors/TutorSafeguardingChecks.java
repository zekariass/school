package com.nemaz.school.tutors;

import java.util.UUID;

/**
 * Whether a tutor may teach a <b>child</b> (a learner under 18), the safeguarding gate of the tutor marketplace (Spec_Review D58): the
 * tutor is VERIFIED and every <em>active</em> verification requirement that the platform marked <em>required for minors</em> in the
 * tutor's country (for example a police clearance) is ACCEPTED in the tutor's current verification request <em>and has not expired</em>
 * (U-62: a document of a requirement with a validity period counts until its expiry date, the first day it no longer counts, in the
 * country's time zone). Read live from the database on every call, so a rule that is tightened, a document that is withdrawn or a
 * document that expires applies at once, with no job in between; nothing is cached. This is the one place that decides who may be
 * offered for teaching children.
 * <p>
 * It says nothing about the learner (the booking module checks the learner's age) and nothing about why a tutor does not pass: a
 * "no" never explains itself to a family. A country that marks no requirement as required for minors asks only for VERIFIED.
 */
public interface TutorSafeguardingChecks {

	/** Whether the tutor may teach learners under 18 now; an unknown tutor may not. */
	boolean mayTeachMinors(UUID tutorId);

}
