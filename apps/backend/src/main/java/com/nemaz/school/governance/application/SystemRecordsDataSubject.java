package com.nemaz.school.governance.application;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The technical platform's data-subject hook (M21b), <b>hosted in the governance module</b>: {@code system} depends on
 * {@code governance} through {@code media}'s chain ({@code governance -> tenancy -> media -> system}), so a hook inside {@code system}
 * would be a dependency cycle (listed in {@code HOOKS_HOSTED_BY_GOVERNANCE}); it reads the table directly. The only personal data the {@code system} module keeps is the idempotency
 * record of a person's create calls: the key they sent, a hash of the request and, for 24 hours, <b>the response body</b>, which can
 * name a child (U-59). The event outbox ({@code event_publication}) carries ids only by rule, and the rate-limit counters and
 * the scheduler locks live in Redis and hold no person.
 * <ul>
 * <li><b>Export</b>: nothing. The records are a technical cache of answers the person already received, expire by themselves
 * and are not a source of data about them that the other modules do not export.</li>
 * <li><b>Erasure:</b> every idempotency record of the person is deleted at once (a retry of an old create call then runs again
 * instead of replaying the answer, which is the safe direction). Idempotent.</li>
 * </ul>
 */
@Component
class SystemRecordsDataSubject implements PersonalDataHook {

	private final JdbcClient jdbc;

	SystemRecordsDataSubject(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	@Override
	public String module() {
		return "system";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		return ExportSection.empty(module());
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		int deleted = this.jdbc.sql("delete from idempotency_keys where user_id = :u").param("u", context.subjectUserId()).update();
		return (deleted > 0) ? ErasureResult.erased() : ErasureResult.nothingHeld();
	}

}
