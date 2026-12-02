package com.nemaz.school.library.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.common.security.AccessControl;
import com.nemaz.school.common.security.AccessScope;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.library.application.LibraryRows.ResourceRow;
import com.nemaz.school.moderation.CaseDecided;
import com.nemaz.school.moderation.ModerationTarget;
import com.nemaz.school.moderation.ReasonCodes;
import com.nemaz.school.moderation.ReportTarget;
import com.nemaz.school.moderation.ReviewContent;
import com.nemaz.school.moderation.ReviewContent.Item;
import com.nemaz.school.moderation.TargetRef;
import com.nemaz.school.moderation.TargetTypes;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * The library's side of the moderation SPIs (docs/Safeguarding_Rules.md S1.1, S2.4, S3; U-27; M19 step 5).
 * <ul>
 * <li><b>May this reporter see it?</b> The library's one predicate ({@link LibraryVisibility#find}: audience rules, status, the
 * moderation hide, the feature switch), so what a person cannot read they cannot report, and a report of something unseen answers
 * the same generic 404. Only PUBLISHED resources are reportable. The <em>subject</em> of the case is the resource's creator, who
 * cannot report their own (409 {@code moderation.cannot_report_own}).</li>
 * <li><b>A copyright report hides the resource until it is decided</b> ({@link #onReportAccepted}): the resource disappears for
 * everybody but its creator at once (a provisional hide); a decision of NO_ACTION, WARN_USER or SUSPEND_USER lifts it
 * ({@link #on(CaseDecided)}), a HIDE or REMOVE keeps it hidden for good (REMOVE cannot be restored by the case), an ESCALATE keeps
 * it hidden while the incident is open. Other reasons leave the resource visible while the case is open.</li>
 * <li><b>Hide and remove never destroy anything.</b> They set {@code moderation_hidden_at}; the predicate then lets only the
 * creator read it, in lists, the single read, collections, the media policy and the curriculum policy alike. A delete by its
 * creator keeps the file and the tags (evidence hold).</li>
 * <li><b>The reviewer path</b> returns the reported resource (title, description, link, file ids), in any state; the moderation
 * module audits the read, and the school's moderators can read the file of a resource a case concerns ({@link #readsHeld}).</li>
 * </ul>
 * No title, text or link travels anywhere but into the reviewer path's answer.
 */
@Component
class LibraryModeration implements ReportTarget, ModerationTarget {

	private static final Set<String> TYPES = Set.of(TargetTypes.LIBRARY_RESOURCE);

	private final JdbcClient jdbc;

	private final LibraryVisibility visibility;

	private final AccessControl access;

	private final Clock clock;

	LibraryModeration(JdbcClient jdbc, LibraryVisibility visibility, AccessControl access, Clock clock) {
		this.jdbc = jdbc;
		this.visibility = visibility;
		this.access = access;
		this.clock = clock;
	}

	@Override
	public Set<String> targetTypes() {
		return TYPES;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// ReportTarget

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> resolveFor(CurrentUser reporter, String type, UUID id) {
		if (!TYPES.contains(type)) {
			return Optional.empty();
		}
		return this.visibility.find(reporter, id).filter((r) -> r.published() && !r.hidden()).map(LibraryModeration::ref);
	}

	@Override
	@Transactional(readOnly = true)
	public Optional<TargetRef> describe(String type, UUID id) {
		return TYPES.contains(type) ? this.visibility.raw(id).map(LibraryModeration::ref) : Optional.empty();
	}

	private static TargetRef ref(ResourceRow row) {
		return new TargetRef(TargetTypes.LIBRARY_RESOURCE, row.id(), row.schoolId(), row.createdBy());
	}

	/** A copyright report hides the resource until the case is decided (a provisional hide); nothing else changes. */
	@Override
	@Transactional
	public void onReportAccepted(UUID reportId, UUID reporterId, TargetRef target, String reasonCode, String details) {
		if (!ReasonCodes.COPYRIGHT.equals(reasonCode) || !TYPES.contains(target.type())) {
			return;
		}
		this.jdbc.sql("""
				update library_resources set moderation_hidden_at = :now, moderation_provisional = true, updated_at = :now
				where id = :id and moderation_hidden_at is null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", target.id())
			.update();
	}

	/**
	 * A moderator of the resource's school (school.moderation.manage) may read the file of a resource a moderation case concerns,
	 * also while it is hidden or after its creator deleted it (the evidence hold keeps the file); nobody else gets anything here.
	 */
	boolean readsHeld(CurrentUser user, UUID resourceId) {
		UUID schoolId = this.jdbc.sql("select school_id from library_resources where id = :id and moderation_case_id is not null")
			.param("id", resourceId)
			.query(UUID.class)
			.optional()
			.orElse(null);
		return schoolId != null && this.access.can(user, Permissions.SCHOOL_MODERATION_MANAGE, AccessScope.school(schoolId));
	}

	// ---------------------------------------------------------------------------------------------------------------
	// ModerationTarget

	@Override
	@Transactional
	public void hold(String type, UUID id, UUID caseId) {
		this.jdbc.sql("update library_resources set moderation_case_id = :c where id = :id and moderation_case_id is null")
			.param("c", caseId)
			.param("id", id)
			.update();
	}

	@Override
	@Transactional
	public void takeDown(String type, UUID id, UUID caseId, UUID actorId, boolean removal) {
		// HIDE and REMOVE both set the moderation state (the decision makes a provisional hide final); the case decides what it
		// may restore. Already unavailable stays so.
		this.jdbc.sql("""
				update library_resources set moderation_case_id = :c, moderation_hidden_at = coalesce(moderation_hidden_at, :now),
				       moderation_provisional = false, updated_at = :now
				where id = :id""")
			.param("c", caseId)
			.param("now", Timestamp.from(this.clock.instant()))
			.param("id", id)
			.update();
	}

	@Override
	@Transactional
	public void restore(String type, UUID id, UUID caseId, UUID actorId) {
		this.jdbc.sql("""
				update library_resources set moderation_hidden_at = null, moderation_provisional = false, updated_at = :now
				where id = :id and moderation_case_id = :c and moderation_hidden_at is not null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("c", caseId)
			.param("id", id)
			.update();
	}

	/** A decision that does not take the resource down lifts the provisional hide a copyright report caused. Idempotent. */
	@ApplicationModuleListener
	void on(CaseDecided event) {
		if (!TargetTypes.LIBRARY_RESOURCE.equals(event.targetType())) {
			return;
		}
		if (Set.of("HIDE", "REMOVE", "ESCALATE").contains(event.decision())) {
			return;
		}
		this.jdbc.sql("""
				update library_resources set moderation_hidden_at = null, moderation_provisional = false, updated_at = :now
				where id = :id and moderation_case_id = :c and moderation_provisional and moderation_hidden_at is not null""")
			.param("now", Timestamp.from(this.clock.instant()))
			.param("c", event.caseId())
			.param("id", event.targetId())
			.update();
	}

	@Override
	@Transactional(readOnly = true)
	public ReviewContent read(String type, UUID id) {
		List<Item> items = new ArrayList<>();
		this.visibility.raw(id).ifPresent((row) -> {
			List<String> parts = new ArrayList<>();
			parts.add(row.title());
			if (row.description() != null) {
				parts.add(row.description());
			}
			if (row.externalUrl() != null) {
				parts.add(row.externalUrl());
			}
			if (row.authorName() != null) {
				parts.add(row.authorName());
			}
			String status = row.deleted() ? "DELETED" : row.status();
			items.add(new Item("LIBRARY_RESOURCE", row.id(), row.createdBy(), "STAFF", String.join("\n\n", parts), status,
					(row.mediaId() != null) ? List.of(row.mediaId()) : List.of(), row.createdAt(), true));
		});
		return ReviewContent.text(items);
	}

}
