package com.nemaz.school.reportcards;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpMethod;

import static org.assertj.core.api.Assertions.assertThat;

/** The school's address and contact lines: written by an administrator, validated by the country's data, printed on a transcript. */
@IntegrationTest
class SchoolAddressApiTest extends ReportCardTestSupport {

	@Test
	void whatTheAdministratorSavesIsPrintedOnTheTranscript() throws Exception {
		Rc rc = school("addr-print");
		G g = rc.g();
		term1(g);
		String url = schoolUrl(g) + "/address";

		JsonNode empty = get(url, g.admin());
		assertThat(empty.get("levels")).hasSize(3);
		assertThat(empty.get("levels").get(0).get("label").asString()).isEqualTo("Region");
		assertThat(empty.get("levels").get(0).get("required").asBoolean()).isTrue();
		assertThat(empty.has("poBox")).isFalse();

		UUID region = region(g, "OR");
		JsonNode saved = call(HttpMethod.PUT, url, g.admin(),
				map("levels", List.of(level(1, region, null), level(2, null, "  Testzone "), level(3, null, "Testworeda")), "phone",
						"011 555 0100", "poBox", "4321", "fax", "011 555 0101"),
				200);
		assertThat(saved.get("levels").get(0).get("areaId").asString()).isEqualTo(region.toString());
		assertThat(saved.get("levels").get(1).get("name").asString()).isEqualTo("Testzone");
		assertThat(get(url, g.admin())).isEqualTo(saved);

		UUID id = prepareTranscript(g, g.a1(), g.admin());
		sign(g, id, rc.signer(), 200);
		assertThat(textOf(pdf(id))).contains("Oromia", "Testzone", "Testworeda", "011 555 0100", "4321", "011 555 0101");

		// the audit row names the school and the address row, never what was written
		List<String> audit = this.jdbc.queryForList(
				"select coalesce(metadata::text, '') from audit_logs where school_id = ? and action = 'school.address.update'", String.class,
				g.schoolId());
		assertThat(audit).singleElement().satisfies((metadata) -> assertThat(metadata).contains("addressId").doesNotContain("Testzone"));

		// clearing keeps the one address row of the school and empties it
		UUID addressId = this.jdbc.queryForObject("select address_id from schools where id = ?", UUID.class, g.schoolId());
		JsonNode cleared = call(HttpMethod.PUT, url, g.admin(), Map.of(), 200);
		assertThat(cleared.get("levels").get(0).has("areaId")).isFalse();
		assertThat(cleared.has("phone")).isFalse();
		assertThat(this.jdbc.queryForObject("select address_id from schools where id = ?", UUID.class, g.schoolId())).isEqualTo(addressId);
	}

	@Test
	void theCountrysDataDecidesWhatIsAccepted() throws Exception {
		G g = school("addr-invalid").g();
		String url = schoolUrl(g) + "/address";
		UUID region = region(g, "AM");

		assertThat(refused(g, url, map("levels", List.of(level(1, null, "Somewhere"))))).isEqualTo("school.address.area_required");
		assertThat(refused(g, url, map("levels", List.of(level(1, UUID.randomUUID(), null))))).isEqualTo("school.address.area_invalid");
		assertThat(refused(g, url, map("levels", List.of(level(2, region, null))))).isEqualTo("school.address.area_invalid");
		assertThat(refused(g, url, map("levels", List.of(level(1, region, "and text"))))).isEqualTo("school.address.level_invalid");
		assertThat(refused(g, url, map("levels", List.of(level(4, null, "Kebele 1"))))).isEqualTo("school.address.level_invalid");
		assertThat(refused(g, url, map("levels", List.of(level(1, region, null), level(1, region, null)))))
			.isEqualTo("school.address.level_invalid");
		assertThat(refused(g, url, map("levels", List.of(level(2, null, "A zone"))))).isEqualTo("school.address.level_required");
		assertThat(refused(g, url, map("levels", List.of(level(1, region, null), level(2, null, "z".repeat(81))))))
			.isEqualTo("school.address.too_long");
		assertThat(refused(g, url, map("poBox", "p".repeat(41)))).isEqualTo("school.address.too_long");
		assertThat(refused(g, url, map("phone", "call me"))).isEqualTo("school.address.phone_invalid");
		assertThat(this.jdbc.queryForObject("select address_id from schools where id = ?", UUID.class, g.schoolId())).isNull();
	}

	private String refused(G g, String url, Object body) throws Exception {
		return failure(HttpMethod.PUT, url, g.admin(), body, 400);
	}

	private static Map<String, Object> level(int level, UUID areaId, String name) {
		return map("level", level, "areaId", areaId, "name", name);
	}

	private UUID region(G g, String code) {
		return this.jdbc.queryForObject("""
				select a.id from administrative_areas a join schools s on s.country_code = a.country_code
				where s.id = ? and a.level = 1 and a.code = ?""", UUID.class, g.schoolId(), code);
	}

}
