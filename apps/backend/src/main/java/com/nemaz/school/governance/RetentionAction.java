package com.nemaz.school.governance;

/** What a retention purge does to expired data of a category. */
public enum RetentionAction {

	/** The rows go. */
	DELETE,

	/** The rows stay (counts and history remain) but every personal value in them is removed. */
	ANONYMIZE

}
