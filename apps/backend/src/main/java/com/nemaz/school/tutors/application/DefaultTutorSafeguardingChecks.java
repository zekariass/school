package com.nemaz.school.tutors.application;

import java.time.Clock;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.tutors.TutorSafeguardingChecks;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link TutorSafeguardingChecks}: VERIFIED, and every ACTIVE requirement of the tutor's country that is required for minors has an
 * ACCEPTED document in the tutor's latest verification request (a change request carries the earlier accepted documents, so it is the
 * current state of the tutor's file) <b>that has not expired</b> (U-62: a document with an {@code expires_on} counts only while that day,
 * in the country's time zone, has not come; a retired requirement is asked of nobody). One SQL definition for one tutor or many
 * ({@link #mayTeachMinors(Collection)}), so lists and single reads cannot disagree; it is the only place that decides who may be offered
 * for teaching children.
 */
@Component
@Transactional(readOnly = true)
class DefaultTutorSafeguardingChecks implements TutorSafeguardingChecks {

	private static final String PASS = """
			p.verification_status = 'VERIFIED'
			and not exists (
			  select 1 from verification_requirements q
			   where q.country_code = p.country_code and q.required_for_minors and q.active
			     and not exists (select 1 from tutor_verification_documents d
			                      where d.requirement_id = q.id and d.status = 'ACCEPTED'
			                        and (d.expires_on is null
			                             or d.expires_on > (cast(:now as timestamptz) at time zone (select c.default_timezone from countries c where c.code = p.country_code))::date)
			                        and d.request_id = (select r.id from tutor_verification_requests r where r.tutor_id = p.user_id
			                                             order by r.created_at desc, r.id desc limit 1)))""";

	private final JdbcClient jdbc;

	private final Clock clock;

	DefaultTutorSafeguardingChecks(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	public boolean mayTeachMinors(UUID tutorId) {
		return (tutorId != null) && !mayTeachMinors(Set.of(tutorId)).isEmpty();
	}

	/** The subset of the given tutors that may teach minors now (one query). */
	Set<UUID> mayTeachMinors(Collection<UUID> tutorIds) {
		if (tutorIds == null || tutorIds.isEmpty()) {
			return Set.of();
		}
		return new HashSet<>(this.jdbc.sql("select p.user_id from tutor_profiles p where p.user_id in (:ids) and " + PASS)
			.param("ids", tutorIds)
			.param("now", java.sql.Timestamp.from(this.clock.instant()))
			.query(UUID.class)
			.list());
	}

}
