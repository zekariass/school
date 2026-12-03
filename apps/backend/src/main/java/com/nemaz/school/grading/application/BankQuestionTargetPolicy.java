package com.nemaz.school.grading.application;

import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.grading.application.BankModels.BankStatus;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Who may read and tag a bank question with learning objectives (the {@link CurriculumTargetPolicy} of {@code BANK_QUESTION}):
 * {@link BankAccess}'s own rule, not a second copy. Reading needs the right to read the bank; tagging the right to edit the
 * question, an ACTIVE bank and a question that is not retired. The objectives of a platform question are readable by teachers and
 * tagged by the writers of platform banks. A tag says nothing about a solution.
 */
@Component
class BankQuestionTargetPolicy implements CurriculumTargetPolicy {

	private final JdbcClient jdbc;

	private final BankAccess banks;

	BankQuestionTargetPolicy(JdbcClient jdbc, BankAccess banks) {
		this.jdbc = jdbc;
		this.banks = banks;
	}

	private record Target(UUID bankId, UUID schoolId, UUID createdBy, boolean retired) {
	}

	private Optional<Target> target(UUID questionId) {
		return this.jdbc.sql("select bank_id, school_id, created_by, status = 'RETIRED' as retired from bank_questions where id = :id")
			.param("id", questionId)
			.query((rs, i) -> new Target(Rows.uuid(rs, "bank_id"), Rows.uuid(rs, "school_id"), Rows.uuid(rs, "created_by"), rs.getBoolean("retired")))
			.optional();
	}

	private BankAccess.BankRow bank(UUID bankId) {
		return this.jdbc.sql("select " + BankAccess.COLUMNS + " from question_banks b where b.id = :id").param("id", bankId).query(BankAccess::row).single();
	}

	@Override
	public CurriculumTargetType targetType() {
		return CurriculumTargetType.BANK_QUESTION;
	}

	@Override
	public boolean canRead(CurrentUser user, UUID targetId) {
		return target(targetId).filter((t) -> {
			if (t.schoolId() == null) {
				return this.banks.writesPlatformBanks(user) || (this.banks.teachesAnywhere(user) && bank(t.bankId()).status() == BankStatus.ACTIVE);
			}
			return this.banks.findSchool(user, t.schoolId()).filter((c) -> this.banks.canRead(c, bank(t.bankId()))).isPresent();
		}).isPresent();
	}

	@Override
	public boolean canTag(CurrentUser user, UUID targetId) {
		return target(targetId).filter((t) -> !t.retired()).filter((t) -> {
			if (t.schoolId() == null) {
				return this.banks.writesPlatformBanks(user) && bank(t.bankId()).status() == BankStatus.ACTIVE;
			}
			return this.banks.findSchool(user, t.schoolId())
				.filter((c) -> {
					BankAccess.BankRow b = bank(t.bankId());
					return b.status() == BankStatus.ACTIVE && this.banks.canEdit(c, b, t.createdBy());
				})
				.isPresent();
		}).isPresent();
	}

	@Override
	public Optional<UUID> schoolOf(UUID targetId) {
		return target(targetId).flatMap((t) -> Optional.ofNullable(t.schoolId()));
	}

}
