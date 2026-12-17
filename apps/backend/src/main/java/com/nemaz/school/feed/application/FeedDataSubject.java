package com.nemaz.school.feed.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * The feed's data-subject hook (M21b; U-27). The module holds posts and stories of a class or the school, the contributions of
 * guardians and students, comments, reactions, views and the tags of children in posts and stories, with the photos behind them
 * (owned by the post: R-30) and cached translations of the texts.
 * <ul>
 * <li><b>Export</b>, the person's own data only: the posts and stories they wrote (text, kind, status, times, how many photos), the
 * comments they wrote, the reactions they gave, what they viewed (ids and times), and, for a child, the posts and stories they
 * are tagged in (id, school, class and time only: never the text, the photos or the other children tagged). Never another
 * person's comment on their post, the names of other tagged children, or "seen by" lists.</li>
 * <li><b>Erasure:</b> posts a guardian or a student wrote (contributions), and a staff member's posts that were never published,
 * are deleted with their comments, reactions, views, tags and photos (the files are discarded through the media module);
 * comments the person wrote are deleted (a comment that other people replied to keeps a blank "removed" tombstone so the thread
 * stays readable); their reactions and views are deleted; the stories they wrote are emptied (text and photo removed, the row stays
 * as an expired story); a child's tags are removed from every post and story. <b>Content a moderation case holds is only taken
 * out of every read and kept as evidence</b> ({@link RetainedReason#MODERATION_EVIDENCE}, U-27); <b>a staff member's published
 * posts stay</b> as the school's communication with an author id whose account is anonymized
 * ({@link RetainedReason#LEGAL_RECORD}). Photos of a child inside a post someone else wrote cannot be found by the system once
 * the tag is gone: the school removes such a post itself (Not done, as-built M21b). A school under a legal hold keeps its rows.
 * Idempotent.</li>
 * </ul>
 */
@Component
class FeedDataSubject implements PersonalDataHook {

	private static final int EXPORT_LIMIT = 5000;

	private final JdbcClient jdbc;

	private final FeedMedia media;

	private final Clock clock;

	FeedDataSubject(JdbcClient jdbc, FeedMedia media, Clock clock) {
		this.jdbc = jdbc;
		this.media = media;
		this.clock = clock;
	}

	@Override
	public String module() {
		return "feed";
	}

	@Override
	public ExportSection export(DataSubject subject) {
		UUID u = subject.userId();
		Map<String, Object> data = new LinkedHashMap<>();
		ExportRows.putIfAny(data, "postsWritten", ExportRows.list(this.jdbc, """
				select p.id, p.school_id, p.class_id, p.post_type, p.is_contribution, p.body, p.status, p.published_at, p.created_at,
				       (select count(*) from post_media m where m.post_id = p.id) as photos
				from posts p where p.author_id = :u and p.deleted_at is null order by p.created_at, p.id""", "u", u));
		ExportRows.putIfAny(data, "storiesWritten", ExportRows.list(this.jdbc, """
				select id, school_id, class_id, caption, status, published_at, expires_at from stories
				where author_id = :u and deleted_at is null order by published_at, id""", "u", u));
		ExportRows.putIfAny(data, "commentsWritten", ExportRows.list(this.jdbc, """
				select id, post_id, school_id, body, status, created_at from post_comments
				where author_id = :u and status <> 'DELETED' order by created_at, id""", "u", u));
		ExportRows.putIfAny(data, "reactionsGiven", ExportRows.list(this.jdbc, """
				select post_id, reaction, created_at from post_reactions where user_id = :u order by created_at limit\s""" + EXPORT_LIMIT,
				"u", u));
		ExportRows.putIfAny(data, "postsViewed", ExportRows.list(this.jdbc, """
				select post_id, viewed_at from post_views where user_id = :u order by viewed_at limit\s""" + EXPORT_LIMIT, "u", u));
		ExportRows.putIfAny(data, "storiesViewed", ExportRows.list(this.jdbc, """
				select story_id, viewed_at from story_views where user_id = :u order by viewed_at limit\s""" + EXPORT_LIMIT, "u", u));
		ExportRows.putIfAny(data, "postsYouAreTaggedIn", ExportRows.list(this.jdbc, """
				select p.id, p.school_id, p.class_id, p.published_at from post_student_tags t join posts p on p.id = t.post_id
				where t.student_id = :u and p.status = 'PUBLISHED' and p.deleted_at is null order by p.published_at, p.id""", "u", u));
		ExportRows.putIfAny(data, "storiesYouAreTaggedIn", ExportRows.list(this.jdbc, """
				select s.id, s.school_id, s.class_id, s.published_at from story_student_tags t join stories s on s.id = t.story_id
				where t.student_id = :u and s.deleted_at is null order by s.published_at, s.id""", "u", u));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		UUID u = context.subjectUserId();
		UUID[] held = context.heldSchools().toArray(UUID[]::new);
		Set<RetainedReason> kept = EnumSet.noneOf(RetainedReason.class);
		Timestamp now = Timestamp.from(this.clock.instant());
		boolean any = false;

		// posts: contributions of guardians and students, and drafts of staff that never went out: gone with everything on them
		List<UUID> posts = this.jdbc.sql("""
				select id from posts where author_id = :u and moderation_case_id is null and not (school_id = any(:held))
				  and (author_role in ('GUARDIAN', 'STUDENT') or status in ('DRAFT', 'PENDING_APPROVAL', 'SCHEDULED', 'REJECTED'))
				order by id""")
			.param("u", u)
			.param("held", held)
			.query(UUID.class)
			.list();
		for (UUID post : posts) {
			List<UUID> files = this.media.mediaIdsOfPost(post);
			this.jdbc.sql("""
					delete from content_translations where (source_type = 'POST' and source_id = :p)
					   or (source_type = 'POST_COMMENT' and source_id in (select id from post_comments where post_id = :p))""")
				.param("p", post)
				.update();
			this.jdbc.sql("delete from posts where id = :p").param("p", post).update();
			this.media.discard(files);
			any = true;
		}
		// the person's posts that a moderation case holds: out of every read, kept as evidence
		any |= this.jdbc.sql("""
				update posts set deleted_at = coalesce(deleted_at, :now), deleted_by = coalesce(deleted_by, :by), is_pinned = false,
				       pinned_at = null, scheduled_for = null, updated_at = :now, version = version + 1
				where author_id = :u and moderation_case_id is not null and deleted_at is null and not (school_id = any(:held))""")
			.param("u", u)
			.param("now", now)
			.param("by", context.requestedBy())
			.param("held", held)
			.update() > 0;

		// comments: deleted, or blanked when somebody replied; a held one is taken out of every read
		this.jdbc.sql("""
				delete from content_translations where source_type = 'POST_COMMENT' and source_id in (
				  select id from post_comments where author_id = :u and moderation_case_id is null and not (school_id = any(:held)))""")
			.param("u", u)
			.param("held", held)
			.update();
		any |= this.jdbc.sql("""
				delete from post_comments c where c.author_id = :u and c.moderation_case_id is null and not (c.school_id = any(:held))
				  and not exists (select 1 from post_comments r where r.parent_comment_id = c.id)""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update post_comments set body = '—', status = 'DELETED', body_language_code = null, edited_at = null
				where author_id = :u and moderation_case_id is null and not (school_id = any(:held))
				  and (body <> '—' or status <> 'DELETED')""")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("""
				update post_comments set status = 'DELETED'
				where author_id = :u and moderation_case_id is not null and status <> 'DELETED' and not (school_id = any(:held))""")
			.param("u", u)
			.param("held", held)
			.update() > 0;

		any |= this.jdbc.sql("delete from post_reactions r using posts p where p.id = r.post_id and r.user_id = :u and not (p.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from post_views v using posts p where p.id = v.post_id and v.user_id = :u and not (p.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from story_views v using stories s where s.id = v.story_id and v.user_id = :u and not (s.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;

		// stories: text and photo go (the story then looks like an expired one), unless a case holds them
		record Story(UUID id, UUID mediaId) {
		}
		List<Story> stories = this.jdbc.sql("""
				select id, media_id from stories where author_id = :u and moderation_case_id is null and not (school_id = any(:held))
				  and (caption is not null or media_id is not null or status <> 'DELETED') order by id""")
			.param("u", u)
			.param("held", held)
			.query((rs, i) -> new Story(rs.getObject("id", UUID.class), rs.getObject("media_id", UUID.class)))
			.list();
		for (Story story : stories) {
			this.jdbc.sql("delete from content_translations where source_type = 'STORY' and source_id = :s").param("s", story.id()).update();
			this.jdbc.sql("delete from story_student_tags where story_id = :s").param("s", story.id()).update();
			this.jdbc.sql("""
					update stories set status = 'DELETED', media_id = null, caption = null, caption_language_code = null,
					       deleted_at = coalesce(deleted_at, :now), updated_at = :now, version = version + 1
					where id = :s""")
				.param("s", story.id())
				.param("now", now)
				.update();
			if (story.mediaId() != null) {
				this.media.discard(List.of(story.mediaId()));
			}
			any = true;
		}
		any |= this.jdbc.sql("""
				update stories set deleted_at = coalesce(deleted_at, :now), updated_at = :now, version = version + 1
				where author_id = :u and moderation_case_id is not null and deleted_at is null and not (school_id = any(:held))""")
			.param("u", u)
			.param("now", now)
			.param("held", held)
			.update() > 0;

		// a child's tags
		any |= this.jdbc.sql("delete from post_student_tags t using posts p where p.id = t.post_id and t.student_id = :u and not (p.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;
		any |= this.jdbc.sql("delete from story_student_tags t using stories s where s.id = t.story_id and t.student_id = :u and not (s.school_id = any(:held))")
			.param("u", u)
			.param("held", held)
			.update() > 0;

		if (this.jdbc.sql("""
				select exists (select 1 from posts where author_id = :u and moderation_case_id is not null)
				    or exists (select 1 from post_comments where author_id = :u and moderation_case_id is not null)
				    or exists (select 1 from stories where author_id = :u and moderation_case_id is not null)""")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.MODERATION_EVIDENCE);
		}
		if (this.jdbc.sql("select exists (select 1 from posts where author_id = :u and moderation_case_id is null and deleted_at is null)")
			.param("u", u)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_RECORD);
		}
		if (held.length > 0 && this.jdbc.sql("""
				select exists (select 1 from posts where author_id = :u and school_id = any(:held))
				    or exists (select 1 from post_comments where author_id = :u and school_id = any(:held))
				    or exists (select 1 from stories where author_id = :u and school_id = any(:held))
				    or exists (select 1 from post_student_tags t join posts p on p.id = t.post_id where t.student_id = :u and p.school_id = any(:held))""")
			.param("u", u)
			.param("held", held)
			.query(Boolean.class)
			.single()) {
			kept.add(RetainedReason.LEGAL_HOLD);
		}
		if (!any && !kept.isEmpty()) {
			return ErasureResult.retained(kept);
		}
		return ErasureResult.of(any, kept);
	}

}
