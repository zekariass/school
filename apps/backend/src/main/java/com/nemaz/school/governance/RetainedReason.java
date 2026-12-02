package com.nemaz.school.governance;

/** Why a hook kept part of a person's data on an erasure (the standing rules are in the governance module README). */
public enum RetainedReason {

	/** A legal hold on the person or on one of their schools. */
	LEGAL_HOLD,

	/** Reported content that a moderation case still holds as evidence (released when the case's retention ends, U-27). */
	MODERATION_EVIDENCE,

	/** A safeguarding record (incidents and their notes are kept for their own retention period). */
	SAFEGUARDING_RECORD,

	/** A record the platform must keep to show it acted lawfully (a consent decision, an append-only ledger). */
	LEGAL_RECORD,

	/** The account holds an ACTIVE administrative role: the role must be revoked before the account can be anonymized. */
	ACTIVE_ROLE

}
