package com.nemaz.school.curriculum.application;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * What the curriculum module needs to know about a school: its country (which education systems it may use, D42: from the
 * row, never a literal), its own education system when one is set, and its time zone (the date a version counts as in force).
 */
@Component
public class CurriculumSchools {

	public record SchoolInfo(UUID id, String countryCode, UUID educationSystemId, ZoneId zone) {

		public LocalDate today(Clock clock) {
			return LocalDate.ofInstant(clock.instant(), this.zone);
		}

	}

	/**
	 * The SQL condition "the education system {@code es} may be used by the school {@code s}": it is active and is either the
	 * school's own system, or (when the school has none) an international system or one of the school's country. Shared by the
	 * picker, the tagging rules and the evidence rules so that they cannot disagree.
	 */
	static final String SYSTEM_AVAILABLE_TO_SCHOOL = """
			es.is_active and (case when s.education_system_id is not null then es.id = s.education_system_id
			                       else (es.country_code is null or es.country_code = s.country_code) end)""";

	private final JdbcClient jdbc;

	CurriculumSchools(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Optional<SchoolInfo> find(UUID schoolId) {
		return this.jdbc.sql("select id, country_code, education_system_id, timezone from schools where id = :id")
			.param("id", schoolId)
			.query((rs, i) -> new SchoolInfo(rs.getObject("id", UUID.class), rs.getString("country_code"),
					rs.getObject("education_system_id", UUID.class), zone(rs.getString("timezone"))))
			.optional();
	}

	static ZoneId zone(String id) {
		try {
			return ZoneId.of(id);
		}
		catch (DateTimeException | NullPointerException ex) {
			return ZoneOffset.UTC;
		}
	}

}
