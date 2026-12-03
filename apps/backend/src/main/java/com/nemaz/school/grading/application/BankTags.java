package com.nemaz.school.grading.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveTag;
import com.nemaz.school.grading.application.BankAccess.Caller;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The learning objectives of a bank question (M42 over the M16 tagging port). The bank's rules come first (a bank the caller may
 * not read is 404), then {@link CurriculumTagging} checks the right to tag, the objectives and the school's {@code curriculum}
 * feature.
 */
@Service
@Transactional
public class BankTags {

	private final BankAccess banks;

	private final CurriculumTagging tagging;

	private final JdbcClient jdbc;

	BankTags(BankAccess banks, CurriculumTagging tagging, JdbcClient jdbc) {
		this.banks = banks;
		this.tagging = tagging;
		this.jdbc = jdbc;
	}

	@Transactional(readOnly = true)
	public List<ObjectiveTag> get(CurrentUser user, UUID schoolId, UUID bankId, UUID questionId) {
		require(user, schoolId, bankId, questionId);
		return this.tagging.tagsOf(user, CurriculumTargetType.BANK_QUESTION, questionId);
	}

	public List<ObjectiveTag> replace(CurrentUser user, UUID schoolId, UUID bankId, UUID questionId, List<UUID> objectiveIds) {
		require(user, schoolId, bankId, questionId);
		return this.tagging.replaceTags(user, CurriculumTargetType.BANK_QUESTION, questionId, objectiveIds);
	}

	private void require(CurrentUser user, UUID schoolId, UUID bankId, UUID questionId) {
		Caller caller = (schoolId == null) ? this.banks.platform(user) : this.banks.school(user, schoolId);
		this.banks.require(caller, bankId, false);
		boolean found = this.jdbc.sql("select exists (select 1 from bank_questions where id = :id and bank_id = :bank)")
			.param("id", questionId)
			.param("bank", bankId)
			.query(Boolean.class)
			.single();
		if (!found) {
			throw ApiException.notFound("exam.question_not_found");
		}
	}

}
