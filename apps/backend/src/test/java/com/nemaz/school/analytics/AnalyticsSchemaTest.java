package com.nemaz.school.analytics;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Personas;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The privacy marker of the analytics store (M14a, D44): it holds a day, a school, a metric name, a dimension code and two
 * numbers, and nothing else. A new column, or any column that could hold a person, a child, a name, text, a device or an
 * address, fails the build; the decision (docs/Spec_Review.md D44) has to be revisited before this test is changed.
 */
@IntegrationTest
class AnalyticsSchemaTest {

	/** The only tables of the module and their only columns. */
	private static final Set<String> ALLOWED_COLUMNS = Set.of("day", "school_id", "metric", "dimension", "count", "sum");

	private static final Pattern FORBIDDEN = Pattern.compile(
			"user|student|child|guardian|parent|teacher|person|member|account|name|note|text|body|title|reason|comment|email|phone|ip|"
					+ "address|device|session|token|agent|actor|author|creator|owner|by_|_by|id_|_id$",
			Pattern.CASE_INSENSITIVE);

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	Personas personas;

	private List<String> analyticsTables() {
		return this.jdbc.queryForList("""
				select table_name from information_schema.tables
				where table_schema = current_schema() and table_name like 'analytics%' order by table_name""", String.class);
	}

	@Test
	void theStoreIsOneTableOfDailyAggregates() {
		assertThat(analyticsTables()).containsExactly("analytics_daily");
	}

	@Test
	void everyAnalyticsColumnIsOnTheAllowlist() {
		for (String table : analyticsTables()) {
			List<String> columns = this.jdbc.queryForList("""
					select column_name from information_schema.columns
					where table_schema = current_schema() and table_name = ? order by ordinal_position""", String.class, table);
			assertThat(columns).as("columns of " + table).isNotEmpty().allMatch(ALLOWED_COLUMNS::contains);
		}
	}

	@Test
	void noColumnCouldHoldAPersonOrText() {
		for (String table : analyticsTables()) {
			List<String> columns = this.jdbc.queryForList("""
					select column_name from information_schema.columns
					where table_schema = current_schema() and table_name = ?""", String.class, table);
			// school_id is the one identifier, of a school; everything else must pass the pattern
			assertThat(columns.stream().filter((c) -> !c.equals("school_id")).toList()).as("columns of " + table)
				.noneMatch((c) -> FORBIDDEN.matcher(c).find());
		}
	}

	@Test
	void dimensionsAreCodesNeverIdsOrSentences() {
		UUID school = this.personas.newSchool("analytics-schema");
		for (String bad : new String[] { Ids.newId().toString(), "a person@example.com", "lower", "A SENTENCE WITH SPACES",
				"X".repeat(41) }) {
			assertThatThrownBy(() -> insert(school, "classes.created", bad)).as(bad).isInstanceOf(DataIntegrityViolationException.class);
		}
		assertThatThrownBy(() -> insert(school, "Not A Metric", "")).isInstanceOf(DataIntegrityViolationException.class);
		try {
			insert(school, "import.completed", "STUDENTS");
			insert(school, "classes.created", "");
		}
		finally {
			this.jdbc.update("delete from analytics_daily where school_id = ?", school);
		}
	}

	private void insert(UUID school, String metric, String dimension) {
		this.jdbc.update("insert into analytics_daily (day, school_id, metric, dimension, count) values (current_date, ?, ?, ?, 1)", school,
				metric, dimension);
	}

}
