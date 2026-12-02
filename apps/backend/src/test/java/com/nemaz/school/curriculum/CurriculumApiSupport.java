package com.nemaz.school.curriculum;

import java.util.UUID;

import com.nemaz.school.common.id.Ids;
import com.nemaz.school.support.Persona;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** Calls the curriculum endpoints as a persona and reads the answer, for the M16b tests. */
public abstract class CurriculumApiSupport extends CurriculumTestSupport {

	protected static final String PLATFORM = "/api/v1/platform/curriculum";

	@Autowired
	protected MockMvc mvc;

	@Autowired
	protected JsonMapper json;

	protected record Call(int status, JsonNode body) {

		public String code() {
			return this.body.path("code").asString("");
		}

		public String id() {
			return this.body.path("id").asString("");
		}

	}

	protected Call call(HttpMethod method, String url, Persona who, Object body) throws Exception {
		MockHttpServletRequestBuilder builder = request(method, url).with(who.bearer());
		if (body != null) {
			builder.contentType(MediaType.APPLICATION_JSON).content(this.json.writeValueAsString(body));
		}
		return read(this.mvc.perform(builder).andReturn());
	}

	protected Call get(String url, Persona who) throws Exception {
		return call(HttpMethod.GET, url, who, null);
	}

	protected Call post(String url, Persona who, Object body) throws Exception {
		return call(HttpMethod.POST, url, who, (body == null) ? java.util.Map.of() : body);
	}

	protected Call csv(String url, Persona who, String text) throws Exception {
		MockHttpServletRequestBuilder builder = request(HttpMethod.POST, url).with(who.bearer())
			.contentType("text/csv")
			.content(text.getBytes(java.nio.charset.StandardCharsets.UTF_8));
		return read(this.mvc.perform(builder).andReturn());
	}

	private Call read(MvcResult result) throws Exception {
		String text = result.getResponse().getContentAsString();
		return new Call(result.getResponse().getStatus(), text.isBlank() ? this.json.createObjectNode() : this.json.readTree(text));
	}

	protected Persona admin() {
		return this.personas.platformAdmin();
	}

	/** A subject of the school with a unique code. */
	protected UUID schoolSubject(UUID school, String name) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into subjects (id, school_id, name, code) values (?, ?, ?, ?)", id, school, name,
				name.toUpperCase() + System.nanoTime() % 100000);
		return id;
	}

	protected UUID gradeLevel(UUID school, String name, int sequence) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into grade_levels (id, school_id, name, sequence) values (?, ?, ?, ?)", id, school, name, sequence);
		return id;
	}

	protected void classTeachesSubject(UUID school, UUID classId, UUID subject) {
		this.jdbc.update("insert into class_subjects (class_id, subject_id, school_id) values (?, ?, ?)", classId, subject, school);
	}

}
