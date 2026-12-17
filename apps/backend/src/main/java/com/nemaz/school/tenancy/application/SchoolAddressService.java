package com.nemaz.school.tenancy.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.text.PlainText;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;
import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A school's address and contact lines, as printed on its report cards and transcripts.
 * <p>
 * Which levels an address has, and what they are called, comes from the country's {@code address_format}; the areas of a level
 * come from {@code administrative_areas} (D42: nothing here names a country or an area). A level the platform has areas for is
 * chosen from them; a level without data for the chosen parent is typed (the address table's free-text fallback). The contact
 * lines are the school settings {@code reportcards.contact_*}, so they stay one value however they are edited.
 */
@Service
public class SchoolAddressService {

	/** The structured levels the {@code addresses} table holds. */
	private static final int MAX_LEVEL = 3;

	private static final int MAX_NAME = 80;

	private static final int MAX_CONTACT = 40;

	/** A telephone or fax line: digits of any script, spaces and the usual separators. */
	private static final Pattern PHONE_LINE = Pattern.compile("^[\\p{Nd} +()./,-]*$");

	private static final String PHONE = "reportcards.contact_phone";

	private static final String PO_BOX = "reportcards.contact_po_box";

	private static final String FAX = "reportcards.contact_fax";

	private final JdbcClient jdbc;

	private final SettingsService settings;

	private final AuditLog audit;

	private final JsonMapper json;

	private final Clock clock;

	SchoolAddressService(JdbcClient jdbc, SettingsService settings, AuditLog audit, JsonMapper json, Clock clock) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.audit = audit;
		this.json = json;
		this.clock = clock;
	}

	@Schema(description = "A school's address and the contact lines printed on its documents.")
	public record SchoolAddressView(@NotNull String countryCode, @NotNull List<SchoolAddressLevelView> levels,
			@Schema(description = "The telephone line printed on documents; absent means the school's own number") String phone,
			String poBox, String fax,
			@Schema(description = "The school's own number, printed when `phone` is absent") String schoolPhone) {
	}

	@Schema(description = "One level of the country's addresses, from the largest. `areaId` is a chosen area; `name` is typed text.")
	public record SchoolAddressLevelView(@NotNull int level, @NotNull String label, @NotNull boolean required, UUID areaId,
			String name) {
	}

	@Schema(description = "One filled level: either a chosen area or typed text.")
	public record SchoolAddressLevelInput(@NotNull int level, UUID areaId, String name) {
	}

	@Schema(description = "Replaces the address and the contact lines; what is left out is cleared.")
	public record UpdateSchoolAddressRequest(List<SchoolAddressLevelInput> levels, String phone, String poBox, String fax) {
	}

	private record SchoolRow(String countryCode, UUID addressId, String phone) {
	}

	private record Level(int level, String label, boolean required) {
	}

	/** The chosen areas and typed texts of levels 1 to 3 (index 0 is level 1). */
	private record Stored(UUID[] areas, String[] names) {

		static Stored empty() {
			return new Stored(new UUID[MAX_LEVEL], new String[MAX_LEVEL]);
		}

		boolean isEmpty() {
			return Arrays.stream(this.areas).allMatch(Objects::isNull) && Arrays.stream(this.names).allMatch(Objects::isNull);
		}

	}

	@Transactional(readOnly = true)
	public SchoolAddressView get(UUID schoolId) {
		SchoolRow school = school(schoolId, false);
		SettingScope scope = SettingScope.school(schoolId);
		return view(school, levels(school.countryCode()), stored(school.addressId()), contact(PHONE, scope), contact(PO_BOX, scope),
				contact(FAX, scope));
	}

	@Transactional
	public SchoolAddressView update(UUID schoolId, UpdateSchoolAddressRequest request, UUID actorId) {
		SchoolRow school = school(schoolId, true);
		List<Level> levels = levels(school.countryCode());
		Stored before = stored(school.addressId());
		Stored after = read(school.countryCode(), levels, before, request.levels());
		String phone = contactLine(request.phone(), true);
		String poBox = contactLine(request.poBox(), false);
		String fax = contactLine(request.fax(), true);

		UUID addressId = save(schoolId, school, after);
		SettingScope scope = SettingScope.school(schoolId);
		store(PHONE, scope, phone, actorId);
		store(PO_BOX, scope, poBox, actorId);
		store(FAX, scope, fax, actorId);

		AuditEntry entry = AuditEntry.of("school.address.update", AuditOutcome.SUCCESS).target("school", schoolId).school(schoolId);
		if (addressId != null) {
			entry.metadata("addressId", addressId.toString());
		}
		this.audit.record(entry);
		return view(new SchoolRow(school.countryCode(), addressId, school.phone()), levels, after, phone, poBox, fax);
	}

	private SchoolAddressView view(SchoolRow school, List<Level> levels, Stored stored, String phone, String poBox, String fax) {
		List<SchoolAddressLevelView> views = levels.stream()
			.map((l) -> new SchoolAddressLevelView(l.level(), l.label(), l.required(), stored.areas()[l.level() - 1],
					stored.names()[l.level() - 1]))
			.toList();
		return new SchoolAddressView(school.countryCode(), views, phone, poBox, fax, school.phone());
	}

	private SchoolRow school(UUID schoolId, boolean lock) {
		return this.jdbc.sql("select country_code, address_id, phone_e164 from schools where id = :id" + (lock ? " for update" : ""))
			.param("id", schoolId)
			.query((rs, i) -> new SchoolRow(rs.getString("country_code"), rs.getObject("address_id", UUID.class),
					rs.getString("phone_e164")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("school.not_found"));
	}

	/** The address levels of the country, labelled in the caller's language (else English). */
	private List<Level> levels(String countryCode) {
		String format = this.jdbc.sql("select address_format::text from countries where code = :code")
			.param("code", countryCode)
			.query(String.class)
			.single();
		String language = LocaleContextHolder.getLocale().getLanguage().toLowerCase(Locale.ROOT);
		List<Level> levels = new ArrayList<>();
		for (JsonNode node : this.json.readTree(format).path("levels")) {
			int level = node.path("level").asInt(0);
			if (level < 1 || level > MAX_LEVEL) {
				continue;
			}
			JsonNode labels = node.path("labels");
			JsonNode label = labels.has(language) ? labels.get(language) : labels.path("en");
			levels.add(new Level(level, label.asString(Integer.toString(level)), node.path("required").asBoolean(false)));
		}
		levels.sort((a, b) -> Integer.compare(a.level(), b.level()));
		return levels;
	}

	private Stored stored(UUID addressId) {
		if (addressId == null) {
			return Stored.empty();
		}
		return this.jdbc.sql("""
				select admin_area_1_id, admin_area_2_id, admin_area_3_id, administrative_level_1, administrative_level_2,
				       administrative_level_3 from addresses where id = :id""")
			.param("id", addressId)
			.query((rs, i) -> {
				Stored stored = Stored.empty();
				for (int n = 1; n <= MAX_LEVEL; n++) {
					stored.areas()[n - 1] = rs.getObject("admin_area_" + n + "_id", UUID.class);
					stored.names()[n - 1] = rs.getString("administrative_level_" + n);
				}
				return stored;
			})
			.single();
	}

	/** Validates the request against the country's levels and areas. */
	private Stored read(String countryCode, List<Level> levels, Stored before, List<SchoolAddressLevelInput> inputs) {
		Stored result = Stored.empty();
		SchoolAddressLevelInput[] byLevel = new SchoolAddressLevelInput[MAX_LEVEL];
		for (SchoolAddressLevelInput input : (inputs != null) ? inputs : List.<SchoolAddressLevelInput>of()) {
			if (input == null || levels.stream().noneMatch((l) -> l.level() == input.level()) || byLevel[input.level() - 1] != null) {
				throw ApiException.badRequest("school.address.level_invalid");
			}
			byLevel[input.level() - 1] = input;
		}
		for (Level level : levels) {
			int index = level.level() - 1;
			SchoolAddressLevelInput input = byLevel[index];
			if (input == null) {
				continue;
			}
			String name = line(input.name(), MAX_NAME);
			if (input.areaId() != null && !name.isEmpty()) {
				throw ApiException.badRequest("school.address.level_invalid");
			}
			UUID parent = (index == 0) ? null : result.areas()[index - 1];
			if (input.areaId() != null) {
				requireArea(countryCode, level.level(), input.areaId(), parent);
				result.areas()[index] = input.areaId();
			}
			else if (!name.isEmpty()) {
				// text that was already stored stays acceptable when areas are loaded later
				if (!name.equals(before.names()[index]) && hasAreas(countryCode, level.level(), parent)) {
					throw ApiException.badRequest("school.address.area_required", level.label());
				}
				result.names()[index] = name;
			}
		}
		if (!result.isEmpty()) {
			for (Level level : levels) {
				int index = level.level() - 1;
				if (level.required() && result.areas()[index] == null && result.names()[index] == null) {
					throw ApiException.badRequest("school.address.level_required", level.label());
				}
			}
		}
		return result;
	}

	/** The area must be of the school's country and level, and under the chosen parent when it has one. */
	private void requireArea(String countryCode, int level, UUID areaId, UUID parent) {
		long found = this.jdbc.sql("""
				select count(*) from administrative_areas where id = :id and country_code = :country and level = :level
				  and (parent_id is null or parent_id = cast(:parent as uuid))""")
			.param("id", areaId)
			.param("country", countryCode)
			.param("level", level)
			.param("parent", text(parent))
			.query(Long.class)
			.single();
		if (found == 0) {
			throw ApiException.badRequest("school.address.area_invalid");
		}
	}

	/** Whether there is something to choose from: the top areas at level 1, else the children of the chosen parent. */
	private boolean hasAreas(String countryCode, int level, UUID parent) {
		if (level > 1 && parent == null) {
			return false;
		}
		return this.jdbc.sql("""
				select count(*) from administrative_areas where country_code = :country and level = :level
				  and (level = 1 or parent_id = cast(:parent as uuid))""")
			.param("country", countryCode)
			.param("level", level)
			.param("parent", text(parent))
			.query(Long.class)
			.single() > 0;
	}

	/** Writes the levels into the school's address row, making the row when the school has none. */
	private UUID save(UUID schoolId, SchoolRow school, Stored stored) {
		UUID id = school.addressId();
		if (id == null && stored.isEmpty()) {
			return null;
		}
		Timestamp now = Timestamp.from(this.clock.instant());
		boolean create = id == null;
		if (create) {
			id = Ids.newId();
			this.jdbc.sql("insert into addresses (id, country_code, created_at, updated_at) values (:id, :country, :now, :now)")
				.param("id", id)
				.param("country", school.countryCode())
				.param("now", now)
				.update();
		}
		this.jdbc.sql("""
				update addresses set admin_area_1_id = cast(:a1 as uuid), admin_area_2_id = cast(:a2 as uuid),
				       admin_area_3_id = cast(:a3 as uuid), administrative_level_1 = :n1, administrative_level_2 = :n2,
				       administrative_level_3 = :n3, updated_at = :now, version = version + 1
				where id = :id""")
			.param("a1", text(stored.areas()[0]))
			.param("a2", text(stored.areas()[1]))
			.param("a3", text(stored.areas()[2]))
			.param("n1", stored.names()[0])
			.param("n2", stored.names()[1])
			.param("n3", stored.names()[2])
			.param("now", now)
			.param("id", id)
			.update();
		if (create) {
			this.jdbc.sql("update schools set address_id = :address, updated_at = :now, version = version + 1 where id = :id")
				.param("address", id)
				.param("now", now)
				.param("id", schoolId)
				.update();
		}
		return id;
	}

	private static String text(UUID id) {
		return (id != null) ? id.toString() : null;
	}

	private String contact(String key, SettingScope scope) {
		String value = this.settings.getString(key, scope).orElse("");
		return value.isEmpty() ? null : value;
	}

	/** The cleaned contact line, null when empty. */
	private static String contactLine(String raw, boolean telephone) {
		String value = line(raw, MAX_CONTACT);
		if (telephone && !PHONE_LINE.matcher(value).matches()) {
			throw ApiException.badRequest("school.address.phone_invalid");
		}
		return value.isEmpty() ? null : value;
	}

	private static String line(String raw, int max) {
		String value = PlainText.clean(raw).replace('\n', ' ').replace('\t', ' ');
		if (PlainText.length(value) > max) {
			throw ApiException.badRequest("school.address.too_long", max);
		}
		return value;
	}

	private void store(String key, SettingScope scope, String value, UUID actorId) {
		if (!Objects.equals(contact(key, scope), value)) {
			this.settings.set(key, scope, this.json.valueToTree((value != null) ? value : ""), actorId);
		}
	}

}
