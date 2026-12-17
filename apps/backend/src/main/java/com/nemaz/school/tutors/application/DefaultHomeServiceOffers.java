package com.nemaz.school.tutors.application;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.tutors.HomeServiceOffers;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link HomeServiceOffers}: plain live reads of the tutor's HOME service (M48). */
@Component
@Transactional(readOnly = true)
class DefaultHomeServiceOffers implements HomeServiceOffers {

	private final JdbcClient jdbc;

	private final TutoringSettings settings;

	private final TutorDirectoryData data;

	DefaultHomeServiceOffers(JdbcClient jdbc, TutoringSettings settings, TutorDirectoryData data) {
		this.jdbc = jdbc;
		this.settings = settings;
		this.data = data;
	}

	@Override
	public Optional<HomeOffer> activeOffer(UUID tutorId, UUID serviceId) {
		if (tutorId == null || serviceId == null) {
			return Optional.empty();
		}
		record Row(String country, int notice, int horizon, int buffer, List<String> ages) {
		}
		Optional<Row> row = this.jdbc.sql("""
				select p.country_code, s.min_notice_hours, s.booking_horizon_days, s.buffer_minutes, s.age_groups
				  from tutor_services s join tutor_profiles p on p.user_id = s.tutor_id
				 where s.id = :s and s.tutor_id = :t and s.delivery_mode = 'HOME' and s.status = 'ACTIVE'""")
			.param("s", serviceId)
			.param("t", tutorId)
			.query((rs, i) -> {
				java.sql.Array ages = rs.getArray("age_groups");
				List<String> groups = (ages == null) ? List.of() : Arrays.stream((Object[]) ages.getArray()).map(Object::toString).toList();
				return new Row(rs.getString("country_code").trim(), rs.getInt("min_notice_hours"), rs.getInt("booking_horizon_days"), rs.getInt("buffer_minutes"), groups);
			})
			.optional();
		if (row.isEmpty() || !this.settings.homeEnabled(row.get().country())) {
			return Optional.empty();
		}
		Row r = row.get();
		boolean minors = r.ages().isEmpty() || r.ages().stream().anyMatch((a) -> !a.equals("ADULT"));
		boolean adults = r.ages().isEmpty() || r.ages().contains("ADULT");
		return Optional.of(new HomeOffer(tutorId, serviceId, r.country(), this.data.zoneOf(tutorId, r.country()).getId(), r.notice(), r.horizon(), r.buffer(), minors,
				adults));
	}

	@Override
	public boolean servesArea(UUID serviceId, UUID areaId) {
		if (serviceId == null || areaId == null) {
			return false;
		}
		return this.jdbc.sql("""
				with recursive up as (
				  select id, parent_id from administrative_areas where id = :area
				  union all
				  select a.id, a.parent_id from administrative_areas a join up on a.id = up.parent_id)
				select exists (
				  select 1 from tutor_service_locations sl join tutor_locations l on l.id = sl.tutor_location_id
				   where sl.service_id = :s and l.administrative_area_id in (select id from up))
				  and (select country_code from administrative_areas where id = :area)
				    = (select p.country_code from tutor_services s join tutor_profiles p on p.user_id = s.tutor_id where s.id = :s)""")
			.param("area", areaId)
			.param("s", serviceId)
			.query(Boolean.class)
			.single();
	}

	@Override
	public Map<UUID, Map<String, String>> areaNames(Collection<UUID> areaIds) {
		List<UUID> ids = (areaIds == null) ? List.of() : areaIds.stream().filter(java.util.Objects::nonNull).distinct().toList();
		if (ids.isEmpty()) {
			return Map.of();
		}
		Map<UUID, Map<String, String>> names = new java.util.HashMap<>();
		this.jdbc.sql("select id, name_i18n::text as names from administrative_areas where id in (:ids)").param("ids", ids).query((rs, i) -> {
			names.put(com.nemaz.school.common.persistence.Rows.uuid(rs, "id"), this.data.labels(rs.getString("names")));
			return null;
		}).list();
		return names;
	}

	@Override
	public Optional<String> tutorCountry(UUID tutorId) {
		return this.jdbc.sql("select country_code from tutor_profiles where user_id = :t").param("t", tutorId).query(String.class).optional().map(String::trim);
	}

	@Override
	public boolean homeOpen(UUID tutorId) {
		return tutorCountry(tutorId).map(this.settings::homeEnabled).orElse(false);
	}

}
