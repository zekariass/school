package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.identity.AdultConfirmation;
import com.nemaz.school.tenancy.ConfigurationChanged;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link AdultConfirmation} over {@code users.adult_confirmed_at}, the live floor and the live basis (read on every call, never cached). */
@Component
@Transactional(readOnly = true)
class DefaultAdultConfirmation implements AdultConfirmation {

	private static final int ADULT_YEARS = 18;

	private final JdbcClient jdbc;

	private static final List<String> DEFAULT_RELATIONSHIPS = List.of("MOTHER", "FATHER", "LEGAL_GUARDIAN");

	private final Clock clock;

	private final SettingsService settings;

	/** Each batch commits on its own (REQUIRES_NEW), whatever transaction the caller runs in. */
	private final org.springframework.transaction.support.TransactionTemplate tx;

	DefaultAdultConfirmation(JdbcClient jdbc, Clock clock, SettingsService settings,
			org.springframework.transaction.PlatformTransactionManager transactions) {
		this.jdbc = jdbc;
		this.clock = clock;
		this.settings = settings;
		this.tx = new org.springframework.transaction.support.TransactionTemplate(transactions);
		this.tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
	}

	@Override
	public List<String> adultRelationships() {
		List<String> allowed = this.settings.getStringList(RELATIONSHIPS_SETTING, SettingScope.platform())
			.stream()
			.filter(RELATIONSHIPS_FLOOR::contains)
			.distinct()
			.toList();
		return allowed.isEmpty() ? DEFAULT_RELATIONSHIPS : allowed;
	}

	static final int REFRESH_BATCH = 200;

	/**
	 * The relationships changed: the derived column follows (the check reads the setting live anyway). The guardians are refreshed in
	 * batches of {@value #REFRESH_BATCH}, each in its own short transaction, so no long transaction holds many users rows. Lock order:
	 * the refresh locks only the person's {@code users} row (it reads {@code student_guardians} without locking); a link change holds
	 * its {@code student_guardians} row and then takes the person's {@code users} row in the trigger. No code path locks a person's
	 * {@code users} row and then waits for one of their {@code student_guardians} rows.
	 */
	@ApplicationModuleListener
	void on(ConfigurationChanged event) {
		if (RELATIONSHIPS_SETTING.equals(event.key())) {
			refreshAllGuardians();
		}
	}

	/** Refreshes every guardian's confirmation in batches; returns how many were refreshed. */
	int refreshAllGuardians() {
		UUID after = new UUID(0, 0);
		int total = 0;
		while (true) {
			UUID from = after;
			List<UUID> batch = this.tx.execute((status) -> this.jdbc.sql("""
					select user_id from guardian_profiles where user_id > :after order by user_id limit :n""")
				.param("after", from)
				.param("n", REFRESH_BATCH)
				.query(UUID.class)
				.list());
			if (batch == null || batch.isEmpty()) {
				return total;
			}
			this.tx.executeWithoutResult((status) -> this.jdbc
				.sql("select count(*) from (select refresh_adult_confirmation(u) from unnest(cast(:ids as uuid[])) u) r")
				.param("ids", batch.toArray(UUID[]::new))
				.query(Long.class)
				.single());
			total += batch.size();
			after = batch.getLast();
		}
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
				                                 and not g.custody_restricted and g.relationship_type = any(:relationships))))""")
			.param("id", userId)
			.param("cutoff", cutoff)
			.param("relationships", adultRelationships().toArray(String[]::new))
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
