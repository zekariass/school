package com.nemaz.school.tutors;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.support.Persona;
import com.nemaz.school.tutoring.application.GroupJobs;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The HOME group class tests (M47d) on top of the home tutorials' world: group classes switched on besides the marketplace and home tutorials,
 * a tutor with an ACTIVE HOME service covering an area, families with children of 9 (and adults), a HOME class made through the API and
 * approved with SQL (the review has its own test), weekly times created, given a venue and published through the API, and the clean-up of
 * everything the tests write about group classes (before the reference rows the tests made).
 */
abstract class GroupHomeTestSupport extends HomeRequestTestSupport {

	static final String TEACHING = "/api/v1/tutoring/teaching";

	static final String PLACES = "/api/v1/tutoring/group-places";

	static final String CLASSES = "/api/v1/tutoring/group-classes";

	static final String TEACHING_PLACES = TEACHING + "/group-places";

	static final String VENUE = "Bole Medhanialem, house 12, behind the blue gate";

	@Autowired
	protected GroupJobs groupJobs;

	@Autowired
	protected TransactionTemplate txn;

	@BeforeEach
	void groupHomeOn() {
		set("tutoring.group_classes_enabled", true);
		set("classroom.cost.fx.ETB", 130);
	}

	@AfterEach
	void wipeGroupHome() {
		this.txn.executeWithoutResult((status) -> {
			this.jdbc.execute("set local session_replication_role = replica");
			this.jdbc.update("delete from tutoring_group_places");
			this.jdbc.update("delete from tutoring_learner_blocks where source_type = 'GROUP_PLACE'");
			this.jdbc.update("delete from tutor_time_blocks where source_type = 'GROUP_SESSION'");
			this.jdbc.update("delete from tutoring_group_sessions");
			this.jdbc.update("delete from tutoring_group_sections");
			this.jdbc.update("delete from tutoring_group_classes");
		});
	}

	/** The tutor's HOME class for children (PRIMARY), published; {@code min} and {@code max} learners; the informative price when not null. */
	protected UUID homeClass(World w, int min, int max, Long price) throws Exception {
		return homeClass(w, min, max, price, List.of("PRIMARY"));
	}

	protected UUID homeClass(World w, int min, int max, Long price, List<String> ageGroups) throws Exception {
		var body = map("title", "Maths club at home", "description", "A small group that meets at a place near you", "subjectId", subjectIds(w.tutor()).get(0),
				"ageGroups", ageGroups, "sessionMinutes", 60, "minLearners", min, "maxLearners", max, "deliveryMode", "HOME", "areaId", w.serviceArea());
		if (price != null) {
			body.put("pricePerSessionMinor", price);
		}
		JsonNode created = call(HttpMethod.POST, TEACHING + "/group-classes", w.tutor(), body, 201);
		UUID id = id(created, "id");
		this.jdbc.update("update tutoring_group_classes set status = 'PUBLISHED', submitted_at = now(), published_at = now() where id = ?", id);
		return id;
	}

	/** A draft weekly time of the class: {@code count} sessions from the day {@code days} ahead at 10:00 UTC. */
	protected UUID draftSection(World w, UUID classId, int days, int count, Instant deadline) throws Exception {
		Instant first = day(days);
		LocalDate date = LocalDate.ofInstant(first, ZoneOffset.UTC);
		JsonNode created = call(HttpMethod.POST, TEACHING + "/group-classes/" + classId + "/sections", w.tutor(), map("dayOfWeek", date.getDayOfWeek().getValue(),
				"startTime", LocalTime.of(10, 0).toString(), "timeZone", "UTC", "firstSessionOn", date.toString(), "sessionCount", count, "enrolmentDeadline",
				(deadline == null) ? null : deadline.toString()), 201);
		assertThat(created.get("deliveryMode").asString()).isEqualTo("HOME");
		return id(created, "id");
	}

	/** A weekly time with its venue, published: the section id. */
	protected UUID publishedSection(World w, UUID classId, int days, int count, Instant deadline) throws Exception {
		UUID section = draftSection(w, classId, days, count, deadline);
		call(HttpMethod.PUT, TEACHING + "/group-sections/" + section + "/venue", w.tutor(), map("venue", VENUE), 200);
		JsonNode published = call(HttpMethod.POST, TEACHING + "/group-sections/" + section + "/publish", w.tutor(), null, 200);
		assertThat(published.get("status").asString()).isEqualTo("OPEN");
		return section;
	}

	/** The request of the world's family (its child of 9) for a place: the place id. */
	protected UUID request(World w, UUID section) throws Exception {
		return id(requestCall(w.family(), w.learnerId(), section, 201), "id");
	}

	protected JsonNode requestCall(Persona family, UUID learner, UUID section, int status) throws Exception {
		return call(HttpMethod.POST, PLACES, family, map("learnerId", learner, "sectionId", section), status);
	}

	protected void accept(World w, UUID place) throws Exception {
		call(HttpMethod.POST, TEACHING_PLACES + "/" + place + "/accept", w.tutor(), null, 200);
	}

	protected String placeStatus(UUID place) {
		return this.jdbc.queryForObject("select status from tutoring_group_places where id = ?", String.class, place);
	}

	protected String sectionStatus(UUID section) {
		return this.jdbc.queryForObject("select status from tutoring_group_sections where id = ?", String.class, section);
	}

	protected String venueEnvelope(UUID section) {
		return this.jdbc.queryForObject("select venue_envelope from tutoring_group_sections where id = ?", String.class, section);
	}

	protected int notices(UUID user, String type) {
		Integer n = this.jdbc.queryForObject("select count(*) from notifications where user_id = ? and type_code = ?", Integer.class, user, type);
		return (n != null) ? n : 0;
	}

	protected int countAudit(String action) {
		Integer n = this.jdbc.queryForObject("select count(*) from audit_logs where action = ?", Integer.class, action);
		return (n != null) ? n : 0;
	}

}
