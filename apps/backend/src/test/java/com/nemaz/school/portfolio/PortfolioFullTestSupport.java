package com.nemaz.school.portfolio;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;

import org.junit.jupiter.api.AfterEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;

/**
 * The fixtures of the full portfolio (M20): a school that has been given it ({@code portfolio.full.enabled}), collections, rubrics of
 * the gradebook and a tiny curriculum to tag against. Everything is created by the same API calls (or the same rows) a client or
 * the gradebook would make.
 */
public abstract class PortfolioFullTestSupport extends PortfolioTestSupport {

	private static final AtomicInteger SEQUENCE = new AtomicInteger();

	@Autowired
	protected CacheManager caches;

	@AfterEach
	void removeFullPortfolioFeatureOverrides() {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum'");
		this.caches.getCache("school-configuration").clear();
	}

	/** The fixture school of {@link #pf}, with the full portfolio switched on. */
	protected Pf pff(String label) {
		Pf p = pf(label);
		full(p, true);
		return p;
	}

	protected void full(Pf p, boolean on) {
		setting(p.schoolId(), "portfolio.full.enabled", on);
	}

	protected String collections(Pf p) {
		return p.api() + "/portfolio/collections";
	}

	protected String collection(Pf p, Object id) {
		return collections(p) + "/" + id;
	}

	/** A DRAFT collection of the student holding the given items. */
	protected UUID draftCollection(Pf p, Persona student, String title, List<UUID> items) throws Exception {
		return id(post(collections(p), student, body("title", title, "description", "about " + title, "itemIds", items), 201));
	}

	/** A collection that went to APPROVED (the lead approves) with the given audience. */
	protected UUID approvedCollection(Pf p, Persona student, String title, List<UUID> items, String visibility) throws Exception {
		UUID id = id(post(collections(p), student, body("title", title, "itemIds", items, "visibility", visibility, "classId", p.classId()), 201));
		post(collection(p, id) + "/submit", student, null, 200);
		post(collection(p, id) + "/review", p.lead(), body("decision", "APPROVE"), 200);
		return id;
	}

	protected String collectionStatus(UUID id) {
		return this.jdbc.queryForObject("select status from portfolio_collections where id = ?", String.class, id);
	}

	// --- rubrics (M18a tables, written the way the gradebook writes them) --------------------------

	/** A rubric of two criteria (weights 1 and 2), three levels each worth 1, 2 and 3 points: it gives at most 9. */
	protected record Rubric(UUID id, UUID c1, List<UUID> levels1, UUID c2, List<UUID> levels2) {
	}

	protected Rubric rubric(UUID schoolId, Persona owner, String visibility) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into assessment_rubrics (id, school_id, owner_id, title, visibility) values (?, ?, ?, ?, ?)", id, schoolId,
				owner.userId(), "Rubric " + SEQUENCE.incrementAndGet(), visibility);
		UUID c1 = criterion(id, "Ideas", 1, 1);
		UUID c2 = criterion(id, "Presentation", 2, 2);
		return new Rubric(id, c1, levels(c1), c2, levels(c2));
	}

	private UUID criterion(UUID rubric, String title, int weight, int order) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into rubric_criteria (id, rubric_id, title, weight, sort_order) values (?, ?, ?, ?, ?)", id, rubric, title, weight, order);
		return id;
	}

	private List<UUID> levels(UUID criterion) {
		List<UUID> ids = new ArrayList<>();
		String[] labels = { "Beginning", "Developing", "Secure" };
		for (int n = 0; n < 3; n++) {
			UUID id = Ids.newId();
			this.jdbc.update("insert into rubric_levels (id, criterion_id, label, points, sort_order) values (?, ?, ?, ?, ?)", id, criterion, labels[n], n + 1, n + 1);
			ids.add(id);
		}
		return ids;
	}

	/** The scores of a request that picks level {@code n} (0 to 2) of both criteria. */
	protected List<Object> scores(Rubric r, int n1, int n2) {
		return List.of(body("criterionId", r.c1(), "levelId", r.levels1().get(n1), "comment", "ideas comment"),
				body("criterionId", r.c2(), "levelId", r.levels2().get(n2)));
	}

	protected JsonNode feedback(Pf p, UUID item, Persona who, Object body, int status) throws Exception {
		return post(p.item(item) + "/feedback", who, body, status);
	}

	// --- a tiny curriculum --------------------------------------------------------------------------

	/** The school gets the curriculum feature and an invented curriculum in force; returns the ids of two objectives. */
	protected List<UUID> curriculum(Pf p) {
		this.jdbc.update("delete from feature_overrides where feature_key = 'curriculum' and school_id = ?", p.schoolId());
		this.jdbc.update("insert into feature_overrides (feature_key, scope_type, school_id, enabled) values ('curriculum', 'SCHOOL', ?, true)", p.schoolId());
		this.caches.getCache("school-configuration").clear();
		String country = this.jdbc.queryForObject("select country_code from schools where id = ?", String.class, p.schoolId());
		UUID system = Ids.newId();
		this.jdbc.update("insert into education_systems (id, country_code, code, name) values (?, ?, ?, ?)", system, country,
				"PF_" + SEQUENCE.incrementAndGet() + "_" + System.nanoTime() % 100000, "Test system");
		UUID version = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_versions (id, education_system_id, name, version_label, effective_from, effective_to, status)
				values (?, ?, 'Test curriculum', ?, ?, null, 'ACTIVE')""", version, system, "v" + SEQUENCE.incrementAndGet(),
				java.sql.Date.valueOf(LocalDate.now().minusYears(1)));
		UUID level = Ids.newId();
		this.jdbc.update("insert into academic_levels (id, curriculum_version_id, code, name_i18n, sequence) values (?, ?, 'L1', '{\"en\":\"Level\"}'::jsonb, 1)",
				level, version);
		UUID subject = Ids.newId();
		this.jdbc.update("insert into curriculum_subjects (id, curriculum_version_id, code, name_i18n) values (?, ?, 'S1', '{\"en\":\"Subject\"}'::jsonb)",
				subject, version);
		UUID topic = Ids.newId();
		this.jdbc.update("""
				insert into curriculum_topics (id, curriculum_version_id, curriculum_subject_id, academic_level_id, parent_topic_id, title_i18n, sequence)
				values (?, ?, ?, ?, null, '{"en":"Counting"}'::jsonb, 1)""", topic, version, subject, level);
		List<UUID> objectives = new ArrayList<>();
		for (int n = 1; n <= 2; n++) {
			UUID id = Ids.newId();
			this.jdbc.update("""
					insert into learning_objectives (id, curriculum_version_id, curriculum_topic_id, code, description_i18n, sequence)
					values (?, ?, ?, ?, '{"en":"Count"}'::jsonb, ?)""", id, version, topic, "OBJ-" + n, n);
			objectives.add(id);
		}
		return objectives;
	}

	/** The ids of the elements of an array node. */
	protected static List<String> idList(JsonNode array) {
		List<String> ids = new ArrayList<>();
		array.forEach((item) -> ids.add(item.get("id").asString()));
		return ids;
	}

	protected int count(String sql, Object... args) {
		return this.jdbc.queryForObject(sql, Integer.class, args);
	}

	protected void put(String url, Persona who, int status) throws Exception {
		call(HttpMethod.PUT, url, who, null, status);
	}

}
