package com.nemaz.school.governance;

import java.util.Set;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.common.id.Ids;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * M21b hooks of feed, communications, calendar and the school conversations of messaging: only the person's own words, rows and
 * answers are exported, never another person's; erasure deletes a guardian's or a student's contributions, blanks what others
 * replied to, keeps what a moderation case holds, a staff member's published posts and an adult's words in a safeguarded
 * conversation, and leaves a held school alone.
 */
@IntegrationTest
class FeedCommunicationsHooksTest extends HookTestSupport {

	private record World(UUID school, UUID classId, UUID teacher, UUID guardian, UUID abel, UUID bethlehem, UUID teacherPost, UUID guardianPost,
			UUID heldPost) {
	}

	private UUID post(UUID school, UUID classId, UUID author, String role, String body, String status, UUID caseId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into posts (id, scope_type, school_id, class_id, author_id, author_role, body, status, published_at, moderation_case_id)
				values (?, 'CLASS', ?, ?, ?, ?, ?, ?, case when ? = 'PUBLISHED' then now() end, ?)""", id, school, classId, author, role, body, status,
				status, caseId);
		return id;
	}

	private UUID comment(UUID post, UUID school, UUID author, String role, String body, UUID parent) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into post_comments (id, post_id, school_id, author_id, author_role, body, parent_comment_id) values (?, ?, ?, ?, ?, ?, ?)",
				id, post, school, author, role, body, parent);
		return id;
	}

	private World world(String label) {
		UUID school = this.personas.newSchool(label);
		UUID classId = this.personas.newClass(school, "1A");
		UUID teacher = this.personas.newTeacher(school, label + "-teacher");
		this.personas.addTeacherToClass(school, classId, teacher, "LEAD", null);
		UUID abel = this.personas.newStudent(school, "Abel");
		UUID bethlehem = this.personas.newStudent(school, "Bethlehem");
		this.personas.addStudentToClass(school, classId, abel);
		this.personas.addStudentToClass(school, classId, bethlehem);
		UUID guardian = this.personas.newUser(label + "-guardian").userId();
		this.personas.linkGuardian(abel, guardian, "ACTIVE", false);
		UUID teacherPost = post(school, classId, teacher, "TEACHER", "Class trip to the museum", "PUBLISHED", null);
		this.jdbc.update("insert into post_student_tags (post_id, student_id) values (?, ?), (?, ?)", teacherPost, abel, teacherPost, bethlehem);
		UUID guardianPost = post(school, classId, guardian, "GUARDIAN", "Photos of our picnic", "PUBLISHED", null);
		UUID heldPost = post(school, classId, guardian, "GUARDIAN", "A reported contribution", "PUBLISHED", Ids.newId());
		post(school, classId, teacher, "TEACHER", "Unfinished draft", "DRAFT", null);
		this.jdbc.update("insert into post_reactions (post_id, user_id, reaction) values (?, ?, 'LIKE')", teacherPost, guardian);
		this.jdbc.update("insert into post_views (post_id, user_id) values (?, ?)", teacherPost, guardian);
		return new World(school, classId, teacher, guardian, abel, bethlehem, teacherPost, guardianPost, heldPost);
	}

	@Test
	void feedExportsOnlyTheOwnWordsAndErasureDeletesContributionsAndKeepsStaffPostsAndEvidence() {
		World w = world("m21b-feed");
		UUID guardianComment = comment(w.teacherPost(), w.school(), w.guardian(), "GUARDIAN", "Lovely trip!", null);
		UUID abelComment = comment(w.teacherPost(), w.school(), w.abel(), "STUDENT", "I liked the dinosaurs", null);
		comment(w.teacherPost(), w.school(), w.bethlehem(), "STUDENT", "Me too", abelComment);
		UUID story = Ids.newId();
		this.jdbc.update("""
				insert into stories (id, scope_type, school_id, class_id, author_id, author_role, caption, status, published_at, expires_at)
				values (?, 'CLASS', ?, ?, ?, 'TEACHER', 'Story of the day', 'PUBLISHED', now(), now() + interval '1 day')""", story, w.school(),
				w.classId(), w.teacher());
		this.jdbc.update("insert into story_student_tags (story_id, student_id) values (?, ?)", story, w.abel());

		String guardian = exportJson("feed", w.guardian());
		assertThat(guardian).contains("Photos of our picnic", "Lovely trip!", "LIKE").doesNotContain("Class trip to the museum", "I liked the dinosaurs",
				w.abel().toString(), "Unfinished draft");
		String child = exportJson("feed", w.abel());
		assertThat(child).contains("I liked the dinosaurs", w.teacherPost().toString()).doesNotContain("Class trip to the museum", "Me too", "Lovely trip!",
				w.bethlehem().toString(), "Story of the day");

		// the guardian: contributions gone with their photos' rows, the held one only taken out of every read, the comment deleted
		ErasureResult result = erase("feed", w.guardian());
		assertThat(result.retained()).containsExactlyInAnyOrder(RetainedReason.MODERATION_EVIDENCE);
		assertThat(count("select count(*) from posts where id = ?", w.guardianPost())).isZero();
		assertThat(this.jdbc.queryForMap("select body, deleted_at is not null as gone from posts where id = ?", w.heldPost()))
			.containsEntry("body", "A reported contribution")
			.containsEntry("gone", true);
		assertThat(count("select count(*) from post_comments where id = ?", guardianComment)).isZero();
		assertThat(count("select count(*) from post_reactions where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from post_views where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from posts where id = ? and deleted_at is null", w.teacherPost())).isEqualTo(1);
		assertThat(erase("feed", w.guardian()).outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);

		// the child: tags removed everywhere, the comment that was replied to stays as a blank tombstone, the reply stays
		assertThat(erase("feed", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from post_student_tags where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from story_student_tags where student_id = ?", w.abel())).isZero();
		assertThat(count("select count(*) from post_student_tags where student_id = ?", w.bethlehem())).isEqualTo(1);
		assertThat(this.jdbc.queryForMap("select body, status from post_comments where id = ?", abelComment))
			.containsEntry("body", "—")
			.containsEntry("status", "DELETED");
		assertThat(count("select count(*) from post_comments where author_id = ?", w.bethlehem())).isEqualTo(1);

		// the teacher: the draft goes, the published post stays as the school's communication, the story is emptied
		ErasureResult teacher = erase("feed", w.teacher());
		assertThat(teacher.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from posts where author_id = ? and status = 'DRAFT'", w.teacher())).isZero();
		assertThat(count("select count(*) from posts where id = ?", w.teacherPost())).isEqualTo(1);
		assertThat(this.jdbc.queryForMap("select caption, status from stories where id = ?", story)).containsEntry("caption", null)
			.containsEntry("status", "DELETED");
	}

	@Test
	void aHeldSchoolKeepsTheFeedRows() {
		World w = world("m21b-feed-hold");
		ErasureResult result = erase("feed", w.guardian(), Set.of(w.school()));
		assertThat(result.retained()).contains(RetainedReason.LEGAL_HOLD);
		assertThat(count("select count(*) from posts where id = ?", w.guardianPost())).isEqualTo(1);
		assertThat(count("select count(*) from post_reactions where user_id = ?", w.guardian())).isEqualTo(1);
	}

	// --- communications ---------------------------------------------------------------------------

	@Test
	void communicationsExportsTheReceivedAndWrittenAndErasureKeepsTheStopListAndTheSchoolsAnnouncements() {
		World w = world("m21b-comms");
		UUID announcement = Ids.newId();
		this.jdbc.update("""
				insert into announcements (id, school_id, author_id, title, body, status, published_at, recipient_count)
				values (?, ?, ?, 'Sports day', 'Bring a hat', 'PUBLISHED', now(), 2)""", announcement, w.school(), w.teacher());
		this.jdbc.update("""
				insert into announcement_recipients (id, announcement_id, school_id, user_id, recipient_role, via_student_id, sms_provider_ref)
				values (?, ?, ?, ?, 'GUARDIAN', ?, 'PROVIDER-REF-1')""", Ids.newId(), announcement, w.school(), w.guardian(), w.abel());
		UUID other = this.personas.newUser("m21b-comms-other").userId();
		this.jdbc.update("""
				insert into announcement_recipients (id, announcement_id, school_id, user_id, recipient_role, via_student_id)
				values (?, ?, ?, ?, 'GUARDIAN', ?)""", Ids.newId(), announcement, w.school(), other, w.bethlehem());
		this.jdbc.update("insert into announcement_acknowledgements (announcement_id, user_id, school_id, first_read_at) values (?, ?, ?, now())",
				announcement, w.guardian(), w.school());
		this.jdbc.update("insert into communication_preferences (user_id, email_opt_out, sms_opt_out) values (?, true, true)", w.guardian());
		this.jdbc.update("insert into sms_opt_outs (phone_e164, source) select phone_e164, 'USER' from users where id = ?", w.guardian());

		String guardian = exportJson("communications", w.guardian());
		assertThat(guardian).contains(announcement.toString(), "smsOptOut", "smsStopList").doesNotContain("PROVIDER-REF-1", w.abel().toString(), "Sports day");
		String teacher = exportJson("communications", w.teacher());
		assertThat(teacher).contains("Sports day", "Bring a hat").doesNotContain(w.guardian().toString(), other.toString());

		ErasureResult result = erase("communications", w.guardian());
		assertThat(result.retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from announcement_recipients where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from announcement_recipients where user_id = ?", other)).isEqualTo(1);
		assertThat(count("select count(*) from announcement_acknowledgements where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from communication_preferences where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from sms_opt_outs o join users u on u.phone_e164 = o.phone_e164 where u.id = ?", w.guardian())).isEqualTo(1);
		// the teacher's announcement stays
		assertThat(erase("communications", w.teacher()).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from announcements where id = ?", announcement)).isEqualTo(1);
		assertThat(erase("communications", w.guardian()).outcome()).isEqualTo(ErasureResult.Outcome.RETAINED);
	}

	// --- calendar ---------------------------------------------------------------------------------

	@Test
	void calendarKeepsParentMeetingTitlesOutOfExportsAndErasureDeletesTheChildsMeetings() {
		World w = world("m21b-calendar");
		UUID personal = Ids.newId();
		this.jdbc.update("""
				insert into events (id, scope_type, owner_id, event_type, title, start_at, end_at, timezone, created_by)
				values (?, 'PERSONAL', ?, 'OTHER', 'Dentist for me', now(), now() + interval '1 hour', 'UTC', ?)""", personal, w.guardian(), w.guardian());
		UUID meeting = Ids.newId();
		this.jdbc.update("""
				insert into events (id, scope_type, school_id, event_type, title, start_at, end_at, timezone, rsvp_enabled, regarding_student_id, created_by)
				values (?, 'INVITEES', ?, 'PARENT_MEETING', 'Meeting about Abel behaviour', now(), now() + interval '1 hour', 'UTC', true, ?, ?)""",
				meeting, w.school(), w.abel(), w.teacher());
		this.jdbc.update("insert into event_participants (event_id, user_id, role, rsvp_status) values (?, ?, 'ORGANIZER', null), (?, ?, 'ATTENDEE', 'YES')",
				meeting, w.teacher(), meeting, w.guardian());
		UUID schoolEvent = Ids.newId();
		this.jdbc.update("""
				insert into events (id, scope_type, school_id, event_type, title, start_at, end_at, timezone, created_by)
				values (?, 'SCHOOL', ?, 'SCHOOL_EVENT', 'Sports day', now(), now() + interval '1 hour', 'UTC', ?)""", schoolEvent, w.school(), w.teacher());

		String guardian = exportJson("calendar", w.guardian());
		assertThat(guardian).contains("Dentist for me", "YES").doesNotContain("Meeting about Abel", "Sports day");
		String child = exportJson("calendar", w.abel());
		assertThat(child).contains(meeting.toString()).doesNotContain("Meeting about Abel", w.guardian().toString(), w.teacher().toString());
		String teacher = exportJson("calendar", w.teacher());
		assertThat(teacher).contains("Sports day", meeting.toString()).doesNotContain("Meeting about Abel");

		assertThat(erase("calendar", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from events where id = ?", meeting)).isZero();
		assertThat(count("select count(*) from event_participants where event_id = ?", meeting)).isZero();
		assertThat(erase("calendar", w.guardian()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(count("select count(*) from events where id = ?", personal)).isZero();
		assertThat(erase("calendar", w.teacher()).retained()).containsExactly(RetainedReason.LEGAL_RECORD);
		assertThat(count("select count(*) from events where id = ?", schoolEvent)).isEqualTo(1);
	}

	// --- messaging (school conversations) ---------------------------------------------------------

	private UUID conversation(UUID school, UUID classId, UUID creator, String kind, UUID contextStudent, boolean safeguarded) {
		UUID id = Ids.newId();
		if (kind.equals("CLASS_PARENTS")) {
			this.jdbc.update("""
					insert into conversations (id, conversation_type, school_id, class_id, group_kind, title, created_by)
					values (?, 'CLASS', ?, ?, 'CLASS_PARENTS', 'Class parents', ?)""", id, school, classId, creator);
		}
		else {
			this.jdbc.update("""
					insert into conversations (id, conversation_type, school_id, class_id, context_student_id, direct_kind, direct_key, safeguarded, created_by)
					values (?, 'DIRECT', ?, ?, ?, 'TEACHER_STUDENT', ?, ?, ?)""", id, school, classId, contextStudent, "key-" + id, safeguarded, creator);
		}
		return id;
	}

	private UUID member(UUID conversation, UUID school, UUID user, String actingAs) {
		UUID id = Ids.newId();
		this.jdbc.update("insert into conversation_members (id, conversation_id, school_id, user_id, acting_as) values (?, ?, ?, ?, ?)", id, conversation,
				school, user, actingAs);
		return id;
	}

	private UUID message(UUID conversation, UUID school, UUID sender, UUID member, String body, UUID caseId) {
		UUID id = Ids.newId();
		this.jdbc.update("""
				insert into messages (id, conversation_id, school_id, sender_id, sender_member_id, body, client_message_id, status, seq, sent_at, moderation_case_id)
				values (?, ?, ?, ?, ?, ?, ?, 'SENT', nextval('message_seq'), now(), ?)""", id, conversation, school, sender, member, body, Ids.newId(),
				caseId);
		return id;
	}

	@Test
	void messagingExportsOnlyTheOwnMessagesAndErasureTombstonesThemButNeverRewritesASafeguardedRecord() {
		World w = world("m21b-messaging");
		UUID group = conversation(w.school(), w.classId(), w.teacher(), "CLASS_PARENTS", null, false);
		UUID teacherMember = member(group, w.school(), w.teacher(), "TEACHER");
		UUID guardianMember = member(group, w.school(), w.guardian(), "GUARDIAN");
		UUID mine = message(group, w.school(), w.guardian(), guardianMember, "Thank you for the trip", null);
		UUID reported = message(group, w.school(), w.guardian(), guardianMember, "A reported message", Ids.newId());
		UUID theirs = message(group, w.school(), w.teacher(), teacherMember, "Teacher's own words", null);
		this.jdbc.update("insert into message_edits (id, message_id, kind, body, edited_by) values (?, ?, 'EDIT', 'Thank you', ?)", Ids.newId(), mine, w.guardian());
		this.jdbc.update("insert into message_reactions (message_id, user_id, emoji) values (?, ?, '👍')", theirs, w.guardian());
		this.jdbc.update("insert into message_reads (message_id, user_id) values (?, ?)", theirs, w.guardian());
		this.jdbc.update("insert into user_blocks (blocker_id, blocked_id, school_id) values (?, ?, ?)", w.guardian(), w.teacher(), w.school());
		// a safeguarded conversation between the teacher and the child
		UUID safe = conversation(w.school(), w.classId(), w.teacher(), "DIRECT", w.abel(), true);
		UUID safeTeacher = member(safe, w.school(), w.teacher(), "TEACHER");
		UUID safeChild = member(safe, w.school(), w.abel(), "STUDENT");
		UUID adultWords = message(safe, w.school(), w.teacher(), safeTeacher, "Please see me after class", null);
		UUID childWords = message(safe, w.school(), w.abel(), safeChild, "Yes teacher", null);

		String guardian = exportJson("messaging", w.guardian());
		assertThat(guardian).contains("Thank you for the trip", "Class parents", "peopleBlocked").doesNotContain("Teacher's own words", w.teacher().toString());

		ErasureResult result = erase("messaging", w.guardian());
		assertThat(result.retained()).containsExactly(RetainedReason.MODERATION_EVIDENCE);
		assertThat(this.jdbc.queryForMap("select body, status from messages where id = ?", mine)).containsEntry("body", null).containsEntry("status", "DELETED");
		assertThat(count("select count(*) from message_edits where message_id = ? and kind = 'EDIT'", mine)).isZero();
		// the reported message is a tombstone as well, its original text stays in the edit history as evidence
		assertThat(this.jdbc.queryForMap("select body, status from messages where id = ?", reported)).containsEntry("body", null).containsEntry("status", "DELETED");
		assertThat(count("select count(*) from message_edits where message_id = ? and kind = 'DELETE' and body = 'A reported message'", reported)).isEqualTo(1);
		assertThat(this.jdbc.queryForObject("select body from messages where id = ?", String.class, theirs)).isEqualTo("Teacher's own words");
		assertThat(count("select count(*) from message_reactions where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from message_reads where user_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from user_blocks where blocker_id = ?", w.guardian())).isZero();
		assertThat(count("select count(*) from conversation_members where user_id = ? and left_at is null", w.guardian())).isZero();

		// the teacher: the adult's words in the safeguarded conversation stay exactly as sent, the rest is tombstoned
		ErasureResult teacher = erase("messaging", w.teacher());
		assertThat(teacher.retained()).containsExactly(RetainedReason.SAFEGUARDING_RECORD);
		assertThat(this.jdbc.queryForObject("select body from messages where id = ?", String.class, adultWords)).isEqualTo("Please see me after class");
		assertThat(this.jdbc.queryForObject("select status from messages where id = ?", String.class, theirs)).isEqualTo("DELETED");
		// the child may erase their own words in it
		assertThat(erase("messaging", w.abel()).outcome()).isEqualTo(ErasureResult.Outcome.ERASED);
		assertThat(this.jdbc.queryForMap("select body, status from messages where id = ?", childWords)).containsEntry("body", null).containsEntry("status", "DELETED");
		assertThat(this.jdbc.queryForObject("select body from messages where id = ?", String.class, adultWords)).isEqualTo("Please see me after class");
	}

}
