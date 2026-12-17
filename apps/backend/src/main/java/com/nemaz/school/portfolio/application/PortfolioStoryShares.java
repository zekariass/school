package com.nemaz.school.portfolio.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.academic.ClassMembershipChanged;
import com.nemaz.school.academic.ClassMembershipView.TeacherRole;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.feed.ClassStoryShares;
import com.nemaz.school.feed.ClassStoryShares.Share;
import com.nemaz.school.feed.ClassStoryShares.ShareRequest;
import com.nemaz.school.media.MediaKind;
import com.nemaz.school.portfolio.application.PortfolioModels.ItemRow;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioMediaView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStatus;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioStoryShareView;
import com.nemaz.school.portfolio.application.PortfolioModels.PortfolioVisibility;
import com.nemaz.school.tenancy.ConfigurationChanged;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Sharing an item to the class story (U-26, rule book P6). Who may, what is copied and when the post goes away are decided here;
 * the post, the copied photos and the feed's own consent gate belong to {@link ClassStoryShares}.
 *
 * <p>
 * <b>May share</b> ({@link #mayShare}): the school switch {@code portfolio.share_to_story.enabled} is on; the item is APPROVED, not
 * taken down by a moderation case, has a class, an <em>effective</em> visibility of CLASS or SCHOOL and at least one READY image;
 * its student is still an ACTIVE student of the class and is presented ({@link PortfolioAudience#presentedAuthor}); it is not shared
 * already; and the caller is a reviewer of the item <em>and</em> teaches the class as LEAD or CO_TEACHER or manages it (a subject
 * teacher, an assistant and an oversight holder who is none of these cannot) <em>and</em> may post to the class's feed (feed rule).
 *
 * <p>
 * <b>What is shared</b>: the item's title as the post's text and its images (feed-owned copies); never the description, reflection,
 * written text, review notes, comments, documents or the tagged children's names. The children shown are the student and the
 * item's tagged children: the feed's consent gate needs MEDIA_PUBLICATION GRANTED for all of them, or, with nobody tagged but the
 * student, the sharer's own confirmation that nobody without consent appears (stored and audited on the post).
 *
 * <p>
 * <b>Withdrawn</b> (the post is deleted and its copies discarded, {@link #withdraw}): the item is archived, deleted or erased, taken
 * down by a moderation case, the school's audience cap falls below CLASS, or the student leaves the class or the school. Withdrawal
 * from the item's own actions is part of the same transaction; the cap and the roster arrive as events and apply within moments. A
 * withdrawal of consent needs no event: the post is read with the live consent test of the feed.
 */
@Component
public class PortfolioStoryShares {

	private static final Logger log = LoggerFactory.getLogger(PortfolioStoryShares.class);

	static final String SOURCE = ClassStoryShares.PORTFOLIO_ITEM;

	private final ClassStoryShares feed;

	private final PortfolioAccess access;

	private final PortfolioAudience audience;

	private final PortfolioConsent consent;

	private final PortfolioMedia media;

	private final PortfolioSettings settings;

	private final JdbcClient jdbc;

	private final AuditLog audit;

	PortfolioStoryShares(ClassStoryShares feed, PortfolioAccess access, PortfolioAudience audience, PortfolioConsent consent,
			PortfolioMedia media, PortfolioSettings settings, JdbcClient jdbc, AuditLog audit) {
		this.feed = feed;
		this.access = access;
		this.audience = audience;
		this.consent = consent;
		this.media = media;
		this.settings = settings;
		this.jdbc = jdbc;
		this.audit = audit;
	}

	// --- the share -------------------------------------------------------------------------------------

	/**
	 * The share, for a reviewer of the item (the caller checked that; 404 and 403 are the caller's). Runs the checks above in the
	 * order that tells the sharer the most useful true thing, then the portfolio consent gate (the answers clients already parse),
	 * then hands the post to the feed.
	 */
	@Transactional
	public PortfolioStoryShareView share(CurrentUser user, ItemRow item, boolean confirmNoUnconsentedStudents) {
		if (!this.settings.shareToStory(item.schoolId())) {
			throw ApiException.forbidden("portfolio.share_disabled");
		}
		if (!speaksForClass(user, item)) {
			throw ApiException.forbidden("portfolio.share_not_allowed");
		}
		PortfolioVisibility effective = this.settings.effective(item.visibility(), item.schoolId());
		if (!stillShareable(item, effective) || !placed(item)) {
			throw ApiException.conflict("portfolio.share_not_eligible");
		}
		List<UUID> images = images(item.id());
		if (images.isEmpty()) {
			throw ApiException.conflict("portfolio.share_no_images");
		}
		if (!this.feed.sharesOf(SOURCE, List.of(item.id())).isEmpty()) {
			throw ApiException.conflict("portfolio.already_shared");
		}
		Set<UUID> shown = new LinkedHashSet<>();
		shown.add(item.studentId());
		shown.addAll(this.consent.tagsOf(List.of(item.id())).getOrDefault(item.id(), Set.of()));
		// the portfolio gate speaks the codes the clients already handle; the sharer's confirmation is the one that counts, not the author's
		boolean disclose = this.access.classes().canViewRoster(user, item.classId());
		this.consent.check(item.schoolId(), item.studentId(), item.showsOthers(), effective, true,
				shown.stream().filter((id) -> !id.equals(item.studentId())).toList(), confirmNoUnconsentedStudents, disclose);
		Share share = this.feed.share(user, new ShareRequest(SOURCE, item.id(), item.schoolId(), item.classId(), item.title(), images,
				new ArrayList<>(shown), confirmNoUnconsentedStudents));
		this.audit.record(AuditEntry.of("portfolio.item.share_to_story", AuditOutcome.SUCCESS)
			.target("portfolio_item", item.id())
			.school(item.schoolId())
			.metadata("postId", share.postId().toString())
			.metadata("classId", item.classId().toString())
			.metadata("media", images.size())
			.metadata("tagged", shown.size() - 1)
			.metadata("confirmed", confirmNoUnconsentedStudents));
		return new PortfolioStoryShareView(share.postId(), share.classId(), share.sharedAt());
	}

	/**
	 * The item's own conditions that never change by who asks, used by the capability as well as by {@link #share}: the item is
	 * APPROVED, not taken down, in a class and at least CLASS wide.
	 */
	static boolean stillShareable(ItemRow item, PortfolioVisibility effective) {
		return item.status() == PortfolioStatus.APPROVED && !item.hidden() && item.classId() != null
				&& effective.rank() >= PortfolioVisibility.CLASS.rank();
	}

	/**
	 * Whether the caller is, for this item's class, a LEAD or CO_TEACHER or a manager (a subject teacher or an assistant reviews
	 * but does not speak for the class), and may post to the class's feed. The feed repeats its own check when it posts.
	 */
	boolean speaksForClass(CurrentUser user, ItemRow item) {
		if (item.classId() == null) {
			return false;
		}
		Optional<TeacherRole> role = this.access.teacherRole(user, item.classId());
		boolean leads = role.filter((r) -> r == TeacherRole.LEAD || r == TeacherRole.CO_TEACHER).isPresent();
		return (leads || this.access.classes().canManage(user, item.classId())) && this.feed.mayPost(user, item.schoolId(), item.classId());
	}

	/** The student is an ACTIVE member of the item's class and may still be presented to it (rule book P4.9). */
	boolean placed(ItemRow item) {
		SqlFragment presented = this.audience.presentedAuthor(List.of(item.schoolId()), "i");
		return this.jdbc.sql("select exists (select 1 from portfolio_items i where i.id = :id and " + presented.sql()
				+ " and exists (select 1 from class_students cs where cs.class_id = i.class_id and cs.student_id = i.student_id and cs.status = 'ACTIVE'))")
			.param("id", item.id())
			.params(presented.params())
			.query(Boolean.class)
			.single();
	}

	/** The READY images of the item, in order (documents and scans that are PDFs are never shared). */
	List<UUID> images(UUID itemId) {
		return this.media.viewsOf(List.of(itemId))
			.getOrDefault(itemId, List.of())
			.stream()
			.filter((m) -> m.kind() == MediaKind.IMAGE)
			.map(PortfolioMediaView::mediaId)
			.toList();
	}

	/** The live shares of the items, by item id (for the views). */
	Map<UUID, Share> sharesOf(Collection<UUID> itemIds) {
		return this.feed.sharesOf(SOURCE, itemIds);
	}

	/**
	 * The {@code canShareToStory} capability of an item, from what the view already knows: it is the endpoint's own predicate (the
	 * same helpers), so the button and the answer cannot disagree except in a race. {@code classMayPost} caches the feed answer per class.
	 */
	boolean canShare(CurrentUser user, ItemRow item, PortfolioVisibility effective, boolean reviewer, boolean hasImage, boolean shared,
			Map<UUID, Boolean> sharerOfClass) {
		if (!reviewer || shared || !hasImage || !stillShareable(item, effective) || !this.settings.shareToStory(item.schoolId())) {
			return false;
		}
		return sharerOfClass.computeIfAbsent(item.classId(), (c) -> speaksForClass(user, item)) && placed(item);
	}

	// --- withdrawal ------------------------------------------------------------------------------------

	/** Takes the item's post down (deleted with its copies) in the caller's transaction. Idempotent; a no-op for an item never shared. */
	@Transactional
	public int withdraw(UUID itemId, String reason) {
		int n = this.feed.withdraw(SOURCE, List.of(itemId), reason);
		if (n > 0) {
			this.audit.record(AuditEntry.of("portfolio.item.story_withdrawn", AuditOutcome.SUCCESS)
				.target("portfolio_item", itemId)
				.metadata("reason", reason));
		}
		return n;
	}

	/** The school's audience cap (at any scope) changed: re-check every live share. */
	@ApplicationModuleListener
	void on(ConfigurationChanged event) {
		if (ConfigurationChanged.SETTING.equals(event.kind()) && PortfolioSettings.MAX_VISIBILITY.equals(event.key())) {
			sweep(null, null, "AUDIENCE_NARROWED");
		}
	}

	/** A student left a class (moved, withdrawn, removed): their work is no longer presented to it. */
	@ApplicationModuleListener
	void on(ClassMembershipChanged event) {
		if (event.memberType() == ClassMembershipChanged.MemberType.STUDENT && event.change() == ClassMembershipChanged.Change.LEFT) {
			sweep(event.classId(), event.memberId(), "STUDENT_LEFT_CLASS");
		}
	}

	/**
	 * Re-checks the live shares (of one class and student when given): a share whose item is no longer {@link #stillShareable} at its
	 * current effective visibility, or whose student is no longer placed in the class, is withdrawn. Idempotent.
	 */
	@Transactional
	void sweep(UUID classId, UUID studentId, String reason) {
		Map<UUID, Share> live = new HashMap<>();
		this.feed.liveShares(SOURCE).stream().filter((s) -> classId == null || classId.equals(s.classId())).forEach((s) -> live.put(s.sourceId(), s));
		for (Share share : live.values()) {
			ItemRow item = this.audience.raw(share.sourceId()).orElse(null);
			if (item != null && studentId != null && !studentId.equals(item.studentId())) {
				continue;
			}
			boolean ok = item != null && stillShareable(item, this.settings.effective(item.visibility(), item.schoolId())) && placed(item);
			if (!ok) {
				log.debug("Withdrawing a shared portfolio story: {}", reason);
				withdraw(share.sourceId(), (item == null) ? "ITEM_GONE" : reason);
			}
		}
	}

}
