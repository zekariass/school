package com.nemaz.school.feed.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.feed.application.FeedModels.CommentStatus;
import com.nemaz.school.feed.application.FeedModels.TranslationView;
import com.nemaz.school.feed.application.FeedRows.PostRow;
import com.nemaz.school.translation.ContentTranslator;
import com.nemaz.school.translation.ContentTranslator.SourceType;
import com.nemaz.school.translation.ContentTranslator.Translation;
import com.nemaz.school.translation.ContentTranslator.TranslationJob;
import com.nemaz.school.translation.ItemTranslationView;
import com.nemaz.school.translation.TranslationArea;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * "See translation" for posts, comments and story captions (decision D5, proposed D76). Off by default
 * ({@code feed.translation.enabled}, per school); the provider, cache, masking, languages and limits are the
 * {@code translation} module's ({@link ContentTranslator}). This class only decides, with the feed's own read rule
 * ({@link FeedVisibility}), that the caller may read the item now:
 * <ul>
 * <li>only a <b>published</b> post or a live story the caller may see, and a visible comment (hidden ones for moderators);
 * never drafts, pending contributions, media, tags, ids or the caller's identity;</li>
 * <li>the names of the post's or story's tagged students are masked before the text leaves the platform. Children who are
 * not tagged cannot be recognized in free text: the school decides whether to enable the feature at all.</li>
 * </ul>
 */
@Service
public class TranslationService {

	private final JdbcClient jdbc;

	private final FeedAccess access;

	private final FeedVisibility visibility;

	private final PostViews views;

	private final StoryService stories;

	private final ContentTranslator translator;

	TranslationService(JdbcClient jdbc, FeedAccess access, FeedVisibility visibility, PostViews views, StoryService stories,
			ContentTranslator translator) {
		this.jdbc = jdbc;
		this.access = access;
		this.visibility = visibility;
		this.views = views;
		this.stories = stories;
		this.translator = translator;
	}

	public TranslationView translatePost(CurrentUser user, UUID schoolId, UUID postId, String target) {
		PostRow post = visiblePublished(user, schoolId, postId);
		return view(this.translator.translate(user, TranslationJob.of(TranslationArea.FEED, schoolId, SourceType.POST, postId,
				post.bodyLanguage(), "body", post.body(), taggedStudents(post.id()), target)));
	}

	public TranslationView translateComment(CurrentUser user, UUID schoolId, UUID postId, UUID commentId, String target) {
		PostRow post = visiblePublished(user, schoolId, postId);
		record Comment(String body, String language, String status) {

			@Override
			public String toString() {
				return "Comment[redacted]";
			}

		}
		Comment comment = this.jdbc.sql("select body, body_language_code, status from post_comments where id = :id and post_id = :post")
			.param("id", commentId)
			.param("post", postId)
			.query((rs, i) -> new Comment(rs.getString("body"), rs.getString("body_language_code"), rs.getString("status")))
			.optional()
			.orElseThrow(() -> ApiException.notFound("feed.comment_not_found"));
		boolean moderator = this.access.moderates(user, post);
		if (!CommentStatus.VISIBLE.name().equals(comment.status()) && !moderator) {
			throw ApiException.notFound("feed.comment_not_found");
		}
		return view(this.translator.translate(user, TranslationJob.of(TranslationArea.FEED, schoolId, SourceType.POST_COMMENT,
				commentId, comment.language(), "body", comment.body(), taggedStudents(post.id()), target)));
	}

	/** The caption of a live story the caller may see (the same predicate as the story lists; withheld stories excepted). */
	public ItemTranslationView translateStory(CurrentUser user, UUID schoolId, UUID storyId, String target) {
		this.access.requireSchool(user, schoolId);
		FeedRows.StoryRow story = this.stories.find(schoolId, storyId);
		if (!this.visibility.canSeeStory(user, storyId)) {
			throw ApiException.notFound("feed.story_not_found");
		}
		List<UUID> tagged = this.jdbc.sql("select student_id from story_student_tags where story_id = :s")
			.param("s", storyId)
			.query(UUID.class)
			.list();
		return ItemTranslationView.body(this.translator.translate(user, TranslationJob.of(TranslationArea.FEED, schoolId,
				SourceType.STORY, storyId, story.captionLanguage(), "caption", story.caption(), tagged, target)));
	}

	private PostRow visiblePublished(CurrentUser user, UUID schoolId, UUID postId) {
		this.access.requireSchool(user, schoolId);
		PostRow post = this.views.find(schoolId, postId);
		if (!post.published() || !this.visibility.canSeePost(user, postId)) {
			throw ApiException.notFound("feed.post_not_found");
		}
		return post;
	}

	private List<UUID> taggedStudents(UUID postId) {
		return this.jdbc.sql("select student_id from post_student_tags where post_id = :post")
			.param("post", postId)
			.query(UUID.class)
			.list();
	}

	private static TranslationView view(Translation t) {
		return new TranslationView(t.text(), t.sourceLanguage(), t.targetLanguage(), t.machineTranslated(), t.provider(),
				t.cached());
	}

}
