package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.grading.application.ExamModels.ResultsRelease;
import com.nemaz.school.grading.application.ExamSittings.Sitting;
import com.nemaz.school.grading.application.QuizGrader.Normalized;
import com.nemaz.school.grading.application.QuizModels.QuestionType;
import com.nemaz.school.grading.application.QuizModels.QuizAnswerKey;
import com.nemaz.school.grading.application.QuizPaperModels.PaperOption;
import com.nemaz.school.grading.application.QuizPaperModels.PaperPair;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The pure rules of online exams: networks, deadlines, the CSV of bank questions and the ids given at publication. */
class ExamRulesTest {

	@Test
	void networksAreAddressesOrRangesWithoutHostBits() {
		assertThat(ExamNetworks.normalize(List.of(" 10.20.0.0/16 ", "192.0.2.7", "2001:DB8:1::/48", "10.20.0.0/16")))
			.containsExactly("10.20.0.0/16", "192.0.2.7/32", "2001:db8:1::/48");
		assertThat(ExamNetworks.normalize(null)).isEmpty();
		for (String bad : List.of("", "10.0.0.1/24", "10.0.0.0/7", "2001:db8::/15", "10.0.0.0/", "10.0.0.0/x", "localhost", "::ffff:10.0.0.0/120", "10.0.0.0/16/1")) {
			assertThatThrownBy(() -> ExamNetworks.normalize(List.of(bad))).as(bad).isInstanceOf(ApiException.class);
		}
	}

	@Test
	void theDeadlineIsTheStudentsOwnTimeNeverPastTheClosingTime() {
		Instant opens = Instant.parse("2030-01-01T08:00:00Z");
		Sitting sitting = new Sitting(null, null, null, null, null, opens, opens.plus(Duration.ofMinutes(100)), 3600, 10, null, List.of(), true, true, true,
				ResultsRelease.MANUAL, 5, 0);
		assertThat(sitting.deadline(opens, 0)).isEqualTo(opens.plus(Duration.ofMinutes(60)));
		assertThat(sitting.deadline(opens, 25)).isEqualTo(opens.plus(Duration.ofMinutes(75)));
		assertThat(sitting.deadline(opens, 100)).isEqualTo(opens.plus(Duration.ofMinutes(100)));
		assertThat(sitting.deadline(opens.plus(Duration.ofMinutes(90)), 0)).isEqualTo(opens.plus(Duration.ofMinutes(100)));
	}

	@Test
	void everyIdIsNewAndTheKeyFollowsIt() {
		List<PaperOption> options = List.of(new PaperOption("o1", "Cow"), new PaperOption("o2", "Cat"));
		List<PaperOption> targets = List.of(new PaperOption("o1", "Moo"), new PaperOption("o2", "Meow"));
		AtomicInteger n = new AtomicInteger();
		QuizAnswerKey key = new QuizAnswerKey(null, null, null, null, null, null, null, List.of(new PaperPair("o1", "o1"), new PaperPair("o2", "o2")), null);
		Normalized fresh = QuizGrader.withFreshIds(options, targets, key, () -> "n" + n.incrementAndGet());
		assertThat(fresh.options()).extracting(PaperOption::id).containsExactly("n1", "n2");
		assertThat(fresh.targets()).extracting(PaperOption::id).containsExactly("n3", "n4");
		assertThat(fresh.key().pairs()).containsExactly(new PaperPair("n1", "n3"), new PaperPair("n2", "n4"));
		Normalized choice = QuizGrader.withFreshIds(options, List.of(), new QuizAnswerKey("o2", List.of("o1"), null, null, null, null, null, null, List.of("o2", "o1")),
				() -> "m" + n.incrementAndGet());
		assertThat(choice.key().optionId()).isEqualTo(choice.options().get(1).id());
		assertThat(choice.key().optionIds()).containsExactly(choice.options().get(0).id());
		assertThat(choice.key().order()).containsExactly(choice.options().get(1).id(), choice.options().get(0).id());
		assertThat(QuizGrader.withFreshIds(options, List.of(), null, () -> "e" + n.incrementAndGet()).key()).isNull();
	}

	@Test
	void theCsvIsReadByTypeAndProblemsCarryNoContent() {
		BankImport.Parsed parsed = BankImport.parse("﻿type,prompt,options,targets,answer,points\n"
				+ "matching,Match,Cow|Cat,Meow|Moo,2|1,3\n\nORDERING,Order,B|A,,2|1,\nNUMERIC,How much,,,\"1.5~0.1\",2.50\n");
		assertThat(parsed.problems()).isEmpty();
		assertThat(parsed.questions()).extracting((l) -> l.question().type()).containsExactly(QuestionType.MATCHING, QuestionType.ORDERING, QuestionType.NUMERIC);
		assertThat(parsed.questions().get(0).question().key().pairs()).containsExactly(new PaperPair("o1", "t2"), new PaperPair("o2", "t1"));
		assertThat(parsed.questions().get(1).question().key().order()).containsExactly("o2", "o1");
		assertThat(parsed.questions().get(2).question().points()).isEqualByComparingTo(new BigDecimal("2.5"));
		assertThat(parsed.questions().get(2).question().key().tolerance()).isEqualByComparingTo("0.1");

		BankImport.Parsed bad = BankImport.parse("type,prompt,answer,points,difficulty\nTRUE_FALSE,secret words,maybe,,\nTRUE_FALSE,secret words,true,0,\n"
				+ "TRUE_FALSE,secret words,true,1,9\nSINGLE_CHOICE,secret words,1,,\n");
		assertThat(bad.problems()).extracting(BankModels.ImportProblem::code).containsExactly("answer_invalid", "points_invalid", "difficulty_invalid", "answer_invalid");
		assertThat(bad.problems().toString()).doesNotContain("secret");
		assertThat(BankImport.parse("name,value\n").problems()).extracting(BankModels.ImportProblem::code).containsExactly("header_invalid");
		assertThat(BankImport.parse("type,prompt\n").problems()).extracting(BankModels.ImportProblem::code).containsExactly("file_empty");
		assertThat(BankImport.parse("type,prompt\n\"never closed").problems()).extracting(BankModels.ImportProblem::code).containsExactly("file_malformed");
		StringBuilder many = new StringBuilder("type,prompt,answer\n");
		for (int i = 0; i < BankImport.MAX_QUESTIONS + 1; i++) {
			many.append("TRUE_FALSE,q,true\n");
		}
		assertThat(BankImport.parse(many.toString()).problems()).extracting(BankModels.ImportProblem::code).containsExactly("too_many_rows");
	}

	@Test
	void theStaffRecordsWithSolutionsDoNotPrintThem() {
		QuizAnswerKey key = new QuizAnswerKey(null, null, null, List.of("CANARY"), false, null, null, null, null);
		BankModels.QuestionRequest request = new BankModels.QuestionRequest(QuestionType.SHORT_TEXT, "CANARY", null, null, key, BigDecimal.ONE, "CANARY", 1, "en");
		assertThat(request.toString()).doesNotContain("CANARY");
		assertThat(new BankModels.QuestionUpdateRequest(1, request).toString()).doesNotContain("CANARY");
		assertThat(new BankModels.ImportRequest("CANARY").toString()).doesNotContain("CANARY");
		assertThat(new ExamModels.AccessCode("CANARY").toString()).doesNotContain("CANARY");
		assertThat(new ExamPaperModels.ExamStartRequest("CANARY-device-key-0000", "CANARY", null).toString()).doesNotContain("CANARY");
		List<Object> others = new ArrayList<>();
		others.add(new ExamPaperModels.ExamSubmitRequest("CANARY-device-key-0000", null));
		others.add(new ExamPaperModels.ExamPageRequest("CANARY-device-key-0000", 0));
		assertThat(others.toString()).doesNotContain("CANARY");
	}

}
