package com.nemaz.school.curriculum.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.ObjectiveRef;
import com.nemaz.school.curriculum.ObjectiveTag;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Tags over {@code curriculum_mappings}. Authorization belongs to the module that owns the target: every call goes through the
 * {@link CurriculumTargetPolicy} bean of the target's type (none registered: refused, so a new target type is closed until its
 * module opens it). The rules of a new tag (the objective's version is ACTIVE and in force on the school's date, and the
 * school may use its education system) live here, in one place.
 */
@Service
class TaggingService implements CurriculumTagging {

	/** Tags of one objective inspected by {@link #readableTargets}. */
	private static final int SCAN_CAP = 1000;

	private static final int SCAN_BATCH = 200;

	private final Map<CurriculumTargetType, CurriculumTargetPolicy> policies = new EnumMap<>(CurriculumTargetType.class);

	private final JdbcClient jdbc;

	private final ObjectiveRows rows;

	private final CurriculumSettings settings;

	private final CurriculumSchools schools;

	private final AuditLog audit;

	private final Clock clock;

	TaggingService(List<CurriculumTargetPolicy> policies, JdbcClient jdbc, ObjectiveRows rows, CurriculumSettings settings,
			CurriculumSchools schools, AuditLog audit, Clock clock) {
		for (CurriculumTargetPolicy policy : policies) {
			if (this.policies.putIfAbsent(policy.targetType(), policy) != null) {
				throw new IllegalStateException("More than one CurriculumTargetPolicy for " + policy.targetType());
			}
		}
		this.jdbc = jdbc;
		this.rows = rows;
		this.settings = settings;
		this.schools = schools;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public List<ObjectiveTag> tagsOf(CurrentUser user, CurriculumTargetType type, UUID targetId) {
		CurriculumTargetPolicy policy = policy(type);
		if (!policy.canRead(user, targetId)) {
			throw ApiException.notFound("curriculum.target_not_found");
		}
		if (!featureOn(policy.schoolOf(targetId).orElse(null))) {
			return List.of();
		}
		return tags(type, List.of(targetId)).getOrDefault(targetId, List.of());
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, List<ObjectiveTag>> tagsOfMany(CurrentUser user, CurriculumTargetType type, Collection<UUID> targetIds) {
		CurriculumTargetPolicy policy = policy(type);
		Set<UUID> ids = new LinkedHashSet<>(targetIds);
		if (ids.size() > MAX_TARGETS_PER_CALL) {
			throw ApiException.unprocessable("curriculum.too_many_targets", MAX_TARGETS_PER_CALL);
		}
		Map<UUID, Boolean> featureBySchool = new HashMap<>();
		Map<UUID, List<ObjectiveTag>> result = new LinkedHashMap<>();
		List<UUID> withTags = new ArrayList<>();
		for (UUID id : ids) {
			if (!policy.canRead(user, id)) {
				continue;
			}
			// readable, so it is in the answer; its tags only show while the school has the feature on
			result.put(id, List.of());
			UUID school = policy.schoolOf(id).orElse(null);
			if (school == null || featureBySchool.computeIfAbsent(school, this.settings::featureEnabled)) {
				withTags.add(id);
			}
		}
		if (!withTags.isEmpty()) {
			result.putAll(tags(type, withTags));
		}
		return result;
	}

	@Override
	@Transactional
	public List<ObjectiveTag> replaceTags(CurrentUser user, CurriculumTargetType type, UUID targetId,
			Collection<UUID> objectiveIds) {
		CurriculumTargetPolicy policy = policy(type);
		if (!policy.canRead(user, targetId)) {
			throw ApiException.notFound("curriculum.target_not_found");
		}
		if (!policy.canTag(user, targetId)) {
			throw ApiException.forbidden("curriculum.tag_denied");
		}
		UUID schoolId = policy.schoolOf(targetId).orElse(null);
		if (!featureOn(schoolId)) {
			throw ApiException.forbidden("curriculum.feature_disabled");
		}
		Set<UUID> wanted = new LinkedHashSet<>(objectiveIds);
		if (wanted.size() > MAX_TAGS_PER_TARGET) {
			throw ApiException.unprocessable("curriculum.too_many_tags", MAX_TAGS_PER_TARGET);
		}
		// two changes of one target's tags at the same time are applied one after the other
		this.jdbc.sql("select pg_advisory_xact_lock(hashtextextended(:key, 0))")
			.param("key", "curriculum.tags:" + type + ":" + targetId)
			.query()
			.listOfRows();
		Set<UUID> existing = new LinkedHashSet<>(this.jdbc.sql("""
				select learning_objective_id from curriculum_mappings where target_type = :type and target_id = :target""")
			.param("type", type.name())
			.param("target", targetId)
			.query(UUID.class)
			.list());
		Set<UUID> added = new LinkedHashSet<>(wanted);
		added.removeAll(existing);
		Set<UUID> removed = new LinkedHashSet<>(existing);
		removed.removeAll(wanted);
		if (!added.isEmpty() && eligible(schoolId, added).size() != added.size()) {
			throw ApiException.unprocessable("curriculum.objective_unavailable");
		}
		if (!removed.isEmpty()) {
			this.jdbc.sql("""
					delete from curriculum_mappings
					where target_type = :type and target_id = :target and learning_objective_id in (:objectives)""")
				.param("type", type.name())
				.param("target", targetId)
				.param("objectives", removed)
				.update();
		}
		for (UUID objective : added) {
			this.jdbc.sql("""
					insert into curriculum_mappings (learning_objective_id, target_type, target_id, tagged_by)
					values (:objective, :type, :target, :user)
					on conflict (learning_objective_id, target_type, target_id) do nothing""")
				.param("objective", objective)
				.param("type", type.name())
				.param("target", targetId)
				.param("user", user.userId())
				.update();
		}
		if (!added.isEmpty() || !removed.isEmpty()) {
			// ids and counts only: never the objectives' text and never anything of the target
			this.audit.record(AuditEntry.of("curriculum.tags.replace", AuditOutcome.SUCCESS)
				.target("curriculum_target", targetId)
				.school(schoolId)
				.metadata("targetType", type.name())
				.metadata("added", added.size())
				.metadata("removed", removed.size()));
		}
		return tags(type, List.of(targetId)).getOrDefault(targetId, List.of());
	}

	@Override
	@Transactional(readOnly = true)
	public List<UUID> readableTargets(CurrentUser user, CurriculumTargetType type, UUID objectiveId, int limit) {
		CurriculumTargetPolicy policy = policy(type);
		int wanted = Math.max(0, Math.min(limit, MAX_TARGETS_PER_CALL));
		List<UUID> result = new ArrayList<>();
		Map<UUID, Boolean> featureBySchool = new HashMap<>();
		UUID after = new UUID(0L, 0L);
		int scanned = 0;
		while (result.size() < wanted && scanned < SCAN_CAP) {
			List<Map.Entry<UUID, UUID>> batch = this.jdbc.sql("""
					select id, target_id from curriculum_mappings
					where learning_objective_id = :objective and target_type = :type and id > :after
					order by id limit :n""")
				.param("objective", objectiveId)
				.param("type", type.name())
				.param("after", after)
				.param("n", SCAN_BATCH)
				.query((rs, i) -> Map.entry(rs.getObject("id", UUID.class), rs.getObject("target_id", UUID.class)))
				.list();
			if (batch.isEmpty()) {
				break;
			}
			for (Map.Entry<UUID, UUID> mapping : batch) {
				after = mapping.getKey();
				scanned++;
				UUID target = mapping.getValue();
				if (result.size() < wanted && policy.canRead(user, target)) {
					UUID school = policy.schoolOf(target).orElse(null);
					if (school == null || featureBySchool.computeIfAbsent(school, this.settings::featureEnabled)) {
						result.add(target);
					}
				}
			}
		}
		return result;
	}

	@Override
	@Transactional
	public int removeAllTags(CurriculumTargetType type, UUID targetId) {
		int removed = this.jdbc.sql("delete from curriculum_mappings where target_type = :type and target_id = :target")
			.param("type", type.name())
			.param("target", targetId)
			.update();
		if (removed > 0) {
			this.audit.record(AuditEntry.of("curriculum.tags.clear", AuditOutcome.SUCCESS)
				.target("curriculum_target", targetId)
				.metadata("targetType", type.name())
				.metadata("removed", removed));
		}
		return removed;
	}

	/** Fail closed: a target type whose module registered no policy can be neither tagged nor read. */
	private CurriculumTargetPolicy policy(CurriculumTargetType type) {
		CurriculumTargetPolicy policy = this.policies.get(type);
		if (policy == null) {
			throw ApiException.forbidden("curriculum.target_type_unsupported");
		}
		return policy;
	}

	private boolean featureOn(UUID schoolId) {
		return schoolId == null || this.settings.featureEnabled(schoolId);
	}

	/** Which of the objectives may be newly tagged on an object of the school (or of the platform when the school is null). */
	private Set<UUID> eligible(UUID schoolId, Collection<UUID> objectives) {
		if (schoolId == null) {
			LocalDate today = LocalDate.ofInstant(this.clock.instant(), ZoneOffset.UTC);
			return new LinkedHashSet<>(this.jdbc.sql("""
					select o.id from learning_objectives o
					join curriculum_versions v on v.id = o.curriculum_version_id
					join education_systems es on es.id = v.education_system_id
					where o.id in (:objectives) and es.is_active and v.status = 'ACTIVE'
					  and v.effective_from <= :today and (v.effective_to is null or v.effective_to >= :today)""")
				.param("objectives", objectives)
				.param("today", java.sql.Date.valueOf(today))
				.query(UUID.class)
				.list());
		}
		Optional<CurriculumSchools.SchoolInfo> school = this.schools.find(schoolId);
		if (school.isEmpty()) {
			return Set.of();
		}
		return new LinkedHashSet<>(this.jdbc.sql("""
				select o.id from learning_objectives o
				join curriculum_versions v on v.id = o.curriculum_version_id
				join education_systems es on es.id = v.education_system_id
				join schools s on s.id = :school
				where o.id in (:objectives) and v.status = 'ACTIVE'
				  and v.effective_from <= :today and (v.effective_to is null or v.effective_to >= :today)
				  and\s""" + CurriculumSchools.SYSTEM_AVAILABLE_TO_SCHOOL)
			.param("school", schoolId)
			.param("objectives", objectives)
			.param("today", java.sql.Date.valueOf(school.get().today(this.clock)))
			.query(UUID.class)
			.list());
	}

	private Map<UUID, List<ObjectiveTag>> tags(CurriculumTargetType type, Collection<UUID> targets) {
		Map<UUID, List<ObjectiveTag>> result = new LinkedHashMap<>();
		this.jdbc.sql("select " + ObjectiveRows.COLUMNS + ", m.target_id, m.created_at as tagged_at from curriculum_mappings m "
				+ "join " + ObjectiveRows.FROM + " on o.id = m.learning_objective_id "
				+ "where m.target_type = :type and m.target_id in (:targets) order by m.created_at, m.id")
			.param("type", type.name())
			.param("targets", targets)
			.query((rs) -> {
				ObjectiveRef objective = this.rows.map(rs);
				result.computeIfAbsent(rs.getObject("target_id", UUID.class), (k) -> new ArrayList<>())
					.add(new ObjectiveTag(objective, rs.getTimestamp("tagged_at").toInstant()));
			});
		return result;
	}

}
