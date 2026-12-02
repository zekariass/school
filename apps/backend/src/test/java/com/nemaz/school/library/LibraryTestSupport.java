package com.nemaz.school.library;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.MediaFixtures;
import com.nemaz.school.support.MediaTestSupport;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.application.PlatformConfigurationService;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/**
 * A school with the library switched on (SCHOOL_BASIC plus the flag), two grades with three classes, teachers, students and every
 * kind of guardian link, an administrator who manages the library, a stranger, and a second school with its own people.
 * Nothing here is a real syllabus or a real person.
 */
public abstract class LibraryTestSupport extends MediaTestSupport {

	@Autowired
	protected PlatformConfigurationService configuration;

	@Autowired
	protected CacheManager caches;

	/**
	 * The world: grade 5 has classes 5A and 5B, grade 6 has 6A. {@code teacher5} leads 5A, {@code teacher6} leads 6A, {@code staffOnly}
	 * is school staff without a class. {@code s5A}, {@code s5B}, {@code s6A} are students of those classes, {@code sNone} belongs to the
	 * school without a class and {@code sFormer} left 5A. {@code g5A} is the guardian of s5A; the other three have a custody
	 * restricted, a revoked and a pending link to the same child.
	 */
	public record Lib(UUID schoolId, Persona admin, UUID grade5, UUID grade6, UUID class5A, UUID class5B, UUID class6A, UUID maths,
			Persona teacher5, Persona teacher6, Persona staffOnly, Persona s5A, Persona s5B, Persona s6A, Persona sNone, Persona sFormer,
			Persona g5A, Persona gRestricted, Persona gRevoked, Persona gPending, Persona stranger, UUID otherSchool,
			Persona otherAdmin, Persona otherTeacher, Persona otherStudent) {

		public String base() {
			return "/api/v1/schools/" + this.schoolId + "/library";
		}

		/** Everybody that is not the subject of a rule, for matrices. */
		public List<Persona> everyone() {
			return List.of(this.admin, this.teacher5, this.teacher6, this.staffOnly, this.s5A, this.s5B, this.s6A, this.sNone,
					this.sFormer, this.g5A, this.gRestricted, this.gRevoked, this.gPending, this.stranger, this.otherAdmin,
					this.otherTeacher, this.otherStudent);
		}

	}

	protected Lib lib(String label) {
		UUID school = this.personas.newSchool(label);
		enable(school);
		Persona admin = this.personas.schoolAdmin(school, label + "-admin");
		UUID grade5 = grade(school, "Grade 5", 5);
		UUID grade6 = grade(school, "Grade 6", 6);
		UUID class5A = this.personas.newClass(school, "5A");
		UUID class5B = this.personas.newClass(school, "5B");
		UUID class6A = this.personas.newClass(school, "6A");
		this.jdbc.update("update classes set grade_level_id = ? where id in (?, ?)", grade5, class5A, class5B);
		this.jdbc.update("update classes set grade_level_id = ? where id = ?", grade6, class6A);
		UUID maths = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, 'Maths', 'M')", maths, school);
		UUID t5 = this.personas.newTeacher(school, label + "-t5");
		UUID t6 = this.personas.newTeacher(school, label + "-t6");
		UUID staffOnly = this.personas.newTeacher(school, label + "-staff");
		this.personas.addTeacherToClass(school, class5A, t5, "LEAD", null);
		this.personas.addTeacherToClass(school, class6A, t6, "LEAD", null);
		UUID a = this.personas.newStudent(school, label + "-s5A");
		UUID b = this.personas.newStudent(school, label + "-s5B");
		UUID c = this.personas.newStudent(school, label + "-s6A");
		UUID none = this.personas.newStudent(school, label + "-sNone");
		UUID former = this.personas.newStudent(school, label + "-sFormer");
		this.personas.addStudentToClass(school, class5A, a);
		this.personas.addStudentToClass(school, class5B, b);
		this.personas.addStudentToClass(school, class6A, c);
		this.personas.addStudentToClass(school, class5A, former);
		this.jdbc.update("update class_students set status = 'FORMER', left_at = now() where class_id = ? and student_id = ?", class5A, former);
		Persona g5A = guardian(label + "-g5A", a, "ACTIVE", false);
		Persona gRestricted = guardian(label + "-gRestricted", a, "ACTIVE", true);
		Persona gRevoked = guardian(label + "-gRevoked", a, "REVOKED", false);
		Persona gPending = guardian(label + "-gPending", a, "PENDING", false);
		UUID other = this.personas.newSchool(label + "-other");
		enable(other);
		UUID otherTeacher = this.personas.newTeacher(other, label + "-ot");
		UUID otherStudent = this.personas.newStudent(other, label + "-os");
		return new Lib(school, admin, grade5, grade6, class5A, class5B, class6A, maths,
				this.personas.personaFor(label + "-t5", t5), this.personas.personaFor(label + "-t6", t6),
				this.personas.personaFor(label + "-staff", staffOnly), this.personas.personaFor(label + "-s5A", a),
				this.personas.personaFor(label + "-s5B", b), this.personas.personaFor(label + "-s6A", c),
				this.personas.personaFor(label + "-sNone", none), this.personas.personaFor(label + "-sFormer", former), g5A,
				gRestricted, gRevoked, gPending, this.personas.newUser(label + "-stranger"), other,
				this.personas.schoolAdmin(other, label + "-other-admin"), this.personas.personaFor(label + "-ot", otherTeacher),
				this.personas.personaFor(label + "-os", otherStudent));
	}

	protected void enable(UUID school) {
		this.jdbc.update("insert into subscriptions (plan_id, subscriber_type, school_id, status) "
				+ "select id, 'SCHOOL', ?, 'ACTIVE' from subscription_plans where code = 'SCHOOL_BASIC'", school);
		setFeature(school, true);
	}

	protected void setFeature(UUID school, boolean enabled) {
		this.configuration.setFeatureOverride("library", SettingScope.school(school), enabled, null, this.personas.platformAdmin().userId());
		this.caches.getCache("school-configuration").clear();
	}

	protected UUID grade(UUID school, String name, int sequence) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, ?, ?)", id, school, name, sequence);
		return id;
	}

	private Persona guardian(String label, UUID student, String status, boolean restricted) {
		Persona persona = this.personas.newUser(label);
		this.personas.linkGuardian(student, persona.userId(), status, restricted);
		return persona;
	}

	// --- uploads -------------------------------------------------------------------------------------

	protected UUID uploadPdf(Persona who, UUID schoolId) throws Exception {
		return UUID.fromString(uploadReady(who, "LIBRARY", "notes.pdf", "application/pdf", MediaFixtures.pdf(2), school(schoolId)).get("id").asString());
	}

	protected UUID uploadImage(Persona who, UUID schoolId) throws Exception {
		return UUID.fromString(uploadReady(who, "LIBRARY", "chart.jpg", "image/jpeg", MediaFixtures.jpeg(64, 48), school(schoolId)).get("id").asString());
	}

	/** The first bytes of an Ogg audio file: enough for the sniffer, not a playable file. */
	protected UUID uploadAudio(Persona who, UUID schoolId) throws Exception {
		byte[] ogg = new byte[256];
		byte[] magic = { 'O', 'g', 'g', 'S', 0, 2, 0, 0, 0, 0, 0, 0, 0, 0 };
		System.arraycopy(magic, 0, ogg, 0, magic.length);
		return UUID.fromString(uploadReady(who, "LIBRARY", "lesson.ogg", "audio/ogg", ogg, school(schoolId)).get("id").asString());
	}

	// --- resources -----------------------------------------------------------------------------------

	protected static Map<String, Object> body(Object... keyValues) {
		Map<String, Object> map = new LinkedHashMap<>();
		for (int i = 0; i < keyValues.length; i += 2) {
			map.put((String) keyValues[i], keyValues[i + 1]);
		}
		return map;
	}

	/** A link resource body with an open licence. */
	protected static Map<String, Object> link(String title, Object... more) {
		Map<String, Object> map = body("title", title, "resourceType", "LINK", "externalUrl", "https://example.org/" + title.replaceAll("[^A-Za-z0-9]", "-"),
				"licenseType", "OWNED", "rightsConfirmed", true);
		for (int i = 0; i < more.length; i += 2) {
			map.put((String) more[i], more[i + 1]);
		}
		return map;
	}

	protected static UUID id(JsonNode node) {
		return UUID.fromString(node.get("id").asString());
	}

	/** Creates a resource as {@code as} and returns its id (a DRAFT). */
	protected UUID create(Lib l, Persona as, Map<String, Object> body) throws Exception {
		return id(call(HttpMethod.POST, l.base() + "/resources", as, body, 201));
	}

	@SafeVarargs
	protected final void rules(Lib l, Persona as, UUID resource, Map<String, Object>... rules) throws Exception {
		call(HttpMethod.PUT, l.base() + "/resources/" + resource + "/access", as, Map.of("rules", List.of(rules)), 200);
	}

	protected static Map<String, Object> rule(String type, Object... more) {
		Map<String, Object> map = body("type", type);
		for (int i = 0; i < more.length; i += 2) {
			map.put((String) more[i], more[i + 1]);
		}
		return map;
	}

	protected void publish(Lib l, Persona as, UUID resource) throws Exception {
		call(HttpMethod.POST, l.base() + "/resources/" + resource + "/publish", as, null, 200);
	}

	/** A published link resource shared with {@code rules}, created by {@code as}. */
	@SafeVarargs
	protected final UUID shared(Lib l, Persona as, String title, Map<String, Object>... rules) throws Exception {
		UUID id = create(l, as, link(title));
		rules(l, as, id, rules);
		publish(l, as, id);
		return id;
	}

	/** The ids a persona's browse returns (several pages). */
	protected List<UUID> browse(Lib l, Persona as, String query) throws Exception {
		List<UUID> ids = new ArrayList<>();
		String cursor = null;
		do {
			String url = l.base() + "/resources?limit=100" + (query.isEmpty() ? "" : "&" + query) + ((cursor == null) ? "" : "&cursor=" + cursor);
			JsonNode page = get(url, as);
			page.get("items").forEach((n) -> ids.add(id(n)));
			cursor = page.hasNonNull("nextCursor") ? page.get("nextCursor").asString() : null;
		}
		while (cursor != null);
		return ids;
	}

	// --- calls ---------------------------------------------------------------------------------------

	protected ResultActions perform(HttpMethod method, String url, Persona as, Object body) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url);
		if (body != null) {
			builder = builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		if (as != null) {
			builder = builder.with(as.bearer());
		}
		return this.mvc.perform(builder);
	}

	protected JsonNode call(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		var response = perform(method, url, as, body).andReturn().getResponse();
		assertThat(response.getStatus()).as(method + " " + url + " -> " + response.getContentAsString()).isEqualTo(status);
		String content = response.getContentAsString();
		return content.isBlank() ? null : this.json.readTree(content);
	}

	protected JsonNode get(String url, Persona as) throws Exception {
		return call(HttpMethod.GET, url, as, null, 200);
	}

	protected int statusOf(HttpMethod method, String url, Persona as, Object body) throws Exception {
		return perform(method, url, as, body).andReturn().getResponse().getStatus();
	}

	/** The error code of a failing call. */
	protected String failure(HttpMethod method, String url, Persona as, Object body, int status) throws Exception {
		return call(method, url, as, body, status).get("code").asString();
	}

	protected int mediaStatus(Persona who, UUID media, String variant) throws Exception {
		return statusOf(HttpMethod.GET, "/api/v1/media/" + media + "/url" + ((variant == null) ? "" : "?variant=" + variant), who, null);
	}

}
