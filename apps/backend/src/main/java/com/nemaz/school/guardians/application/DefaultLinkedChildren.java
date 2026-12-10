package com.nemaz.school.guardians.application;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.time.Period;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.GuardianPermission;
import com.nemaz.school.guardians.LinkedChildren;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link LinkedChildren} on top of {@link GuardianAccess} (the live link rule, with {@link GuardianPermission#BOOK_AND_PAY}) and one
 * read of the child's first name, date of birth and grade. The age and the minor flag come from the full date of birth; the grade is
 * that of the ACTIVE class in the school that verified this adult's link. Nothing is cached.
 */
@Component
@Transactional(readOnly = true)
class DefaultLinkedChildren implements LinkedChildren {

	private static final int ADULT_AGE = 18;

	private final JdbcClient jdbc;

	private final GuardianAccess access;

	private final Clock clock;

	DefaultLinkedChildren(JdbcClient jdbc, GuardianAccess access, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.clock = clock;
	}

	@Override
	public Optional<ChildBasics> basics(UUID adultUserId, UUID studentId) {
		if (adultUserId == null || studentId == null || !this.access.can(adultUserId, studentId, GuardianPermission.BOOK_AND_PAY)) {
			return Optional.empty();
		}
		return read(adultUserId, studentId);
	}

	@Override
	public List<ChildBasics> children(UUID adultUserId) {
		return this.access.childrenOf(adultUserId)
			.stream()
			.filter((g) -> g.allows(GuardianPermission.BOOK_AND_PAY))
			.map(GuardianGrant::studentId)
			.distinct()
			.map((student) -> read(adultUserId, student))
			.flatMap(Optional::stream)
			.toList();
	}

	private Optional<ChildBasics> read(UUID adult, UUID studentId) {
		LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
		return this.jdbc.sql("""
				select u.given_name, u.date_of_birth,
				       (select g.name from student_guardians sg
				          join class_students cs on cs.student_id = u.id and cs.status = 'ACTIVE' and cs.school_id = sg.verified_by_school_id
				          join classes c on c.id = cs.class_id and c.school_id = cs.school_id
				          join grade_levels g on g.id = c.grade_level_id and g.school_id = c.school_id
				         where sg.student_id = u.id and sg.guardian_id = :adult and sg.status = 'ACTIVE'
				         order by g.sequence desc limit 1) as grade
				  from users u where u.id = :id and u.deleted_at is null""")
			.param("id", studentId)
			.param("adult", adult)
			.query((rs, i) -> {
				Date born = rs.getDate("date_of_birth");
				Integer age = (born == null) ? null : Math.max(0, Period.between(born.toLocalDate(), today).getYears());
				return new ChildBasics(studentId, rs.getString("given_name"), rs.getString("grade"), age, age == null || age < ADULT_AGE);
			})
			.optional();
	}

}
