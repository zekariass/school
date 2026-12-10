package com.nemaz.school.guardians.application;

import java.sql.Date;
import java.time.YearMonth;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.nemaz.school.guardians.GuardianAccess;
import com.nemaz.school.guardians.GuardianAccess.GuardianGrant;
import com.nemaz.school.guardians.LinkedChildren;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link LinkedChildren} on top of {@link GuardianAccess} (the live link rule) and one read of the child's first name, month of birth
 * and grade. The grade is the grade level of the child's ACTIVE class (the highest sequence when there are several); nothing is cached.
 */
@Component
@Transactional(readOnly = true)
class DefaultLinkedChildren implements LinkedChildren {

	private final JdbcClient jdbc;

	private final GuardianAccess access;

	DefaultLinkedChildren(JdbcClient jdbc, GuardianAccess access) {
		this.jdbc = jdbc;
		this.access = access;
	}

	@Override
	public Optional<ChildBasics> basics(UUID adultUserId, UUID studentId) {
		if (adultUserId == null || studentId == null || !this.access.isActiveGuardian(adultUserId, studentId)) {
			return Optional.empty();
		}
		return read(studentId);
	}

	@Override
	public List<ChildBasics> children(UUID adultUserId) {
		return this.access.childrenOf(adultUserId).stream().map(GuardianGrant::studentId).distinct().map(this::read).flatMap(Optional::stream).toList();
	}

	private Optional<ChildBasics> read(UUID studentId) {
		return this.jdbc.sql("""
				select u.given_name, u.date_of_birth,
				       (select g.name from class_students cs join classes c on c.id = cs.class_id and c.school_id = cs.school_id
				          join grade_levels g on g.id = c.grade_level_id and g.school_id = c.school_id
				         where cs.student_id = u.id and cs.status = 'ACTIVE' order by g.sequence desc limit 1) as grade
				  from users u where u.id = :id and u.deleted_at is null""")
			.param("id", studentId)
			.query((rs, i) -> {
				Date born = rs.getDate("date_of_birth");
				return new ChildBasics(studentId, rs.getString("given_name"), rs.getString("grade"),
						(born == null) ? null : YearMonth.from(born.toLocalDate()));
			})
			.optional();
	}

}
