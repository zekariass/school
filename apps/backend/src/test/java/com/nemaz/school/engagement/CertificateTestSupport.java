package com.nemaz.school.engagement;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.feed.FeedTestSupport;
import com.nemaz.school.support.CertificatesSwitch;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;

/**
 * A school with a class and the people around it (the feed fixture), certificates switched on, and the calls of the certificate API:
 * badges and awards, the school's art with real uploads, templates and the certificate itself.
 */
abstract class CertificateTestSupport extends FeedTestSupport {

	@Autowired
	protected PlatformConfigurationService configuration;

	/** A school with the feature on. */
	protected Feed certificateSchool(String label) {
		Feed f = feed(label);
		CertificatesSwitch.on(this.configuration, this.personas, f.schoolId());
		return f;
	}

	protected String certificates(Feed f) {
		return f.api() + "/certificates";
	}

	/** A MANUAL badge of the school (admin); returns its id. */
	protected UUID badge(Feed f, String code, String name) throws Exception {
		JsonNode created = call(HttpMethod.POST, f.api() + "/badges", f.admin(),
				Map.of("code", code, "names", Map.of("en", name), "descriptions", Map.of("en", name + " description"), "icon", "star",
						"criteriaType", "MANUAL"), 201);
		return uuid(created, "id");
	}

	/** Hands the MANUAL badge to the student (admin). */
	protected void award(Feed f, UUID student, UUID badge) throws Exception {
		call(HttpMethod.POST, f.api() + "/students/" + student + "/badges", f.admin(), Map.of("badgeId", badge), 200);
	}

	protected void revoke(Feed f, UUID student, UUID badge) {
		this.jdbc.update("update student_badges set revoked_at = now(), revoked_by = ? where student_id = ? and badge_id = ?",
				f.admin().userId(), student, badge);
	}

	/** A READY upload of purpose CERTIFICATE_ART by {@code who}; returns the media id. */
	protected UUID artUpload(Persona who, UUID schoolId) throws Exception {
		return UUID.fromString(uploadReady(who, "CERTIFICATE_ART", "art.jpg", "image/jpeg", MediaFixtures.jpeg(96, 64), school(schoolId))
			.get("id")
			.asString());
	}

	/** Registers a fresh upload as art of the kind (admin); returns the art row. */
	protected JsonNode art(Feed f, String kind, String name) throws Exception {
		return call(HttpMethod.POST, certificates(f) + "/art", f.admin(), Map.of("kind", kind, "name", name, "mediaId", artUpload(f.admin(), f.schoolId())), 201);
	}

	protected UUID artId(Feed f, String kind, String name) throws Exception {
		return uuid(art(f, kind, name), "id");
	}

	protected JsonNode template(Feed f, Map<String, Object> body) throws Exception {
		return call(HttpMethod.POST, certificates(f) + "/templates", f.admin(), body, 201);
	}

	protected Map<String, Object> map(Object... pairs) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			map.put((String) pairs[i], pairs[i + 1]);
		}
		return map;
	}

	protected String certificateUrl(Feed f, UUID student, UUID badge) {
		return f.api() + "/students/" + student + "/badges/" + badge + "/certificate";
	}

	protected String sheetUrl(Feed f, UUID classId, UUID badge) {
		return f.api() + "/classes/" + classId + "/badges/" + badge + "/certificates";
	}

	protected void setFamilies(Feed f, boolean on) {
		setting(f.schoolId(), "engagement.certificates.families_enabled", on);
	}

	protected static List<String> strings(JsonNode array) {
		List<String> list = new java.util.ArrayList<>();
		array.forEach((n) -> list.add(n.asString()));
		return list;
	}

	protected static UUID uuid(JsonNode node, String field) {
		return UUID.fromString(node.get(field).asString());
	}

	protected int count(String sql, Object... args) {
		return this.jdbc.queryForObject(sql, Integer.class, args);
	}

}
