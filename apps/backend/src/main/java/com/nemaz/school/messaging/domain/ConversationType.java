package com.nemaz.school.messaging.domain;

public enum ConversationType {

	DIRECT, GROUP, CLASS, SCHOOL,

	/** A verified adult and a tutor (Messaging_Rules R14): no school, two people, never a child; served only by the tutor inquiry API. */
	TUTOR_INQUIRY

}
