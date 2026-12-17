package com.nemaz.school.tutors.application;

import java.util.LinkedHashMap;
import java.util.Map;

import com.nemaz.school.tutors.TutorListingFigures;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** {@link TutorListingFigures} from the directory's one definition ({@link TutorDirectoryAccess#VISIBLE}), counted inside the database. */
@Component
class DefaultTutorListingFigures implements TutorListingFigures {

	private final JdbcClient jdbc;

	private final TutorDirectoryAccess access;

	DefaultTutorListingFigures(JdbcClient jdbc, TutorDirectoryAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<String, Long> visibleListings(String countryCode) {
		Map<String, Long> out = new LinkedHashMap<>();
		this.jdbc.sql("""
				select p.country_code, count(*) as n from tutor_profiles p join users u on u.id = p.user_id
				 where (cast(:c as text) is null or p.country_code = :c) and\s""" + TutorDirectoryAccess.VISIBLE + """
				 group by p.country_code order by p.country_code""")
			.param("c", countryCode)
			.param("listingNow", this.access.now())
			.query((rs, i) -> out.put(rs.getString("country_code").trim(), rs.getLong("n")))
			.list();
		return out;
	}

}
