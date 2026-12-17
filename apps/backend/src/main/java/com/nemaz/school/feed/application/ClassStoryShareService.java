package com.nemaz.school.feed.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.nemaz.school.academic.ClassAccess.ClassRef;
import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.tx.AdvisoryLocks;
import com.nemaz.school.feed.ClassStoryShares;
import com.nemaz.school.feed.application.FeedModels.FeedMediaRef;
import com.nemaz.school.feed.application.FeedModels.FeedScope;
import com.nemaz.school.feed.application.FeedModels.PostType;
import com.nemaz.school.feed.application.FeedModels.PublishMode;
import com.nemaz.school.feed.application.FeedRows.PostRow;
import com.nemaz.school.feed.application.PostService.PostCommand;
import com.nemaz.school.media.MediaContext;
import com.nemaz.school.media.MediaPurpose;
import com.nemaz.school.media.MediaService;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * {@link ClassStoryShares}: a post made on behalf of another module's content (U-26). The rules, in the order they run:
 * <ol>
 * <li>the feed is on, the class is in the school and not archived, and the sharer posts to the class (the same
 * {@code FeedAccess.canPostToClass} as for any class post);</li>
 * <li>one live post per source (an advisory lock, then the unique index {@code uq_posts_shared_from} as the last word);</li>
 * <li>the consent gate ({@code ConsentWithholding.check}) <em>before</em> any file is copied: every given child needs
 * MEDIA_PUBLICATION consent GRANTED; with no child at all the sharer must have confirmed;</li>
 * <li>feed-owned copies of the photos ({@code MediaService.copyImage}, purpose POST, the class's context, owned by the
 * sharer), the post as ACHIEVEMENT with the children tagged, then the ordinary publish (the gate runs again there, the
 * confirmation is stored and audited, families are notified through {@code PostPublished}).</li>
 * </ol>
 * After that the post is read like every other post: the visibility predicate decides who sees it and
 * {@code ConsentWithholding.withheldPosts} hides its photos the moment any tagged child's consent is no longer GRANTED.
 * Withdrawal deletes the post and discards the copies.
 */
@Service
class ClassStoryShareService implements ClassStoryShares {

	private final JdbcClient jdbc;

	private final FeedAccess access;

	private final PostService posts;

	private final PostViews views;

	private final FeedMedia feedMedia;

	private final ConsentWithholding consent;

	private final MediaService media;

	private final AuditLog audit;

	private final Clock clock;

	ClassStoryShareService(JdbcClient jdbc, FeedAccess access, PostService posts, PostViews views, FeedMedia feedMedia,
			ConsentWithholding consent, MediaService media, AuditLog audit, Clock clock) {
		this.jdbc = jdbc;
		this.access = access;
		this.posts = posts;
		this.views = views;
		this.feedMedia = feedMedia;
		this.consent = consent;
		this.media = media;
		this.audit = audit;
		this.clock = clock;
	}

	@Override
	@Transactional(readOnly = true)
	public boolean mayPost(CurrentUser user, UUID schoolId, UUID classId) {
		ClassRef ref = this.access.classes().find(classId).filter((c) -> c.schoolId().equals(schoolId)).orElse(null);
		return ref != null && !ref.archived() && this.access.featureEnabled(schoolId) && this.access.classes().canView(user, classId)
				&& this.access.canPostToClass(user, ref);
	}

	@Override
	@Transactional
	public Share share(CurrentUser sharer, ShareRequest request) {
		if (!PORTFOLIO_ITEM.equals(request.sourceType())) {
			throw new IllegalArgumentException("Unknown share source");
		}
		this.access.requireFeature(request.schoolId());
		ClassRef ref = this.access.classes().find(request.classId()).filter((c) -> c.schoolId().equals(request.schoolId()))
			.orElseThrow(() -> ApiException.notFound("class.not_found"));
		if (!this.access.canPostToClass(sharer, ref)) {
			throw ApiException.forbidden("feed.access_denied");
		}
		if (ref.archived()) {
			throw ApiException.conflict("class.archived");
		}
		if (request.mediaIds().isEmpty()) {
			throw ApiException.badRequest("feed.post_empty");
		}
		FeedMedia.validate(request.mediaIds().stream().map((id) -> new FeedMediaRef(id, null)).toList());
		AdvisoryLocks.acquire(this.jdbc, "feed.share:" + request.sourceType() + ":" + request.sourceId());
		if (!sharesOf(request.sourceType(), List.of(request.sourceId())).isEmpty()) {
			throw ApiException.conflict("feed.already_shared");
		}
		// the gate first: nothing is copied for a share that will be refused (the sharer sees the class roster, so names are disclosed)
		this.consent.check(request.schoolId(), request.studentIds(), true, request.confirmedNoUnconsentedStudents(),
				this.access.classes().canViewRoster(sharer, request.classId()));
		MediaContext context = MediaContext.schoolClass(request.classId());
		List<FeedMediaRef> copies = new ArrayList<>();
		for (UUID source : request.mediaIds()) {
			copies.add(new FeedMediaRef(this.media.copyImage(source, MediaPurpose.POST, context, sharer.userId()), null));
		}
		PostCommand command = new PostCommand(request.caption(), null, PostType.ACHIEVEMENT, copies, request.studentIds(), null,
				PublishMode.DRAFT, null, request.confirmedNoUnconsentedStudents());
		UUID postId = this.posts.insert(sharer, FeedScope.CLASS, request.schoolId(), request.classId(),
				this.access.classAuthorRole(sharer, request.classId()), false, command);
		this.jdbc.sql("update posts set shared_from_type = :t, shared_from_id = :s where id = :id")
			.param("t", request.sourceType())
			.param("s", request.sourceId())
			.param("id", postId)
			.update();
		PostRow row = this.views.lock(request.schoolId(), postId);
		this.posts.publishRow(sharer, row, request.confirmedNoUnconsentedStudents());
		this.audit.record(AuditEntry.of("feed.post.share", AuditOutcome.SUCCESS)
			.target("post", postId)
			.school(request.schoolId())
			.metadata("sourceType", request.sourceType())
			.metadata("sourceId", request.sourceId().toString())
			.metadata("classId", request.classId().toString())
			.metadata("media", copies.size())
			.metadata("tagged", request.studentIds().size()));
		return sharesOf(request.sourceType(), List.of(request.sourceId())).get(request.sourceId());
	}

	@Override
	@Transactional(readOnly = true)
	public Map<UUID, Share> sharesOf(String sourceType, Collection<UUID> sourceIds) {
		Map<UUID, Share> result = new LinkedHashMap<>();
		if (sourceIds.isEmpty()) {
			return result;
		}
		this.jdbc.sql("""
				select shared_from_type, shared_from_id, school_id, class_id, id, author_id, created_at from posts
				where shared_from_type = :type and shared_from_id in (:ids) and deleted_at is null""")
			.param("type", sourceType)
			.param("ids", sourceIds)
			.query(ClassStoryShareService::mapShare)
			.list()
			.forEach((s) -> result.put(s.sourceId(), s));
		return result;
	}

	@Override
	@Transactional(readOnly = true)
	public List<Share> liveShares(String sourceType) {
		return this.jdbc.sql("""
				select shared_from_type, shared_from_id, school_id, class_id, id, author_id, created_at from posts
				where shared_from_type = :type and deleted_at is null order by created_at, id""")
			.param("type", sourceType)
			.query(ClassStoryShareService::mapShare)
			.list();
	}

	private static Share mapShare(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
		return new Share(rs.getString("shared_from_type"), Rows.uuid(rs, "shared_from_id"), Rows.uuid(rs, "school_id"),
				Rows.uuid(rs, "class_id"), Rows.uuid(rs, "id"), Rows.uuid(rs, "author_id"), Rows.instant(rs, "created_at"));
	}

	@Override
	@Transactional
	public int withdraw(String sourceType, Collection<UUID> sourceIds, String reason) {
		int withdrawn = 0;
		for (Share share : sharesOf(sourceType, sourceIds).values()) {
			// lock the post, then check again: a concurrent delete or withdrawal has already done it
			PostRow row = this.jdbc.sql("select " + FeedRows.POST_COLUMNS + " from posts p where p.id = :id and p.deleted_at is null for update")
				.param("id", share.postId())
				.query(FeedRows::post)
				.optional()
				.orElse(null);
			if (row == null) {
				continue;
			}
			// content under a moderation case keeps its files (evidence hold), exactly like a delete by the author
			boolean held = this.jdbc.sql("select moderation_case_id is not null from posts where id = :id")
				.param("id", row.id())
				.query(Boolean.class)
				.single();
			List<UUID> mediaIds = held ? List.of() : this.feedMedia.mediaIdsOfPost(row.id());
			this.jdbc.sql("""
					update posts set deleted_at = :now, deleted_by = null, is_pinned = false, pinned_at = null, scheduled_for = null,
					       updated_at = :now, version = version + 1
					where id = :id""")
				.param("now", Timestamp.from(this.clock.instant()))
				.param("id", row.id())
				.update();
			this.feedMedia.discard(mediaIds);
			this.audit.record(AuditEntry.of("feed.post.withdraw", AuditOutcome.SUCCESS)
				.target("post", row.id())
				.school(row.schoolId())
				.metadata("sourceType", sourceType)
				.metadata("sourceId", share.sourceId().toString())
				.metadata("reason", reason)
				.metadata("media", mediaIds.size()));
			withdrawn++;
		}
		return withdrawn;
	}

}
