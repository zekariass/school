package com.nemaz.school.assignments.application;

import java.util.HashMap;
import java.util.Map;

import com.nemaz.school.academic.ClassAccess;
import com.nemaz.school.academic.SqlFragment;
import com.nemaz.school.common.security.CurrentUser;

import org.springframework.stereotype.Component;

/**
 * The one SQL definition of "may this user see this assignment, and this submission" (spec §24, plan M17 step 6), used by every
 * list, every single read, the calendar source and the media policies, so that they cannot disagree (spec §100: nothing is filtered
 * on the client). Nothing is cached: memberships, links and the school's status are read on every request.
 *
 * <p>
 * <b>An assignment</b> is visible to:
 * <ul>
 * <li>its <b>reviewers</b> (ACTIVE LEAD or CO_TEACHER of the class, a SUBJECT_TEACHER whose subject is the assignment's), in every
 * status including DRAFT;</li>
 * <li>the class's other teachers (an ASSISTANT) and its managers (a {@code class.manage} grant covering the class), in every status
 * except DRAFT, to see what was set (not what the children handed in);</li>
 * <li>while the school is ACTIVE, and only once PUBLISHED or CLOSED: the <b>students addressed</b> (ACTIVE in the class and in the
 * school; the whole class, or the ones in {@code assignment_targets}) and their <b>guardians</b> (an ACTIVE link, not
 * custody-restricted, {@code can_view_academics}). A classmate who is not addressed sees nothing.</li>
 * </ul>
 * <b>A submission</b> is visible to: the student and their guardians (the same link rule, every attempt including a DRAFT, while the
 * assignment is PUBLISHED or CLOSED and the student is still ACTIVE in the class and the school), and to the assignment's
 * <b>reviewers</b> once it is no longer a DRAFT. <b>Never to classmates, never to other teachers or managers</b> (children's work).
 *
 * <p>
 * <b>A group's shared hand-in</b> (a submission with {@code group_id}, M17c): the work (text, files, feedback) is for the group's
 * current members (ACTIVE in the class and the school) and, once it is no longer a DRAFT, the reviewers. A member's guardian (same
 * link rule) sees only that it exists and where it stands ({@link #submissionReadable} against
 * {@link #submissionContentReadable}); a student who was taken out of the group, or who is only a classmate, sees nothing.
 */
@Component
class AssignmentAudience {

	private final ClassAccess classes;

	AssignmentAudience(ClassAccess classes) {
		this.classes = classes;
	}

	private static String schoolActive(String a) {
		return "exists (select 1 from schools au_sc where au_sc.id = " + a + ".school_id and au_sc.status = 'ACTIVE')";
	}

	private static String live(String a) {
		return a + ".status in ('PUBLISHED', 'CLOSED')";
	}

	/** The reviewers of the rows {@code a} of {@code assignments}: LEAD, CO_TEACHER, the SUBJECT_TEACHER of the assignment's subject. */
	SqlFragment reviewers(CurrentUser user, String a) {
		String sql = "exists (select 1 from class_teachers au_ct where au_ct.class_id = " + a + ".class_id and au_ct.teacher_id = :au_user"
				+ " and au_ct.status = 'ACTIVE' and (au_ct.role in ('LEAD', 'CO_TEACHER') or (au_ct.role = 'SUBJECT_TEACHER' and " + a
				+ ".subject_id is not null and au_ct.subject_id = " + a + ".subject_id)))";
		return new SqlFragment(sql, Map.of("au_user", user.userId()));
	}

	/**
	 * The rows {@code a} addressed to the user as a student or as the guardian of a student: live, in an ACTIVE school, the student
	 * ACTIVE in the class and the school, and the assignment for the whole class or naming them.
	 */
	SqlFragment addressed(CurrentUser user, String a) {
		String student = "exists (select 1 from class_students au_cs join school_students au_ss on au_ss.student_id = au_cs.student_id"
				+ " and au_ss.school_id = " + a + ".school_id and au_ss.status = 'ACTIVE' where au_cs.class_id = " + a
				+ ".class_id and au_cs.student_id = :au_user and au_cs.status = 'ACTIVE' and (" + a + ".assigned_to_all or exists"
				+ " (select 1 from assignment_targets au_t where au_t.assignment_id = " + a + ".id and au_t.student_id = au_cs.student_id)))";
		String guardian = "exists (select 1 from student_guardians au_g join class_students au_gc on au_gc.student_id = au_g.student_id"
				+ " and au_gc.class_id = " + a + ".class_id and au_gc.status = 'ACTIVE' join school_students au_gs on au_gs.student_id = au_g.student_id"
				+ " and au_gs.school_id = " + a + ".school_id and au_gs.status = 'ACTIVE' where au_g.guardian_id = :au_user and au_g.status = 'ACTIVE'"
				+ " and not au_g.custody_restricted and au_g.can_view_academics and (" + a + ".assigned_to_all or exists"
				+ " (select 1 from assignment_targets au_gt where au_gt.assignment_id = " + a + ".id and au_gt.student_id = au_g.student_id)))";
		return new SqlFragment("(" + live(a) + " and " + schoolActive(a) + " and (" + student + " or " + guardian + "))",
				Map.of("au_user", user.userId()));
	}

	/** May the user see the assignment (rows {@code a}). */
	SqlFragment readable(CurrentUser user, String a) {
		SqlFragment reviewers = reviewers(user, a);
		SqlFragment addressed = addressed(user, a);
		SqlFragment teachable = this.classes.teachableClasses(user, "au_tc");
		Map<String, Object> params = new HashMap<>(reviewers.params());
		params.putAll(addressed.params());
		params.putAll(teachable.params());
		String others = "(" + a + ".status <> 'DRAFT' and exists (select 1 from classes au_tc where au_tc.id = " + a + ".class_id and ("
				+ teachable.sql() + ")))";
		return new SqlFragment("(" + reviewers.sql() + " or " + others + " or " + addressed.sql() + ")", params);
	}

	/**
	 * May the user see that the submission (rows {@code s}) of the assignment (rows {@code a}, joined by the caller) exists and where it
	 * stands: whoever may read its content, and the guardian of a member of a group's shared hand-in, who sees the state only (the
	 * views strip the work: see {@link #submissionContentReadable}). Use it for rows and states, never for the work itself.
	 */
	SqlFragment submissionReadable(CurrentUser user, String a, String s) {
		SqlFragment content = submissionContentReadable(user, a, s);
		String guardianOfMember = groupBranch(a, s, "exists (select 1 from student_guardians au_gg where au_gg.guardian_id = :au_user"
				+ " and au_gg.student_id = au_gm.student_id and au_gg.status = 'ACTIVE' and not au_gg.custody_restricted"
				+ " and au_gg.can_view_academics)");
		return new SqlFragment("(" + content.sql() + " or " + guardianOfMember + ")", content.params());
	}

	/**
	 * May the user read the work of the submission (text, files, feedback): the student and their guardians for their own work, the
	 * current members themselves for a group's shared hand-in (never a member's guardian: it carries other children's words and
	 * pictures), and a reviewer once it is no longer a DRAFT. The media policy of the files asks this one.
	 */
	SqlFragment submissionContentReadable(CurrentUser user, String a, String s) {
		SqlFragment reviewers = reviewers(user, a);
		String own = "(" + live(a) + " and " + schoolActive(a) + " and exists (select 1 from class_students au_sc2 join school_students au_ss2"
				+ " on au_ss2.student_id = au_sc2.student_id and au_ss2.school_id = " + s + ".school_id and au_ss2.status = 'ACTIVE'"
				+ " where au_sc2.class_id = " + a + ".class_id and au_sc2.student_id = " + s + ".student_id and au_sc2.status = 'ACTIVE')"
				+ " and (" + s + ".student_id = :au_user or exists (select 1 from student_guardians au_sg where au_sg.guardian_id = :au_user"
				+ " and au_sg.student_id = " + s + ".student_id and au_sg.status = 'ACTIVE' and not au_sg.custody_restricted"
				+ " and au_sg.can_view_academics)))";
		// the shared hand-in of a group: its current members themselves
		String member = groupBranch(a, s, "au_gm.student_id = :au_user");
		return new SqlFragment("(" + own + " or " + member + " or (" + s + ".status <> 'DRAFT' and " + reviewers.sql() + "))", reviewers.params());
	}

	/**
	 * A group's shared hand-in (rows {@code s}) with a current, addressed member (ACTIVE in the class and the school) who satisfies
	 * {@code who} (a condition on {@code au_gm}), while the assignment is live and the school ACTIVE.
	 */
	private static String groupBranch(String a, String s, String who) {
		return "(" + live(a) + " and " + schoolActive(a) + " and " + s + ".group_id is not null and exists (select 1 from assignment_group_members au_gm"
				+ " join class_students au_gc on au_gc.class_id = " + a + ".class_id and au_gc.student_id = au_gm.student_id and au_gc.status = 'ACTIVE'"
				+ " join school_students au_gs on au_gs.student_id = au_gm.student_id and au_gs.school_id = " + s + ".school_id and au_gs.status = 'ACTIVE'"
				+ " where au_gm.group_id = " + s + ".group_id and (" + a + ".assigned_to_all or exists (select 1 from assignment_targets au_gtt"
				+ " where au_gtt.assignment_id = " + a + ".id and au_gtt.student_id = au_gm.student_id)) and " + who + "))";
	}

	/**
	 * The students the user acts for at the assignments {@code a}: themself as an addressed student, and the addressed students whose
	 * guardian they are (ACTIVE, unrestricted link that allows academics). A correlated select of {@code student_id}s: the one place
	 * that says "whose deadline is mine", for the deadline views, the calendar and the group list. Bind {@code :au_user}.
	 */
	String actors(String a) {
		return "select au_ax.student_id from class_students au_ax join school_students au_axs on au_axs.student_id = au_ax.student_id and au_axs.school_id = "
				+ a + ".school_id and au_axs.status = 'ACTIVE' where au_ax.class_id = " + a + ".class_id and au_ax.status = 'ACTIVE' and (" + a
				+ ".assigned_to_all or exists (select 1 from assignment_targets au_at where au_at.assignment_id = " + a
				+ ".id and au_at.student_id = au_ax.student_id)) and (au_ax.student_id = :au_user or exists (select 1 from student_guardians au_ag"
				+ " where au_ag.guardian_id = :au_user and au_ag.student_id = au_ax.student_id and au_ag.status = 'ACTIVE'"
				+ " and not au_ag.custody_restricted and au_ag.can_view_academics))";
	}

}
