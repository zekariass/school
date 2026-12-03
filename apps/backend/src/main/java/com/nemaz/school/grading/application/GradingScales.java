package com.nemaz.school.grading.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.tenancy.CountryResolver;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Which grading scheme applies and which band a mark belongs to. The scheme of an assessment is the one it names; else the
 * school's default scheme; else the default template of the school's country (read through {@link CountryResolver}: the country
 * is data, the templates come from the seed). A mark is scaled to the scheme's scale ({@code score / maxScore * scale}) and
 * belongs to the band with the highest minimum at or below it; a value below every band has no label. A scheme without bands (a
 * plain percentage) gives no label.
 */
@Component
class GradingScales {

	record Band(UUID id, String label, BigDecimal min) {
	}

	record Scale(UUID schemeId, BigDecimal maxValue, List<Band> bands, int places, RoundingMode mode) {

		/** The band of a mark: {@code score} out of {@code maxScore}. */
		Optional<Band> forScore(BigDecimal score, BigDecimal maxScore) {
			if (score == null || maxScore == null || maxScore.signum() <= 0) {
				return Optional.empty();
			}
			return bandAt(score.multiply(this.maxValue).divide(maxScore, 4, RoundingMode.HALF_UP));
		}

		/** The band of a percentage (0 to 100). */
		Optional<Band> forPercent(BigDecimal percent) {
			if (percent == null) {
				return Optional.empty();
			}
			return bandAt(percent.multiply(this.maxValue).divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP));
		}

		private Optional<Band> bandAt(BigDecimal scaled) {
			return this.bands.stream().filter((b) -> b.min().compareTo(scaled) <= 0).max(Comparator.comparing(Band::min));
		}

	}

	private final JdbcClient jdbc;

	private final CountryResolver countries;

	GradingScales(JdbcClient jdbc, CountryResolver countries) {
		this.jdbc = jdbc;
		this.countries = countries;
	}

	/** The scale of an assessment: its own scheme, else the school's default, else the country's default template. */
	Optional<Scale> forAssessment(UUID schoolId, UUID schemeId) {
		if (schemeId != null) {
			return load(schemeId);
		}
		return schoolDefault(schoolId);
	}

	Optional<Scale> schoolDefault(UUID schoolId) {
		Optional<UUID> own = this.jdbc.sql("select id from grading_schemes where school_id = :school and is_default")
			.param("school", schoolId)
			.query(UUID.class)
			.optional();
		if (own.isPresent()) {
			return load(own.get());
		}
		String country = this.countries.forSchool(schoolId).code();
		return this.jdbc.sql("select id from grading_schemes where school_id is null and country_code = :country and is_default")
			.param("country", country)
			.query(UUID.class)
			.optional()
			.flatMap(this::load);
	}

	Optional<Scale> load(UUID schemeId) {
		record Header(BigDecimal max, int places, String mode) {
		}
		Header header = this.jdbc.sql("select max_value, rounding_places, rounding_mode from grading_schemes where id = :id")
			.param("id", schemeId)
			.query((rs, i) -> new Header(rs.getBigDecimal("max_value"), rs.getInt("rounding_places"), rs.getString("rounding_mode")))
			.optional()
			.orElse(null);
		if (header == null) {
			return Optional.empty();
		}
		BigDecimal max = header.max();
		List<Band> bands = this.jdbc.sql("select id, label, min_value from grading_scheme_bands where grading_scheme_id = :id order by min_value")
			.param("id", schemeId)
			.query((rs, i) -> new Band(Rows.uuid(rs, "id"), rs.getString("label"), rs.getBigDecimal("min_value")))
			.list();
		return Optional.of(new Scale(schemeId, max, bands, header.places(), RoundingMode.valueOf(header.mode())));
	}

}
