package com.nemaz.school.schoolbilling.application;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The school's billing lock: a transaction-scoped advisory lock per school, so that one school changes one billing thing at a time
 * (a trial, an invoice, a settlement, a reversal, the lifecycle job, a discount) without locking the school's own row, which other
 * modules update. It is the "subscriber" lock of the billing module's one lock order (subscriber, then invoice): every path takes it
 * before any invoice row. Released when the transaction ends.
 */
@Component
public class SchoolBillingLock {

	private final JdbcClient jdbc;

	SchoolBillingLock(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void lock(UUID schoolId) {
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended('school_billing:' || cast(:school as text), 0))")
			.param("school", schoolId)
			.query((rs, i) -> 1)
			.single();
	}

}
