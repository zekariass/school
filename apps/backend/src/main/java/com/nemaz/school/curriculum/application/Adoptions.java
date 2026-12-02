package com.nemaz.school.curriculum.application;

import java.sql.Date;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.id.Ids;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.application.CurriculumModels.EducationSystemView;
import com.nemaz.school.curriculum.application.CurriculumModels.VersionView;
import com.nemaz.school.curriculum.application.CurriculumSchools.SchoolInfo;
import com.nemaz.school.curriculum.application.SchoolModels.AdoptRequest;
import com.nemaz.school.curriculum.application.SchoolModels.AdoptionView;
import com.nemaz.school.curriculum.application.SchoolModels.EndAdoptionRequest;
import com.nemaz.school.curriculum.application.SchoolModels.GradeLevelMapping;
import com.nemaz.school.curriculum.application.SchoolModels.Mappings;
import com.nemaz.school.curriculum.application.SchoolModels.SubjectMapping;
import com.nemaz.school.curriculum.application.SchoolModels.SystemChoice;
import com.nemaz.school.curriculum.domain.VersionWindow;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A school's own curriculum choices (M16b; the callers have checked who may ask, {@link CurriculumAccess}): the education system
 * it follows, the versions it has adopted over time, and the mapping of its grades and subjects to curriculum levels and subjects.
 * <ul>
 * <li>A school adopts only an ACTIVE version of an education system that is <em>available to it</em> (its own system, else an
 * international one or one of its country: the one SQL rule {@code CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL}); a draft, a
 * retired version and another country's version look like an unknown id (404). One version cannot be adopted for overlapping
 * periods. Ending an adoption keeps the row: the history shows what the school followed when.</li>
 * <li>A grade or subject maps only to a level or subject of a version the school <em>currently</em> follows (an adoption that covers
 * today); a mapping stays when the adoption later ends (historic alignment) and can be changed or removed.</li>
 * </ul>
 */
@Service
public class Adoptions {

	private final JdbcClient jdbc;

	private final AuditLog audit;

	private final Clock clock;

	private final ObjectiveRows objectives;

	Adoptions(JdbcClient jdbc, AuditLog audit, Clock clock, ObjectiveRows objectives) {
		this.jdbc = jdbc;
		this.audit = audit;
		this.clock = clock;
		this.objectives = objectives;
	}

	// ---- adoptions -------------------------------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public List<AdoptionView> list(SchoolInfo school) {
		LocalDate today = school.today(this.clock);
		return this.jdbc.sql(ADOPTION_SELECT + " where a.school_id = :school order by a.adopted_from desc, a.id desc limit 200")
			.param("school", school.id())
			.query((rs, i) -> adoption(rs, today))
			.list();
	}

	@Transactional
	public AdoptionView adopt(CurrentUser user, SchoolInfo school, AdoptRequest r) {
		LocalDate today = school.today(this.clock);
		boolean available = this.jdbc.sql("""
				select exists (select 1 from curriculum_versions v join education_systems es on es.id = v.education_system_id
				               join schools s on s.id = :school where v.id = :version and v.status = 'ACTIVE' and\s"""
				+ CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL + ")")
			.param("school", school.id())
			.param("version", r.versionId())
			.query(Boolean.class)
			.single();
		if (!available) {
			throw ApiException.notFound("curriculum.version_not_found");
		}
		LocalDate from = (r.adoptedFrom() != null) ? r.adoptedFrom() : today;
		UUID id = Ids.newId();
		try {
			this.jdbc.sql("""
					insert into school_curriculum_adoptions (id, school_id, curriculum_version_id, adopted_from, adopted_by)
					values (:id, :school, :version, :from, :by)""")
				.param("id", id)
				.param("school", school.id())
				.param("version", r.versionId())
				.param("from", Date.valueOf(from))
				.param("by", user.userId())
				.update();
		}
		catch (DataIntegrityViolationException ex) {
			throw ApiException.conflict("curriculum.adoption_overlaps");
		}
		this.audit.record(AuditEntry.of("curriculum.adoption.create", AuditOutcome.SUCCESS)
			.target("school_curriculum_adoption", id)
			.school(school.id())
			.metadata("versionId", r.versionId().toString()));
		return one(id, school);
	}

	@Transactional
	public AdoptionView end(CurrentUser user, SchoolInfo school, UUID adoptionId, EndAdoptionRequest r) {
		LocalDate today = school.today(this.clock);
		record Open(LocalDate from, boolean open) {
		}
		Open row = this.jdbc.sql("select adopted_from, adopted_to is null as open from school_curriculum_adoptions where id = :id and school_id = :school for update")
			.param("id", adoptionId)
			.param("school", school.id())
			.query((rs, i) -> new Open(Rows.date(rs, "adopted_from"), rs.getBoolean("open")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("curriculum.adoption_not_found"));
		if (!row.open()) {
			throw ApiException.conflict("curriculum.adoption_ended");
		}
		LocalDate to = (r != null && r.adoptedTo() != null) ? r.adoptedTo() : (today.isBefore(row.from()) ? row.from() : today);
		if (to.isBefore(row.from())) {
			throw ApiException.unprocessable("curriculum.dates_invalid");
		}
		this.jdbc.sql("""
				update school_curriculum_adoptions set adopted_to = :to, ended_by = :by, updated_at = now(), version = version + 1
				where id = :id""")
			.param("id", adoptionId)
			.param("to", Date.valueOf(to))
			.param("by", user.userId())
			.update();
		this.audit.record(AuditEntry.of("curriculum.adoption.end", AuditOutcome.SUCCESS)
			.target("school_curriculum_adoption", adoptionId)
			.school(school.id()));
		return one(adoptionId, school);
	}

	private AdoptionView one(UUID id, SchoolInfo school) {
		LocalDate today = school.today(this.clock);
		return this.jdbc.sql(ADOPTION_SELECT + " where a.id = :id")
			.param("id", id)
			.query((rs, i) -> adoption(rs, today))
			.single();
	}

	private static final String ADOPTION_SELECT = """
			select a.id, a.adopted_from, a.adopted_to, v.id as version_id, v.name, v.version_label, v.effective_from, v.effective_to,
			       v.status, es.id as system_id, es.code as system_code, es.name as system_name, es.country_code as system_country
			from school_curriculum_adoptions a join curriculum_versions v on v.id = a.curriculum_version_id
			join education_systems es on es.id = v.education_system_id""";

	private static AdoptionView adoption(java.sql.ResultSet rs, LocalDate today) throws java.sql.SQLException {
		LocalDate from = Rows.date(rs, "adopted_from");
		LocalDate to = Rows.date(rs, "adopted_to");
		VersionView version = new VersionView(Rows.uuid(rs, "version_id"),
				new EducationSystemView(Rows.uuid(rs, "system_id"), rs.getString("system_code"), rs.getString("system_name"),
						rs.getString("system_country")),
				rs.getString("name"), rs.getString("version_label"), Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"),
				rs.getString("status"),
				VersionWindow.effectiveOn(rs.getString("status"), Rows.date(rs, "effective_from"), Rows.date(rs, "effective_to"), today));
		return new AdoptionView(Rows.uuid(rs, "id"), version, from, to, !today.isBefore(from) && (to == null || !today.isAfter(to)));
	}

	// ---- the school's education system -----------------------------------------------------------------------------

	/** The systems a school may choose from: active ones that are international or of its country. */
	@Transactional(readOnly = true)
	public List<SystemChoice> systems(SchoolInfo school) {
		return this.jdbc.sql("""
				select es.id, es.code, es.name, es.country_code, es.id = s.education_system_id as selected
				from education_systems es join schools s on s.id = :school
				where es.is_active and (es.country_code is null or es.country_code = s.country_code) or es.id = s.education_system_id
				order by es.name, es.id limit 200""")
			.param("school", school.id())
			.query((rs, i) -> new SystemChoice(Rows.uuid(rs, "id"), rs.getString("code"), rs.getString("name"), rs.getString("country_code"),
					rs.getBoolean("selected")))
			.list();
	}

	@Transactional
	public List<SystemChoice> setSystem(SchoolInfo school, UUID systemId) {
		if (systemId != null) {
			boolean allowed = this.jdbc.sql("""
					select exists (select 1 from education_systems es join schools s on s.id = :school
					               where es.id = :system and es.is_active and (es.country_code is null or es.country_code = s.country_code))""")
				.param("school", school.id())
				.param("system", systemId)
				.query(Boolean.class)
				.single();
			if (!allowed) {
				throw ApiException.notFound("curriculum.system_not_found");
			}
		}
		this.jdbc.sql("update schools set education_system_id = :system, updated_at = now(), version = version + 1 where id = :school")
			.param("system", systemId)
			.param("school", school.id())
			.update();
		this.audit.record(AuditEntry.of("curriculum.education_system.set", AuditOutcome.SUCCESS)
			.target("school", school.id())
			.school(school.id())
			.metadata("educationSystemId", (systemId == null) ? null : systemId.toString()));
		return systems(new SchoolInfo(school.id(), school.countryCode(), systemId, school.zone()));
	}

	// ---- mapping of grades and subjects ----------------------------------------------------------------------------

	@Transactional(readOnly = true)
	public Mappings mappings(SchoolInfo school) {
		List<GradeLevelMapping> grades = this.jdbc.sql("""
				select g.id, g.name, g.code, g.sequence, g.academic_level_id, l.curriculum_version_id, l.code as level_code,
				       l.name_i18n::text as level_name
				from grade_levels g left join academic_levels l on l.id = g.academic_level_id
				where g.school_id = :school and g.is_active order by g.sequence, g.id limit 200""")
			.param("school", school.id())
			.query((rs, i) -> new GradeLevelMapping(Rows.uuid(rs, "id"), rs.getString("name"), rs.getString("code"), rs.getInt("sequence"),
					Rows.uuid(rs, "academic_level_id"), Rows.uuid(rs, "curriculum_version_id"), rs.getString("level_code"),
					(rs.getString("level_name") == null) ? null : this.objectives.labels(rs.getString("level_name"))))
			.list();
		List<SubjectMapping> subjects = this.jdbc.sql("""
				select s.id, s.name, s.code, s.curriculum_subject_id, cs.curriculum_version_id, cs.code as subject_code,
				       cs.name_i18n::text as subject_name
				from subjects s left join curriculum_subjects cs on cs.id = s.curriculum_subject_id
				where s.school_id = :school and s.is_active order by s.name, s.id limit 500""")
			.param("school", school.id())
			.query((rs, i) -> new SubjectMapping(Rows.uuid(rs, "id"), rs.getString("name"), rs.getString("code"),
					Rows.uuid(rs, "curriculum_subject_id"), Rows.uuid(rs, "curriculum_version_id"), rs.getString("subject_code"),
					(rs.getString("subject_name") == null) ? null : this.objectives.labels(rs.getString("subject_name"))))
			.list();
		return new Mappings(grades, subjects);
	}

	@Transactional
	public void mapGradeLevel(SchoolInfo school, UUID gradeLevelId, UUID academicLevelId) {
		requireOwn("grade_levels", gradeLevelId, school.id());
		if (academicLevelId != null) {
			requireFollowed("academic_levels", academicLevelId, school);
		}
		this.jdbc.sql("update grade_levels set academic_level_id = :target, updated_at = now(), version = version + 1 where id = :id")
			.param("target", academicLevelId)
			.param("id", gradeLevelId)
			.update();
		audit("grade_level", gradeLevelId, school.id(), academicLevelId);
	}

	@Transactional
	public void mapSubject(SchoolInfo school, UUID subjectId, UUID curriculumSubjectId) {
		requireOwn("subjects", subjectId, school.id());
		if (curriculumSubjectId != null) {
			requireFollowed("curriculum_subjects", curriculumSubjectId, school);
		}
		this.jdbc.sql("update subjects set curriculum_subject_id = :target, updated_at = now(), version = version + 1 where id = :id")
			.param("target", curriculumSubjectId)
			.param("id", subjectId)
			.update();
		audit("subject", subjectId, school.id(), curriculumSubjectId);
	}

	private void requireOwn(String table, UUID id, UUID schoolId) {
		boolean own = this.jdbc.sql("select exists (select 1 from " + table + " where id = :id and school_id = :school)")
			.param("id", id)
			.param("school", schoolId)
			.query(Boolean.class)
			.single();
		if (!own) {
			throw ApiException.notFound("curriculum.mapping_target_not_found");
		}
	}

	/** The level or subject must belong to a version the school follows today (an adoption that covers the school's date). */
	private void requireFollowed(String table, UUID id, SchoolInfo school) {
		boolean followed = this.jdbc.sql("select exists (select 1 from " + table
				+ " x join school_curriculum_adoptions a on a.curriculum_version_id = x.curriculum_version_id and a.school_id = :school"
				+ " and a.adopted_from <= :today and (a.adopted_to is null or a.adopted_to >= :today)"
				+ " join curriculum_versions v on v.id = x.curriculum_version_id and v.status in ('ACTIVE', 'RETIRED') where x.id = :id)")
			.param("school", school.id())
			.param("today", Date.valueOf(school.today(this.clock)))
			.param("id", id)
			.query(Boolean.class)
			.single();
		if (!followed) {
			throw ApiException.unprocessable("curriculum.version_not_adopted");
		}
	}

	private void audit(String kind, UUID id, UUID schoolId, UUID target) {
		this.audit.record(AuditEntry.of("curriculum.mapping.set", AuditOutcome.SUCCESS)
			.target(kind, id)
			.school(schoolId)
			.metadata("mapped", target != null));
	}

}
