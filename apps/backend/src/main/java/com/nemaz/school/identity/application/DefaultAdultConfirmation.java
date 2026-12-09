package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;

import com.nemaz.school.identity.AdultConfirmation;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link AdultConfirmation} over {@code users.adult_confirmed_at}, the live floor and the live basis (read on every call, never cached). */
@Component
@Transactional(readOnly = true)
class DefaultAdultConfirmation implements AdultConfirmation {

	private static final int ADULT_YEARS = 18;

	private final JdbcClient jdbc;

	private final Clock clock;

	DefaultAdultConfirmation(JdbcClient jdbc, Clock clock) {
		this.jdbc = jdbc;
		this.clock = clock;
	}

	@Override
	public boolean isVerifiedAdult(UUID userId) {
		if (userId == null) {
			return false;
		}
		LocalDate cutoff = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC).minusYears(ADULT_YEARS);
		return this.jdbc.sql("""
				select exists (select 1 from users u
				               where u.id = :id and u.adult_confirmed_at is not null
				                 and u.account_type = 'STANDARD' and u.status = 'ACTIVE' and u.deleted_at is null
				                 and not exists (select 1 from student_profiles s where s.user_id = u.id)
				                 and (u.date_of_birth is null or u.date_of_birth <= :cutoff)
				                 and ((u.phone_verified_at is not null and u.date_of_birth is not null)
				                      or exists (select 1 from student_guardians g where g.guardian_id = u.id and g.status = 'ACTIVE'
				                                 and not g.custody_restricted)))""")
			.param("id", userId)
			.param("cutoff", cutoff)
			.query(Boolean.class)
			.single();
	}

	@Override
	public boolean isChildAccount(UUID userId) {
		return this.jdbc.sql("""
				select coalesce((select u.account_type <> 'STANDARD' from users u where u.id = :id), false)
				    or exists (select 1 from student_profiles s where s.user_id = :id)""")
			.param("id", userId)
			.query(Boolean.class)
			.single();
	}

}
