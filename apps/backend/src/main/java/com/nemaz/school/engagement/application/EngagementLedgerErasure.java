package com.nemaz.school.engagement.application;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * M21b: the one place where a student's append-only points ledger is deleted, for the data-subject erasure of
 * {@link EngagementDataSubject}. The runtime role cannot delete from the ledger: the database function
 * {@code purge_point_transactions} (SECURITY DEFINER, U-52) opens the retention hatch for its own statement only, inside the caller's
 * transaction (governance runs each hook in its own); a REVERSAL row points at the award it undoes, so the student's rows go in
 * one statement. Nothing else deletes from the ledger except a counsel-approved retention policy.
 */
@Component
class EngagementLedgerErasure {

	private final JdbcClient jdbc;

	EngagementLedgerErasure(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Deletes the student's transactions outside the held schools; returns how many rows went. */
	int deleteStudentTransactions(UUID studentId, UUID[] heldSchools) {
		// delete from point_transactions where student_id = :u and not (school_id = any(:held)), in the function
		return this.jdbc.sql("select purge_point_transactions(:u, :held)")
			.param("u", studentId)
			.param("held", heldSchools)
			.query(Integer.class)
			.single();
	}

}
