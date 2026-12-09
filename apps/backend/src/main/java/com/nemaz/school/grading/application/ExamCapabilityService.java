package com.nemaz.school.grading.application;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.grading.application.ExamModels.Capabilities;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What menus and links need to know about online exams (M42), from the same rules the actions use. */
@Service
@Transactional(readOnly = true)
public class ExamCapabilityService {

	private final SchoolGate gate;

	private final ExamAccess exams;

	private final BankAccess banks;

	private final ExamAttemptService attempts;

	ExamCapabilityService(SchoolGate gate, ExamAccess exams, BankAccess banks, ExamAttemptService attempts) {
		this.gate = gate;
		this.exams = exams;
		this.banks = banks;
		this.attempts = attempts;
	}

	/** 404 for a school the caller cannot see; otherwise always an answer. */
	public Capabilities of(CurrentUser user, UUID schoolId) {
		this.gate.requireVisible(user, schoolId);
		return new Capabilities(this.exams.enabled(schoolId), this.banks.findSchool(user, schoolId).isPresent(), this.attempts.hasExams(user, schoolId));
	}

}
