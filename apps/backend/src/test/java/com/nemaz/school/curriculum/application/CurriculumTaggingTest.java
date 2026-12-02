package com.nemaz.school.curriculum.application;

import java.time.Clock;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.curriculum.CurriculumTagging;
import com.nemaz.school.curriculum.CurriculumTargetPolicy;
import com.nemaz.school.curriculum.CurriculumTargetType;
import com.nemaz.school.curriculum.CurriculumTestSupport;
import com.nemaz.school.curriculum.ObjectiveTag;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The tagging port against a stand-in owner ({@link FakeTargetPolicy}): the owning module authorizes (allowed, refused, no policy
 * at all, unreadable target, another school), a tag is never readable without its target, and a new tag needs an objective that is
 * in force and that the target's school may use. The service is built by hand with the real database: a policy bean in the shared
 * context would collide with the real one of the module that later owns the type.
 */
@IntegrationTest
class CurriculumTaggingTest extends CurriculumTestSupport {

	@Autowired
	JdbcClient jdbcClient;

	@Autowired
	ObjectiveRows rows;

	@Autowired
	CurriculumSettings settings;

	@Autowired
	CurriculumSchools schools;

	@Autowired
	AuditLog audit;

	@Autowired
	Clock clock;

	@Autowired
	CurriculumTagging wired;

	@Autowired
	org.springframework.context.ApplicationContext context;

	private TaggingService service(FakeTargetPolicy... policies) {
		return new TaggingService(List.of(policies), this.jdbcClient, this.rows, this.settings, this.schools, this.audit, this.clock);
	}

	private CurrentUser user(UUID id) {
		return new CurrentUser(id, UUID.randomUUID(), null, List.of());
	}

	private static ApiException refused(Runnable call) {
		return (ApiException) catchThrowable(call);
	}

	private static Throwable catchThrowable(Runnable call) {
		try {
			call.run();
			return null;
		}
		catch (RuntimeException ex) {
			return ex;
		}
	}

	private static void assertRefused(Runnable call, HttpStatus status, String code) {
		ApiException ex = refused(call);
		assertThat(ex).as("expected " + code).isNotNull();
		assertThat(ex.status()).isEqualTo(status);
		assertThat(ex.code()).isEqualTo(code);
	}

	/** A school with the feature on and its own education system holding a mini curriculum in force. */
	private record Setup(UUID school, Mini curriculum) {
	}

	private Setup setup(String label) {
		UUID school = curriculumSchool(label);
		Mini mini = inForce(countryOf(school));
		this.jdbc.update("update schools set education_system_id = ? where id = ?", mini.system(), school);
		return new Setup(school, mini);
	}

	@Test
	void withNoPolicyForATypeEveryCallIsRefused() {
		Setup s = setup("tag-nopolicy");
		UUID teacher = this.personas.newTeacher(s.school, "tag-nopolicy-teacher");
		FakeTargetPolicy assignments = new FakeTargetPolicy(CurriculumTargetType.ASSIGNMENT);
		UUID mine = assignments.target(s.school, Set.of(), Set.of(teacher));
		TaggingService service = service(assignments);
		for (CurriculumTargetType type : CurriculumTargetType.values()) {
			if (type == CurriculumTargetType.ASSIGNMENT) {
				continue;
			}
			assertRefused(() -> service.replaceTags(user(teacher), type, mine, List.of(s.curriculum.first())), HttpStatus.FORBIDDEN,
					"curriculum.target_type_unsupported");
			assertRefused(() -> service.tagsOf(user(teacher), type, mine), HttpStatus.FORBIDDEN, "curriculum.target_type_unsupported");
			assertRefused(() -> service.tagsOfMany(user(teacher), type, List.of(mine)), HttpStatus.FORBIDDEN,
					"curriculum.target_type_unsupported");
			assertRefused(() -> service.readableTargets(user(teacher), type, s.curriculum.first(), 10), HttpStatus.FORBIDDEN,
					"curriculum.target_type_unsupported");
		}
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, mine)).isZero();
		// the running application: every type whose module has registered no policy bean is refused (M16a has none, so all of them)
		Set<CurriculumTargetType> registered = new java.util.HashSet<>();
		this.context.getBeansOfType(CurriculumTargetPolicy.class).values().forEach((p) -> registered.add(p.targetType()));
		for (CurriculumTargetType type : CurriculumTargetType.values()) {
			if (!registered.contains(type)) {
				assertRefused(() -> this.wired.tagsOf(user(teacher), type, UUID.randomUUID()), HttpStatus.FORBIDDEN,
						"curriculum.target_type_unsupported");
				assertRefused(() -> this.wired.replaceTags(user(teacher), type, UUID.randomUUID(), List.of()), HttpStatus.FORBIDDEN,
						"curriculum.target_type_unsupported");
			}
		}
	}

	@Test
	void twoPoliciesForOneTypeStopTheApplication() {
		assertThatThrownBy(() -> service(new FakeTargetPolicy(CurriculumTargetType.ASSIGNMENT),
				new FakeTargetPolicy(CurriculumTargetType.ASSIGNMENT))).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void theOwnersEditorsTagReadersReadAndStrangersSeeNothing() {
		Setup s = setup("tag-owner");
		UUID editor = this.personas.newTeacher(s.school, "tag-owner-editor");
		UUID reader = this.personas.newTeacher(s.school, "tag-owner-reader");
		UUID stranger = this.personas.newTeacher(s.school, "tag-owner-stranger");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.ASSIGNMENT);
		UUID target = policy.target(s.school, Set.of(reader), Set.of(editor));
		TaggingService service = service(policy);

		List<ObjectiveTag> tagged = service.replaceTags(user(editor), CurriculumTargetType.ASSIGNMENT, target,
				List.of(s.curriculum.second(), s.curriculum.first()));
		assertThat(tagged).extracting((t) -> t.objective().id()).containsExactlyInAnyOrder(s.curriculum.first(), s.curriculum.second());
		ObjectiveTag one = tagged.stream().filter((t) -> t.objective().id().equals(s.curriculum.first())).findFirst().orElseThrow();
		assertThat(one.objective().code()).isEqualTo("OBJ-1");
		assertThat(one.objective().description()).containsEntry("en", "Count to ten");
		assertThat(one.objective().topicTitle()).containsEntry("en", "Counting");
		assertThat(one.objective().versionId()).isEqualTo(s.curriculum.version());
		assertThat(one.objective().subjectId()).isEqualTo(s.curriculum.subject());
		assertThat(one.objective().levelId()).isEqualTo(s.curriculum.level());

		// a reader may read the tags but not change them
		assertThat(service.tagsOf(user(reader), CurriculumTargetType.ASSIGNMENT, target)).hasSize(2);
		assertRefused(() -> service.replaceTags(user(reader), CurriculumTargetType.ASSIGNMENT, target, List.of()), HttpStatus.FORBIDDEN,
				"curriculum.tag_denied");
		// a stranger neither reads nor changes, and cannot tell the target exists
		assertRefused(() -> service.tagsOf(user(stranger), CurriculumTargetType.ASSIGNMENT, target), HttpStatus.NOT_FOUND,
				"curriculum.target_not_found");
		assertRefused(() -> service.replaceTags(user(stranger), CurriculumTargetType.ASSIGNMENT, target, List.of()), HttpStatus.NOT_FOUND,
				"curriculum.target_not_found");
		assertRefused(() -> service.tagsOf(user(editor), CurriculumTargetType.ASSIGNMENT, UUID.randomUUID()), HttpStatus.NOT_FOUND,
				"curriculum.target_not_found");
		assertThat(service.tagsOf(user(editor), CurriculumTargetType.ASSIGNMENT, target)).hasSize(2);

		// a list: only what the user may read, and without a tag the answer is empty
		UUID untagged = policy.target(s.school, Set.of(reader), Set.of());
		UUID hidden = policy.target(s.school, Set.of(), Set.of(editor));
		var many = service.tagsOfMany(user(reader), CurriculumTargetType.ASSIGNMENT, List.of(target, untagged, hidden, UUID.randomUUID()));
		assertThat(many.keySet()).containsExactlyInAnyOrder(target, untagged);
		assertThat(many.get(target)).hasSize(2);
		assertThat(many.get(untagged)).isEmpty();
	}

	@Test
	void replacingTagsAddsRemovesAndAuditsIdsAndCountsOnly() {
		Setup s = setup("tag-replace");
		UUID editor = this.personas.newTeacher(s.school, "tag-replace-editor");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.PORTFOLIO_ITEM);
		UUID target = policy.target(s.school, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		CurriculumTargetType type = CurriculumTargetType.PORTFOLIO_ITEM;

		service.replaceTags(user(editor), type, target, List.of(s.curriculum.first()));
		assertThat(auditCount(target)).isEqualTo(1);
		// the same set again changes nothing and writes no audit row
		service.replaceTags(user(editor), type, target, List.of(s.curriculum.first()));
		assertThat(auditCount(target)).isEqualTo(1);
		List<ObjectiveTag> swapped = service.replaceTags(user(editor), type, target, List.of(s.curriculum.second()));
		assertThat(swapped).extracting((t) -> t.objective().id()).containsExactly(s.curriculum.second());
		assertThat(auditCount(target)).isEqualTo(2);
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, target)).isEqualTo(1);
		// the audit rows carry the kind of target and counts, and no text
		String metadata = this.jdbc.queryForObject("""
				select string_agg(metadata::text, ' ') from audit_logs where action = 'curriculum.tags.replace' and target_id = ?""",
				String.class, target);
		assertThat(metadata).contains("PORTFOLIO_ITEM").doesNotContain("Count to");
		assertThat(this.jdbc.queryForObject("select school_id from audit_logs where action = 'curriculum.tags.replace' and target_id = ? limit 1",
				UUID.class, target)).isEqualTo(s.school);
		// an empty set removes everything
		assertThat(service.replaceTags(user(editor), type, target, List.of())).isEmpty();
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, target)).isZero();
		// duplicates in the request are one tag
		assertThat(service.replaceTags(user(editor), type, target, List.of(s.curriculum.first(), s.curriculum.first()))).hasSize(1);
	}

	private int auditCount(UUID target) {
		return this.jdbc.queryForObject("select count(*) from audit_logs where action = 'curriculum.tags.replace' and target_id = ?",
				Integer.class, target);
	}

	@Test
	void aNewTagNeedsAnObjectiveInForceThatTheSchoolMayUse() {
		Setup s = setup("tag-eligible");
		UUID editor = this.personas.newTeacher(s.school, "tag-eligible-editor");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.ASSESSMENT);
		UUID target = policy.target(s.school, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		CurriculumTargetType type = CurriculumTargetType.ASSESSMENT;
		LocalDate today = LocalDate.now();
		// the school's own system holds versions in every state; only an ACTIVE one in force qualifies
		UUID systemId = s.curriculum.system();
		UUID future = version(systemId, "ACTIVE", today.plusDays(2), null);
		UUID ended = version(systemId, "ACTIVE", today.minusYears(1), today.minusDays(2));
		UUID retired = version(systemId, "RETIRED", today.minusYears(1), null);
		UUID draftVersion = version(systemId, "DRAFT", today.minusYears(1), null);
		List<UUID> unusable = new ArrayList<>();
		for (UUID version : List.of(future, ended, retired, draftVersion)) {
			UUID level = level(version, "L", 1);
			UUID subject = subject(version, "S");
			UUID topic = topic(version, subject, level, null, "T", 1);
			unusable.add(objective(version, topic, "X", "Unusable", 1));
		}
		// another school's own system and an international or foreign system the school is not offered
		UUID other = curriculumSchool("tag-eligible-other");
		Mini theirs = inForce(countryOf(other));
		this.jdbc.update("update schools set education_system_id = ? where id = ?", theirs.system(), other);
		unusable.add(theirs.first());
		unusable.add(UUID.randomUUID());

		for (UUID objective : unusable) {
			assertRefused(() -> service.replaceTags(user(editor), type, target, List.of(s.curriculum.first(), objective)), HttpStatus.UNPROCESSABLE_CONTENT,
					"curriculum.objective_unavailable");
		}
		// nothing was half-written
		assertThat(this.jdbc.queryForObject("select count(*) from curriculum_mappings where target_id = ?", Integer.class, target)).isZero();
		assertThat(service.replaceTags(user(editor), type, target, List.of(s.curriculum.first()))).hasSize(1);

		// a tag the target already has survives the retirement of its version, and stays when the set is saved again
		this.jdbc.update("update curriculum_versions set status = 'RETIRED' where id = ?", s.curriculum.version());
		assertThat(service.tagsOf(user(editor), type, target)).hasSize(1);
		assertThat(service.replaceTags(user(editor), type, target, List.of(s.curriculum.first()))).hasSize(1);
		// but the retired version takes no new tag
		assertRefused(() -> service.replaceTags(user(editor), type, target, List.of(s.curriculum.first(), s.curriculum.second())),
				HttpStatus.UNPROCESSABLE_CONTENT, "curriculum.objective_unavailable");
	}

	@Test
	void aSchoolWithoutItsOwnSystemMayUseInternationalAndItsCountrysSystemsOnly() {
		UUID school = curriculumSchool("tag-country");
		UUID editor = this.personas.newTeacher(school, "tag-country-editor");
		String country = countryOf(school);
		String foreign = this.jdbc.queryForObject("select code from countries where code <> ? order by code limit 1", String.class, country);
		Mini ofCountry = inForce(country);
		Mini international = inForce(null);
		Mini abroad = inForce(foreign);
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.LESSON_PLAN);
		UUID target = policy.target(school, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		CurriculumTargetType type = CurriculumTargetType.LESSON_PLAN;

		assertThat(service.replaceTags(user(editor), type, target, List.of(ofCountry.first(), international.first()))).hasSize(2);
		assertRefused(() -> service.replaceTags(user(editor), type, target, List.of(abroad.first())), HttpStatus.UNPROCESSABLE_CONTENT,
				"curriculum.objective_unavailable");
	}

	@Test
	void atMostFiftyTagsPerTarget() {
		Setup s = setup("tag-max");
		UUID editor = this.personas.newTeacher(s.school, "tag-max-editor");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.BANK_QUESTION);
		UUID target = policy.target(s.school, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		List<UUID> fifty = new ArrayList<>();
		for (int i = 0; i < CurriculumTagging.MAX_TAGS_PER_TARGET; i++) {
			fifty.add(objective(s.curriculum.version(), s.curriculum.topic(), "B" + i, "Bulk " + i, 10 + i));
		}
		assertThat(service.replaceTags(user(editor), CurriculumTargetType.BANK_QUESTION, target, fifty)).hasSize(50);
		List<UUID> fiftyOne = new ArrayList<>(fifty);
		fiftyOne.add(s.curriculum.first());
		assertRefused(() -> service.replaceTags(user(editor), CurriculumTargetType.BANK_QUESTION, target, fiftyOne),
				HttpStatus.UNPROCESSABLE_CONTENT, "curriculum.too_many_tags");
		assertThat(service.tagsOf(user(editor), CurriculumTargetType.BANK_QUESTION, target)).hasSize(50);
	}

	@Test
	void aSchoolWithTheFeatureOffNeitherTagsNorShowsTags() {
		Setup s = setup("tag-off");
		UUID editor = this.personas.newTeacher(s.school, "tag-off-editor");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.ASSIGNMENT);
		UUID target = policy.target(s.school, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		CurriculumTargetType type = CurriculumTargetType.ASSIGNMENT;
		service.replaceTags(user(editor), type, target, List.of(s.curriculum.first()));

		setFeature(s.school, false);
		assertThat(service.tagsOf(user(editor), type, target)).isEmpty();
		assertThat(service.tagsOfMany(user(editor), type, List.of(target)).get(target)).isEmpty();
		assertThat(service.readableTargets(user(editor), type, s.curriculum.first(), 10)).isEmpty();
		assertRefused(() -> service.replaceTags(user(editor), type, target, List.of(s.curriculum.second())), HttpStatus.FORBIDDEN,
				"curriculum.feature_disabled");
		// the tags are still stored: switching the feature on again shows them
		setFeature(s.school, true);
		assertThat(service.tagsOf(user(editor), type, target)).hasSize(1);
	}

	@Test
	void aPlatformLevelObjectNeedsNoSchoolButAnActiveVersionInForce() {
		UUID editor = this.personas.newTeacher(this.personas.newSchool("tag-platform"), "tag-platform-editor");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.LIBRARY_RESOURCE);
		UUID target = policy.target(null, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		Mini active = inForce(null);
		Mini draft = mini(null, "DRAFT", LocalDate.now().minusYears(1), null);
		assertThat(service.replaceTags(user(editor), CurriculumTargetType.LIBRARY_RESOURCE, target, List.of(active.first()))).hasSize(1);
		assertRefused(() -> service.replaceTags(user(editor), CurriculumTargetType.LIBRARY_RESOURCE, target, List.of(draft.first())),
				HttpStatus.UNPROCESSABLE_CONTENT, "curriculum.objective_unavailable");
	}

	@Test
	void readableTargetsAreFilteredByTheOwner() {
		Setup s = setup("tag-browse");
		UUID editor = this.personas.newTeacher(s.school, "tag-browse-editor");
		UUID viewer = this.personas.newTeacher(s.school, "tag-browse-viewer");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.ACTIVITY_TEMPLATE);
		TaggingService service = service(policy);
		CurriculumTargetType type = CurriculumTargetType.ACTIVITY_TEMPLATE;
		List<UUID> shared = new ArrayList<>();
		for (int i = 0; i < 3; i++) {
			UUID target = policy.target(s.school, Set.of(viewer), Set.of(editor));
			service.replaceTags(user(editor), type, target, List.of(s.curriculum.first()));
			shared.add(target);
		}
		UUID privateTarget = policy.target(s.school, Set.of(), Set.of(editor));
		service.replaceTags(user(editor), type, privateTarget, List.of(s.curriculum.first()));

		assertThat(service.readableTargets(user(viewer), type, s.curriculum.first(), 10)).containsExactlyInAnyOrderElementsOf(shared);
		assertThat(service.readableTargets(user(viewer), type, s.curriculum.first(), 2)).hasSize(2);
		assertThat(service.readableTargets(user(editor), type, s.curriculum.first(), 10)).hasSize(4).contains(privateTarget);
		assertThat(service.readableTargets(user(viewer), type, s.curriculum.second(), 10)).isEmpty();
		assertThat(service.readableTargets(user(viewer), type, s.curriculum.first(), 0)).isEmpty();
	}

	@Test
	void anOwnerDeletingATargetRemovesItsTags() {
		Setup s = setup("tag-clear");
		UUID editor = this.personas.newTeacher(s.school, "tag-clear-editor");
		FakeTargetPolicy policy = new FakeTargetPolicy(CurriculumTargetType.QUIZ_QUESTION);
		UUID target = policy.target(s.school, Set.of(), Set.of(editor));
		UUID other = policy.target(s.school, Set.of(), Set.of(editor));
		TaggingService service = service(policy);
		CurriculumTargetType type = CurriculumTargetType.QUIZ_QUESTION;
		service.replaceTags(user(editor), type, target, List.of(s.curriculum.first(), s.curriculum.second()));
		service.replaceTags(user(editor), type, other, List.of(s.curriculum.first()));
		assertThat(service.removeAllTags(type, target)).isEqualTo(2);
		assertThat(service.removeAllTags(type, target)).isZero();
		assertThat(service.tagsOf(user(editor), type, other)).hasSize(1);
	}

}
