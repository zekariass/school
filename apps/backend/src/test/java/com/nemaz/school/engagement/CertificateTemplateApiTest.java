package com.nemaz.school.engagement;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.CertificatesSwitch;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Certificate templates (rule book C4, D75): who manages them, the closed vocabulary, the one default, a badge with one template,
 * the limits and the audit rows (ids, codes and counts only).
 */
@IntegrationTest
class CertificateTemplateApiTest extends CertificateTestSupport {

	private void invalid(Feed f, Map<String, Object> body) throws Exception {
		assertThat(code(call(HttpMethod.POST, certificates(f) + "/templates", f.admin(), body, 400))).as(body.toString())
			.isEqualTo("certificate.template_invalid");
	}

	// --- who manages (C2) ---------------------------------------------------------------------

	@Test
	void c2OnlyThePointsManagersManageTemplatesAndNobodyFromAnotherSchool() throws Exception {
		Feed f = certificateSchool("Cert templates who");
		Persona otherAdmin = this.personas.schoolAdmin(this.personas.newSchool("Cert templates other school"), "cert-templates-other-admin");
		JsonNode created = template(f, map("name", "Gold"));
		String one = certificates(f) + "/templates/" + created.get("id").asString();
		// a guardian is no member of the school: it is not theirs to see (404), like another school's administrator
		for (Persona stranger : new Persona[] { f.guardian1(), f.otherGuardian() }) {
			assertThat(statusOf(HttpMethod.GET, certificates(f) + "/templates", stranger, null)).as(stranger.name()).isEqualTo(404);
		}
		for (Persona denied : new Persona[] { f.lead(), f.co(), f.subject(), f.assistant(), f.otherTeacher(), f.student1() }) {
			assertThat(statusOf(HttpMethod.GET, certificates(f) + "/templates", denied, null)).as(denied.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.POST, certificates(f) + "/templates", denied, map("name", "No"))).as(denied.name()).isEqualTo(403);
			assertThat(statusOf(HttpMethod.PATCH, one, denied, map("name", "No"))).as(denied.name()).isEqualTo(403);
		}
		// another school's administrator does not even find the school
		assertThat(statusOf(HttpMethod.GET, certificates(f) + "/templates", otherAdmin, null)).isEqualTo(404);
		assertThat(statusOf(HttpMethod.POST, certificates(f) + "/templates", otherAdmin, map("name", "No"))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.PATCH, one, otherAdmin, map("name", "No"))).isEqualTo(404);
		assertThat(statusOf(HttpMethod.GET, certificates(f) + "/templates", null, null)).isEqualTo(401);
		assertThat(count("select count(*) from certificate_templates where school_id = ?", f.schoolId())).isEqualTo(1);
		// another school's template id in this school's path is not found
		Feed other = certificateSchool("Cert templates foreign");
		String foreignId = template(other, map("name", "Other")).get("id").asString();
		assertThat(statusOf(HttpMethod.PATCH, certificates(f) + "/templates/" + foreignId, f.admin(), map("name", "X"))).isEqualTo(404);
	}

	@Test
	void c2FeatureOffIsA403AfterTheAccessCheck() throws Exception {
		Feed f = certificateSchool("Cert templates off");
		JsonNode created = template(f, map("name", "Gold"));
		CertificatesSwitch.off(this.configuration, this.personas, f.schoolId());
		assertThat(code(call(HttpMethod.GET, certificates(f) + "/templates", f.admin(), null, 403))).isEqualTo("certificate.feature_disabled");
		assertThat(code(call(HttpMethod.POST, certificates(f) + "/templates", f.admin(), map("name", "x"), 403))).isEqualTo("certificate.feature_disabled");
		assertThat(code(call(HttpMethod.PATCH, certificates(f) + "/templates/" + created.get("id").asString(), f.admin(), map("name", "x"), 403)))
			.isEqualTo("certificate.feature_disabled");
		assertThat(code(call(HttpMethod.GET, certificates(f) + "/art", f.admin(), null, 403))).isEqualTo("certificate.feature_disabled");
		// the access check comes first: a teacher is told 403 for the permission, not for the feature
		assertThat(code(call(HttpMethod.GET, certificates(f) + "/templates", f.lead(), null, 403))).isNotEqualTo("certificate.feature_disabled");
		// and a school that never had it
		Feed never = feed("Cert templates never");
		assertThat(code(call(HttpMethod.GET, certificates(never) + "/templates", never.admin(), null, 403))).isEqualTo("certificate.feature_disabled");
	}

	// --- the vocabulary (C4) ------------------------------------------------------------------

	@Test
	void c4ATemplateIsCreatedWithDefaultsAndReadBackWithItsParts() throws Exception {
		Feed f = certificateSchool("Cert templates create");
		UUID badge = badge(f, "star_of_term", "Star of the term");
		UUID signature = artId(f, "SIGNATURE", "Principal's signature");
		UUID emblem = artId(f, "EMBLEM", "School seal");
		UUID background = artId(f, "BACKGROUND", "Frame");
		JsonNode plain = template(f, map("name", " Plain "));
		assertThat(plain.get("name").asString()).isEqualTo("Plain");
		assertThat(plain.get("design").asString()).isEqualTo("CLASSIC");
		assertThat(plain.get("palette").asString()).isEqualTo("GRAPE");
		assertThat(plain.get("pageSize").asString()).isEqualTo("A4");
		assertThat(plain.get("orientation").asString()).isEqualTo("LANDSCAPE");
		assertThat(plain.get("isDefault").asBoolean()).isFalse();
		assertThat(plain.get("active").asBoolean()).isTrue();
		assertThat(plain.get("options").get("showLogo").asBoolean()).isTrue();
		assertThat(plain.get("options").get("showBadgeDescription").asBoolean()).isFalse();
		assertThat(plain.get("texts").size()).isZero();
		assertThat(plain.get("badgeIds").size()).isZero();
		assertThat(plain.get("signatures").size()).isZero();

		award(f, f.s1(), badge);
		String language = strings(call(HttpMethod.GET, certificateUrl(f, f.s1(), badge), f.admin(), null, 200).get("languages")).getFirst();
		JsonNode full = template(f, map("name", "Gold", "design", "RIBBON", "palette", "SUNSHINE", "pageSize", "LETTER", "orientation", "PORTRAIT",
				"texts", Map.of(language, Map.of("headline", "Certificate of Merit", "presented", "Proudly presented to", "closing", "Keep shining.")),
				"options", Map.of("showBadgeDescription", true, "showDate", false), "backgroundArtId", background, "emblemArtId", emblem,
				"signatures", List.of(map("name", "A. Principal", "titles", Map.of(language, "Principal"), "artId", signature), map("name", "B. Teacher")),
				"badgeIds", List.of(badge), "isDefault", true));
		assertThat(full.get("design").asString()).isEqualTo("RIBBON");
		assertThat(full.get("isDefault").asBoolean()).isTrue();
		assertThat(full.get("texts").get(language).get("headline").asString()).isEqualTo("Certificate of Merit");
		assertThat(full.get("options").get("showDate").asBoolean()).isFalse();
		assertThat(full.get("backgroundArtId").asString()).isEqualTo(background.toString());
		assertThat(full.get("emblemArtId").asString()).isEqualTo(emblem.toString());
		assertThat(strings(full.get("badgeIds"))).containsExactly(badge.toString());
		assertThat(full.get("signatures")).hasSize(2);
		assertThat(full.get("signatures").get(0).get("position").asInt()).isEqualTo(1);
		assertThat(full.get("signatures").get(0).get("name").asString()).isEqualTo("A. Principal");
		assertThat(full.get("signatures").get(0).get("artId").asString()).isEqualTo(signature.toString());
		assertThat(full.get("signatures").get(1).get("position").asInt()).isEqualTo(2);

		// the list includes inactive ones, each with its badges and signatures
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + plain.get("id").asString(), f.admin(), map("active", false), 200);
		JsonNode list = call(HttpMethod.GET, certificates(f) + "/templates", f.admin(), null, 200);
		assertThat(list).hasSize(2);
		assertThat(list.get(0).get("name").asString()).isEqualTo("Gold"); // active first
		assertThat(list.get(0).get("signatures")).hasSize(2);
		assertThat(strings(list.get(0).get("badgeIds"))).containsExactly(badge.toString());
		assertThat(list.get(1).get("active").asBoolean()).isFalse();
	}

	@Test
	void c4AnythingOutsideTheVocabularyIs400TemplateInvalid() throws Exception {
		Feed f = certificateSchool("Cert templates invalid");
		invalid(f, map("name", "x", "design", "FANCY"));
		invalid(f, map("name", "x", "palette", "#ff0000"));
		invalid(f, map("name", "x", "pageSize", "A3"));
		invalid(f, map("name", "x", "orientation", "SQUARE"));
		invalid(f, map("name", "x", "options", Map.of("showBorder", true)));
		invalid(f, map("name", "x", "texts", Map.of("zz", Map.of("headline", "Bravo"))));
		invalid(f, map("name", "x", "texts", Map.of("en", Map.of("footer", "x"))));
		invalid(f, map("name", "x", "texts", Map.of("en", Map.of("headline", "h".repeat(81)))));
		invalid(f, map("name", "x", "texts", Map.of("en", Map.of("closing", "c".repeat(241)))));
		invalid(f, map("name", "x", "signatures", List.of(map("name", "a", "titles", Map.of("zz", "Direktor")))));
		invalid(f, map("name", "x", "signatures", List.of(map("name", "a", "titles", Map.of("en", "t".repeat(81))))));
		invalid(f, map("name", "   "));
		// a badge of nobody's, and one of another school
		invalid(f, map("name", "x", "badgeIds", List.of(UUID.randomUUID())));
		Feed other = certificateSchool("Cert templates invalid other");
		invalid(f, map("name", "x", "badgeIds", List.of(badge(other, "other_badge", "Other"))));
		// art that does not exist, of another school, of the wrong kind, inactive
		invalid(f, map("name", "x", "backgroundArtId", UUID.randomUUID()));
		UUID foreign = artId(other, "BACKGROUND", "Foreign frame");
		invalid(f, map("name", "x", "backgroundArtId", foreign));
		UUID emblem = artId(f, "EMBLEM", "Seal");
		invalid(f, map("name", "x", "backgroundArtId", emblem));
		invalid(f, map("name", "x", "emblemArtId", artId(f, "SIGNATURE", "Sig")));
		invalid(f, map("name", "x", "signatures", List.of(map("name", "a", "artId", emblem))));
		UUID off = artId(f, "BACKGROUND", "Old frame");
		call(HttpMethod.PATCH, certificates(f) + "/art/" + off, f.admin(), map("active", false), 200);
		invalid(f, map("name", "x", "backgroundArtId", off));
		// three signatures, and no name
		assertThat(statusOf(HttpMethod.POST, certificates(f) + "/templates", f.admin(),
				map("name", "x", "signatures", List.of(map("name", "a"), map("name", "b"), map("name", "c"))))).isEqualTo(400);
		assertThat(statusOf(HttpMethod.POST, certificates(f) + "/templates", f.admin(), map("design", "CLASSIC"))).isEqualTo(400);
		assertThat(count("select count(*) from certificate_templates where school_id = ?", f.schoolId())).isZero();
		// the same checks on a change, and an inactive template is never the default
		JsonNode created = template(f, map("name", "Fine"));
		String one = certificates(f) + "/templates/" + created.get("id").asString();
		assertThat(code(call(HttpMethod.PATCH, one, f.admin(), map("palette", "NEON"), 400))).isEqualTo("certificate.template_invalid");
		assertThat(code(call(HttpMethod.PATCH, one, f.admin(), map("backgroundArtId", foreign), 400))).isEqualTo("certificate.template_invalid");
		assertThat(code(call(HttpMethod.PATCH, one, f.admin(), map("active", false, "isDefault", true), 400))).isEqualTo("certificate.template_invalid");
		assertThat(code(call(HttpMethod.PATCH, certificates(f) + "/templates/" + UUID.randomUUID(), f.admin(), map("name", "x"), 404)))
			.isEqualTo("certificate.template_not_found");
	}

	@Test
	void c4ATemplateIsChangedPartiallyAndTheWholeValuesReplace() throws Exception {
		Feed f = certificateSchool("Cert templates patch");
		UUID background = artId(f, "BACKGROUND", "Frame");
		JsonNode created = template(f, map("name", "Gold", "design", "STARS", "backgroundArtId", background, "texts", Map.of("en", Map.of("headline", "Hello")),
				"signatures", List.of(map("name", "A"))));
		String one = certificates(f) + "/templates/" + created.get("id").asString();
		JsonNode renamed = call(HttpMethod.PATCH, one, f.admin(), map("name", "Silver"), 200);
		assertThat(renamed.get("name").asString()).isEqualTo("Silver");
		assertThat(renamed.get("design").asString()).isEqualTo("STARS");
		assertThat(renamed.get("backgroundArtId").asString()).isEqualTo(background.toString());
		assertThat(renamed.get("texts").get("en").get("headline").asString()).isEqualTo("Hello");
		assertThat(renamed.get("signatures")).hasSize(1);
		JsonNode replaced = call(HttpMethod.PATCH, one, f.admin(), map("texts", Map.of("en", Map.of("closing", "Bye")), "signatures", List.of(), "clearBackground", true), 200);
		assertThat(replaced.get("texts").get("en").has("headline")).isFalse();
		assertThat(replaced.get("texts").get("en").get("closing").asString()).isEqualTo("Bye");
		assertThat(replaced.get("signatures")).isEmpty();
		assertThat(replaced.has("backgroundArtId") && !replaced.get("backgroundArtId").isNull()).isFalse();
		assertThat(count("select version from certificate_templates where id = ?", UUID.fromString(created.get("id").asString()))).isEqualTo(2);
	}

	// --- the default and the badges (C4) -----------------------------------------------------

	@Test
	void c4OnlyOneActiveDefaultAndDeactivatingItClearsTheFlag() throws Exception {
		Feed f = certificateSchool("Cert templates default");
		JsonNode a = template(f, map("name", "A", "isDefault", true));
		JsonNode b = template(f, map("name", "B"));
		String urlA = certificates(f) + "/templates/" + a.get("id").asString();
		String urlB = certificates(f) + "/templates/" + b.get("id").asString();
		assertThat(call(HttpMethod.PATCH, urlB, f.admin(), map("isDefault", true), 200).get("isDefault").asBoolean()).isTrue();
		assertThat(defaults(f)).containsExactly(b.get("id").asString());
		// a new default on create takes it over
		JsonNode c = template(f, map("name", "C", "isDefault", true));
		assertThat(defaults(f)).containsExactly(c.get("id").asString());
		// deactivating the default leaves the school without one (the built-in design prints)
		String urlC = certificates(f) + "/templates/" + c.get("id").asString();
		JsonNode off = call(HttpMethod.PATCH, urlC, f.admin(), map("active", false), 200);
		assertThat(off.get("isDefault").asBoolean()).isFalse();
		assertThat(off.get("active").asBoolean()).isFalse();
		assertThat(defaults(f)).isEmpty();
		// an inactive template cannot be made the default, and reactivating does not bring the flag back
		call(HttpMethod.PATCH, urlC, f.admin(), map("isDefault", true), 400);
		assertThat(call(HttpMethod.PATCH, urlC, f.admin(), map("active", true), 200).get("isDefault").asBoolean()).isFalse();
		// a repeated "default" on the default changes nothing; the database allows one active default per school
		call(HttpMethod.PATCH, urlA, f.admin(), map("isDefault", true), 200);
		call(HttpMethod.PATCH, urlA, f.admin(), map("isDefault", true), 200);
		assertThat(defaults(f)).containsExactly(a.get("id").asString());
		assertThat(count("select count(*) from certificate_templates where school_id = ? and is_default and is_active", f.schoolId())).isEqualTo(1);
		// another school's defaults are its own
		Feed other = certificateSchool("Cert templates default other");
		template(other, map("name", "O", "isDefault", true));
		assertThat(defaults(f)).containsExactly(a.get("id").asString());
	}

	private List<String> defaults(Feed f) throws Exception {
		List<String> ids = new ArrayList<>();
		call(HttpMethod.GET, certificates(f) + "/templates", f.admin(), null, 200).forEach((t) -> {
			if (t.get("isDefault").asBoolean()) {
				ids.add(t.get("id").asString());
			}
		});
		return ids;
	}

	@Test
	void c4ABadgeHasOneTemplateAndAssigningItMovesIt() throws Exception {
		Feed f = certificateSchool("Cert templates badges");
		UUID star = badge(f, "star", "Star");
		UUID kind = badge(f, "kind", "Kind");
		JsonNode a = template(f, map("name", "A", "badgeIds", List.of(star, kind)));
		JsonNode b = template(f, map("name", "B"));
		String urlB = certificates(f) + "/templates/" + b.get("id").asString();
		JsonNode moved = call(HttpMethod.PATCH, urlB, f.admin(), map("badgeIds", List.of(star, star)), 200);
		assertThat(strings(moved.get("badgeIds"))).containsExactly(star.toString());
		JsonNode list = call(HttpMethod.GET, certificates(f) + "/templates", f.admin(), null, 200);
		int checked = 0;
		for (JsonNode t : list) {
			if (t.get("id").asString().equals(a.get("id").asString())) {
				assertThat(strings(t.get("badgeIds"))).containsExactly(kind.toString());
				checked++;
			}
		}
		assertThat(checked).isEqualTo(1);
		assertThat(count("select count(*) from certificate_template_badges where badge_id = ?", star)).isEqualTo(1);
		// replacing the set with nothing frees the badges; the list given on create moves too
		assertThat(call(HttpMethod.PATCH, urlB, f.admin(), map("badgeIds", List.of()), 200).get("badgeIds")).isEmpty();
		JsonNode c = template(f, map("name", "C", "badgeIds", List.of(kind)));
		assertThat(strings(c.get("badgeIds"))).containsExactly(kind.toString());
		assertThat(count("select count(*) from certificate_template_badges where badge_id = ?", kind)).isEqualTo(1);
	}

	// --- limits and audit ---------------------------------------------------------------------

	@Test
	void c4AtMostFiftyTemplatesAndHundredArtRowsPerSchool() throws Exception {
		Feed f = certificateSchool("Cert templates limits");
		for (int i = 0; i < 50; i++) {
			this.jdbc.update("insert into certificate_templates (id, school_id, name, design, palette) values (?, ?, ?, 'PLAIN', 'SKY')", Ids.newId(), f.schoolId(), "T" + i);
		}
		assertThat(code(call(HttpMethod.POST, certificates(f) + "/templates", f.admin(), map("name", "one too many"), 409))).isEqualTo("certificate.limit_reached");
		Feed g = certificateSchool("Cert art limits");
		UUID media = artUpload(g.admin(), g.schoolId());
		for (int i = 0; i < 100; i++) {
			UUID m = Ids.newId();
			this.jdbc.update("""
					insert into media (id, owner_id, purpose, context_type, context_id, school_id, bucket, object_key, mime_type, media_kind, size_bytes, status, original_filename)
					values (?, ?, 'CERTIFICATE_ART', 'SCHOOL', ?, ?, 'school-media-test', ?, 'image/jpeg', 'IMAGE', 10, 'READY', 'a.jpg')""", m, g.admin().userId(), g.schoolId(), g.schoolId(),
					"cert-test/" + m);
			this.jdbc.update("insert into certificate_art (id, school_id, kind, name, media_id) values (?, ?, 'EMBLEM', ?, ?)", Ids.newId(), g.schoolId(), "A" + i, m);
		}
		assertThat(code(call(HttpMethod.POST, certificates(g) + "/art", g.admin(), map("kind", "EMBLEM", "name", "x", "mediaId", media), 409)))
			.isEqualTo("certificate.limit_reached");
	}

	@Test
	void c73ChangesAreAuditedWithIdsCodesAndCountsNeverTextsOrNames() throws Exception {
		Feed f = certificateSchool("Cert templates audit");
		UUID badge = badge(f, "audited", "Audited");
		JsonNode created = template(f, map("name", "Secret template name", "texts", Map.of("en", Map.of("headline", "Secret headline words")),
				"signatures", List.of(map("name", "Secret Signatory")), "badgeIds", List.of(badge)));
		UUID id = UUID.fromString(created.get("id").asString());
		call(HttpMethod.PATCH, certificates(f) + "/templates/" + id, f.admin(), map("name", "Another secret", "palette", "CORAL"), 200);
		JsonNode art = art(f, "EMBLEM", "Secret seal name");
		call(HttpMethod.PATCH, certificates(f) + "/art/" + art.get("id").asString(), f.admin(), map("name", "Renamed secret seal"), 200);
		call(HttpMethod.DELETE, certificates(f) + "/art/" + art.get("id").asString(), f.admin(), null, 204);
		List<Map<String, Object>> rows = this.jdbc.queryForList("""
				select action, target_type, target_id, actor_user_id, metadata::text as metadata, changes::text as changes from audit_logs
				where school_id = ? and action like 'certificate.%' order by occurred_at, id""", f.schoolId());
		assertThat(rows).extracting((r) -> r.get("action")).contains("certificate.template.create", "certificate.template.update",
				"certificate.art.create", "certificate.art.update", "certificate.art.delete");
		for (Map<String, Object> row : rows) {
			String text = row.get("metadata") + " " + row.get("changes");
			assertThat(text).as(row.get("action").toString()).doesNotContain("Secret", "secret", "Another", "Renamed", "headline", "Signatory");
			assertThat(row.get("actor_user_id")).isEqualTo(f.admin().userId());
		}
		Map<String, Object> create = rows.stream().filter((r) -> r.get("action").equals("certificate.template.create")).findFirst().orElseThrow();
		assertThat(create.get("target_id")).isEqualTo(id);
		assertThat(create.get("metadata").toString()).contains("\"signatures\": 1").contains("\"badges\": 1");
	}

}
