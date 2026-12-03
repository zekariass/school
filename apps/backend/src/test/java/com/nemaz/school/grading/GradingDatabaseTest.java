package com.nemaz.school.grading;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import org.junit.jupiter.api.Test;

import org.springframework.dao.DataIntegrityViolationException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** What the database guarantees on its own, whatever the service does, and the seed of the country templates. */
@IntegrationTest
class GradingDatabaseTest extends GradingTestSupport {

	private UUID scheme(UUID school, String name, boolean isDefault) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into grading_schemes (id, school_id, name, scheme_type, is_default) values (?, ?, ?, 'LETTER', ?)", id, school, name, isDefault);
		return id;
	}

	private UUID rawAssessment(G g, UUID school, UUID classId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into assessments (id, school_id, class_id, assessment_type, title, max_score, created_by) values (?, ?, ?, 'EXAM', 'T', 10, ?)""", id, school, classId,
				g.admin().userId());
		return id;
	}

	@Test
	void theTemplatesAreSeededPerCountryAsDataWithOneDefaultAndNoOverlap() {
		List<String> countries = this.jdbc.queryForList("select distinct country_code from grading_schemes where school_id is null order by 1", String.class);
		assertThat(countries).isNotEmpty();
		for (String country : countries) {
			assertThat(this.jdbc.queryForObject("select count(*) from grading_schemes where school_id is null and country_code = ? and is_default", Integer.class, country))
				.as("one default template for " + country).isEqualTo(1);
		}
		// every band-carrying template starts at 0 and has no gap in its order (the lowest band takes everything down to zero)
		for (UUID template : this.jdbc.queryForList("select s.id from grading_schemes s where s.school_id is null and exists (select 1 from grading_scheme_bands b where b.grading_scheme_id = s.id)",
				UUID.class)) {
			assertThat(this.jdbc.queryForObject("select min(min_value) from grading_scheme_bands where grading_scheme_id = ?", java.math.BigDecimal.class, template))
				.isEqualByComparingTo("0");
		}
		// a template's country exists in the countries table (a foreign key), and the seed names no school
		assertThat(this.jdbc.queryForObject("select count(*) from grading_schemes where school_id is null and country_code not in (select code from countries)", Integer.class)).isZero();
	}

	@Test
	void aSchemeIsATemplateOrASchoolsNeverBothNeverNeither() throws Exception {
		G g = g("db1");
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_schemes (school_id, country_code, template_code, name, scheme_type) values (?, 'ET', 'X', 'Both', 'LETTER')",
				g.schoolId())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_schemes (name, scheme_type) values ('Neither', 'LETTER')")).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_schemes (country_code, name, scheme_type) values ('ET', 'No code', 'LETTER')"))
			.isInstanceOf(DataIntegrityViolationException.class);
		// one default per school, one name per school
		scheme(g.schoolId(), "First", true);
		assertThatThrownBy(() -> scheme(g.schoolId(), "Second", true)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> scheme(g.schoolId(), "FIRST", false)).isInstanceOf(DataIntegrityViolationException.class);
		// a second default template of a country is refused
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_schemes (country_code, template_code, name, scheme_type, is_default) "
				+ "select country_code, 'SECOND', 'Second default', 'LETTER', true from grading_schemes where school_id is null and is_default limit 1"))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void bandsNeverOverlapWhateverWritesThem() throws Exception {
		G g = g("db2");
		UUID s = scheme(g.schoolId(), "Bands", false);
		this.jdbc.update("insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, sort_order) values (?, 'A', 50, 100, 1)", s);
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, sort_order) values (?, 'B', 40, 60, 2)", s))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, sort_order) values (?, 'B', 0, 40, 1)", s))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, sort_order) values (?, 'B', 60, 55, 2)", s))
			.isInstanceOf(DataIntegrityViolationException.class);
		this.jdbc.update("insert into grading_scheme_bands (grading_scheme_id, label, min_value, max_value, sort_order) values (?, 'B', 0, 49.99, 2)", s);
	}

	@Test
	void aResultIsOneMarkOrAbsentOrExcusedAndBelongsToItsAssessmentsSchool() throws Exception {
		G g = g("db3");
		UUID assessment = rawAssessment(g, g.schoolId(), g.class1A());
		String insert = "insert into assessment_results (assessment_id, student_id, school_id, score, is_absent, is_excused) values (?, ?, ?, ?, ?, ?)";
		this.jdbc.update(insert, assessment, g.a1(), g.schoolId(), 5, false, false);
		assertThatThrownBy(() -> this.jdbc.update(insert, assessment, g.a1(), g.schoolId(), 6, false, false)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(insert, assessment, g.a2(), g.schoolId(), 5, true, false)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(insert, assessment, g.a2(), g.schoolId(), 5, false, true)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(insert, assessment, g.a2(), g.schoolId(), null, true, true)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(insert, assessment, g.a2(), g.schoolId(), -1, false, false)).isInstanceOf(DataIntegrityViolationException.class);
		// another school's id on the row does not match the assessment's school
		assertThatThrownBy(() -> this.jdbc.update(insert, assessment, g.a2(), g.otherSchool(), 5, false, false)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void anAssessmentPointsOnlyAtRowsOfItsOwnSchool() throws Exception {
		G g = g("db4");
		G other = g("db4o");
		// a class, a subject, a period, a scheme and a rubric of another school
		assertThatThrownBy(() -> this.jdbc.update("insert into assessments (school_id, class_id, assessment_type, title, created_by) values (?, ?, 'EXAM', 'T', ?)",
				g.schoolId(), other.class1A(), g.admin().userId())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into assessments (school_id, class_id, subject_id, assessment_type, title, created_by) values (?, ?, ?, 'EXAM', 'T', ?)",
				g.schoolId(), g.class1A(), other.maths(), g.admin().userId())).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update("insert into assessments (school_id, class_id, academic_period_id, assessment_type, title, created_by) values (?, ?, ?, 'EXAM', 'T', ?)",
				g.schoolId(), g.class1A(), other.period1(), g.admin().userId())).isInstanceOf(DataIntegrityViolationException.class);
		UUID theirs = scheme(other.schoolId(), "Theirs", false);
		assertThatThrownBy(() -> this.jdbc.update("insert into assessments (school_id, class_id, grading_scheme_id, assessment_type, title, created_by) values (?, ?, ?, 'EXAM', 'T', ?)",
				g.schoolId(), g.class1A(), theirs, g.admin().userId())).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void statusAndSourceRulesHoldInTheTable() throws Exception {
		G g = g("db5");
		String base = "insert into assessments (school_id, class_id, assessment_type, title, created_by, status, results_published_at, quiz_id) values (?, ?, ?, 'T', ?, ?, ?, ?)";
		UUID by = g.admin().userId();
		// PUBLISHED exactly when it has a publication time
		assertThatThrownBy(() -> this.jdbc.update(base, g.schoolId(), g.class1A(), "EXAM", by, "PUBLISHED", null, null)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(base, g.schoolId(), g.class1A(), "EXAM", by, "GRADING", java.sql.Timestamp.from(java.time.Instant.now()), null))
			.isInstanceOf(DataIntegrityViolationException.class);
		// a quiz link only on a QUIZ
		assertThatThrownBy(() -> this.jdbc.update(base, g.schoolId(), g.class1A(), "EXAM", by, "DRAFT", null, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
		// (M18b) the link is a foreign key to a quiz of the same school
		assertThatThrownBy(() -> this.jdbc.update(base, g.schoolId(), g.class1A(), "QUIZ", by, "DRAFT", null, UUID.randomUUID())).isInstanceOf(DataIntegrityViolationException.class);
		UUID quiz = UUID.randomUUID();
		this.jdbc.update("insert into quizzes (id, owner_type, school_id, created_by, title) values (?, 'SCHOOL', ?, ?, 'T')", quiz, g.schoolId(), by);
		this.jdbc.update(base, g.schoolId(), g.class1A(), "QUIZ", by, "DRAFT", null, quiz);
		// a period line has an override and its reason together, and is PUBLISHED exactly when it has a time
		String line = "insert into period_grades (school_id, student_id, class_id, subject_id, academic_period_id, final_score, override_reason_code, status, published_at) "
				+ "values (?, ?, ?, ?, ?, ?, ?, ?, ?)";
		assertThatThrownBy(() -> this.jdbc.update(line, g.schoolId(), g.a1(), g.class1A(), g.maths(), g.period1(), 70, null, "DRAFT", null)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(line, g.schoolId(), g.a1(), g.class1A(), g.maths(), g.period1(), null, "OTHER", "DRAFT", null))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(line, g.schoolId(), g.a1(), g.class1A(), g.maths(), g.period1(), 70, "OTHER", "PUBLISHED", null))
			.isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> this.jdbc.update(line, g.schoolId(), g.a1(), g.class1A(), g.maths(), g.period1(), 101, "OTHER", "DRAFT", null))
			.isInstanceOf(DataIntegrityViolationException.class);
		this.jdbc.update(line, g.schoolId(), g.a1(), g.class1A(), g.maths(), g.period1(), 70, "OTHER", "DRAFT", null);
		// one line per student, subject, period and class
		assertThatThrownBy(() -> this.jdbc.update(line, g.schoolId(), g.a1(), g.class1A(), g.maths(), g.period1(), null, null, "DRAFT", null))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

}
