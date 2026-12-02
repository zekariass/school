package com.nemaz.school.curriculum;

import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Personas;
import org.junit.jupiter.api.AfterEach;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Small, invented curriculum fixtures and schools with the {@code curriculum} feature on. Nothing here is a real syllabus: the
 * names are placeholders and every education system gets a unique code, so tests do not see each other's data (they all share one
 * database). Countries come from the school row, never from a literal.
 */
public abstract class CurriculumTestSupport {

	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@Autowired
	protected JdbcTemplate jdbc;

	@Autowired
	protected Personas personas;

	@Autowired
	protected CacheManager caches;

	@AfterEach
	void removeCurriculumFeatureOverrides() {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum'");
		this.caches.getCache("school-configuration").clear();
	}

	/** A new school on SCHOOL_BASIC (which entitles the curriculum) with the feature switched on for it. */
	protected UUID curriculumSchool(String label) {
		UUID school = this.personas.newSchool(label);
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", school);
		setFeature(school, true);
		return school;
	}

	protected void setFeature(UUID school, boolean enabled) {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum' and school_id = ?", school);
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) values ('curriculum', 'SCHOOL', ?, ?)",
				school, enabled);
		this.caches.getCache("school-configuration").clear();
	}

	protected String countryOf(UUID school) {
		return this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, school);
	}

	/** An education system of {@code country} (null: international). */
	protected UUID system(String country) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, ?)", id, country,
				"SYS_" + SEQUENCE.incrementAndGet() + "_" + System.nanoTime() % 100000, "Test system");
		return id;
	}

	protected UUID version(UUID system, String status, LocalDate from, LocalDate to) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, effective_to, status)
				values (?, ?, 'Test curriculum', ?, ?, ?, ?)""", id, system, "v" + SEQUENCE.incrementAndGet(),
				java.sql.Date.valueOf(from), (to == null) ? null : java.sql.Date.valueOf(to), status);
		return id;
	}

	protected UUID level(UUID version, String code, int sequence) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) "
				+ "values (?, ?, ?, ?::jsonb, ?)", id, version, code, "{\"en\":\"Level " + code + "\"}", sequence);
		return id;
	}

	protected UUID subject(UUID version, String code) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, ?, ?::jsonb)", id,
				version, code, "{\"en\":\"Subject " + code + "\"}");
		return id;
	}

	protected UUID topic(UUID version, UUID subject, UUID level, UUID parent, String title, int sequence) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, parent_topic_id,
				                               title_i18n, sequence)
				values (?, ?, ?, ?, ?, ?::jsonb, ?)""", id, version, subject, level, parent, "{\"en\":\"" + title + "\"}", sequence);
		return id;
	}

	protected UUID objective(UUID version, UUID topic, String code, String description, int sequence) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence)
				values (?, ?, ?, ?, ?::jsonb, ?)""", id, version, topic, code, "{\"en\":\"" + description + "\"}", sequence);
		return id;
	}

	/** A one-level, one-subject, one-topic version with two objectives: enough to tag against. */
	protected record Mini(UUID system, UUID version, UUID level, UUID subject, UUID topic, UUID first, UUID second) {
	}

	protected Mini mini(String country, String status, LocalDate from, LocalDate to) {
		UUID system = system(country);
		UUID version = version(system, status, from, to);
		UUID level = level(version, "L1", 1);
		UUID subject = subject(version, "S1");
		UUID topic = topic(version, subject, level, null, "Counting", 1);
		return new Mini(system, version, level, subject, topic, objective(version, topic, "OBJ-1", "Count to ten", 1),
				objective(version, topic, "OBJ-2", "Count to one hundred", 2));
	}

	/** An ACTIVE, open-ended mini curriculum that has been in force since last year. */
	protected Mini inForce(String country) {
		return mini(country, "ACTIVE", LocalDate.now().minusYears(1), null);
	}

}
