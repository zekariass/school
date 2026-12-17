package com.nemaz.school.moderation;

import java.util.List;

/** What can be reported (Database_Design §4.17). Later milestones register the owners of the types they add. */
public final class TargetTypes {

	public static final String POST = "POST";

	public static final String POST_COMMENT = "POST_COMMENT";

	public static final String STORY = "STORY";

	public static final String MESSAGE = "MESSAGE";

	public static final String USER = "USER";

	public static final String PORTFOLIO_ITEM = "PORTFOLIO_ITEM";

	public static final String ANNOUNCEMENT = "ANNOUNCEMENT";

	public static final String TUTOR_PROFILE = "TUTOR_PROFILE";

	public static final String LIBRARY_RESOURCE = "LIBRARY_RESOURCE";

	public static final String MEDIA = "MEDIA";

	/** A paid individual online lesson (M46b); a platform-scope target. */
	public static final String TUTORING_LESSON = "TUTORING_LESSON";

	/** One session of a weekly time of a group class (M47b); a platform-scope target. */
	public static final String TUTORING_GROUP_SESSION = "TUTORING_GROUP_SESSION";

	/** A published review of a tutor from the adult who paid for a completed lesson or class (M50); a platform-scope target. */
	public static final String TUTOR_REVIEW = "TUTOR_REVIEW";

	public static final List<String> ALL = List.of(POST, POST_COMMENT, STORY, MESSAGE, USER, PORTFOLIO_ITEM, ANNOUNCEMENT,
			TUTOR_PROFILE, LIBRARY_RESOURCE, MEDIA, TUTORING_LESSON, TUTORING_GROUP_SESSION, TUTOR_REVIEW);

	private TargetTypes() {
	}

}
