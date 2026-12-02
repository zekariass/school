package com.nemaz.school.fees.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.fees.application.BillingPeriods.Basis;
import com.nemaz.school.fees.application.BillingPeriods.Term;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Reads what the billing periods of a fee structure depend on: its academic year's dates and that year's terms. */
@Component
class FeeBasis {

	private final JdbcClient jdbc;

	FeeBasis(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	Basis of(UUID schoolId, UUID structureId) {
		record Year(UUID id, java.time.LocalDate starts, java.time.LocalDate ends) {
		}
		Year year = this.jdbc.sql("""
				select y.id, y.starts_on, y.ends_on from fee_structures st
				join academic_years y on y.id = st.academic_year_id and y.school_id = st.school_id
				where st.id = :id and st.school_id = :s""")
			.param("id", structureId)
			.param("s", schoolId)
			.query((rs, i) -> new Year(Rows.uuid(rs, "id"), Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("fee.structure_not_found"));
		List<Term> terms = this.jdbc.sql("""
				select id, starts_on, ends_on from academic_periods
				where academic_year_id = :y and school_id = :s and period_type = 'TERM' order by starts_on, id""")
			.param("y", year.id())
			.param("s", schoolId)
			.query((rs, i) -> new Term(Rows.uuid(rs, "id"), Rows.date(rs, "starts_on"), Rows.date(rs, "ends_on")))
			.list();
		return new Basis(structureId, year.id(), year.starts(), year.ends(), terms);
	}

}
