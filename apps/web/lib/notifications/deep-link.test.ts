import { describe, expect, it } from "vitest";
import { deepLinkNeedsSchool, resolveDeepLink, schoolSlugOf } from "./deep-link";

describe("resolveDeepLink", () => {
  it("accepts relative app paths", () => {
    expect(resolveDeepLink({ path: "/" })).toBe("/");
    expect(resolveDeepLink({ path: "/s/hope/posts/12?tab=1" })).toBe("/s/hope/posts/12?tab=1");
  });

  it("opens the guardian screens for the paths the API sends", () => {
    expect(resolveDeepLink({ path: "/children" })).toBe("/family");
    expect(resolveDeepLink({ path: "/consents" })).toBe("/family/consent");
    expect(resolveDeepLink({ path: "/consents?x=1" })).toBe("/family/consent");
    expect(resolveDeepLink({ path: "/children/other" })).toBe("/children/other");
  });

  it("opens the tutor's Verification tab when a document expires soon or has expired (U-62)", () => {
    expect(resolveDeepLink({ path: "/tutors/me/verification" })).toBe("/tutor/verification");
    expect(resolveDeepLink({ path: "/tutors/me/verification?x=1" })).toBe("/tutor/verification");
  });

  it("opens a home request: the family's path as it is, the tutor's API path as the tutor's own page", () => {
    const id = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70";
    expect(resolveDeepLink({ path: `/tutoring/home-requests/${id}` })).toBe(`/tutoring/home-requests/${id}`);
    expect(resolveDeepLink({ path: `/tutors/me/home-requests/${id}` })).toBe(`/tutor/home-requests/${id}`);
    // Only a well-formed id is carried over.
    expect(resolveDeepLink({ path: "/tutors/me/home-requests/../../x" })).not.toBe("/tutor/home-requests/../../x");
    expect(resolveDeepLink({ path: "/tutors/me/home-requests/not-an-id" })).not.toContain("/tutor/home-requests/");
  });

  it("opens a group class: the family's enrolment as it is, the tutor's weekly time as the tutor's own page", () => {
    const id = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70";
    expect(resolveDeepLink({ path: `/tutoring/group-enrolments/${id}` })).toBe(`/tutoring/group-enrolments/${id}`);
    // M47d: a place in a class at a home is a page of the web as it is (the tutor's path is the weekly time's page, as above)
    expect(resolveDeepLink({ path: `/tutoring/group-places/${id}` })).toBe(`/tutoring/group-places/${id}`);
    expect(resolveDeepLink({ path: `/tutoring/teaching/group-sections/${id}` })).toBe(`/tutor/group-sections/${id}`);
    expect(resolveDeepLink({ path: "/tutoring/teaching/group-sections/not-an-id" })).not.toContain("/tutor/group-sections/");
  });

  it("opens the tutor's reviews for a new review (the path carries nothing of the review)", () => {
    expect(resolveDeepLink({ path: "/tutoring/teaching/reviews" })).toBe("/tutor/reviews");
  });

  it("opens the families page for a connection waiting to be checked", () => {
    expect(resolveDeepLink({ path: "/s/hope/guardian-links" })).toBe("/s/hope/families");
    expect(resolveDeepLink({ path: "/s/hope/guardian-links/x" })).toBe("/s/hope/guardian-links/x");
  });

  it("opens the child's own page when a points notification names the child", () => {
    const studentId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70";
    expect(resolveDeepLink({ path: "/children", studentId })).toBe(`/family/children/${studentId}`);
    expect(resolveDeepLink({ path: "/children", studentId: "../../x" })).toBe("/family");
    expect(resolveDeepLink({ path: "/points", studentId })).toBe("/points");
  });

  it("opens the family page for STUDENT_ENROLMENT_CHANGED (M35: the path is /children, the school's name is all the notification says)", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f71";
    expect(resolveDeepLink({ path: "/children", schoolId }, { schoolId })).toBe("/family");
    expect(deepLinkNeedsSchool({ path: "/children", schoolId })).toBe(false);
  });

  it("opens the attendance section of the child's page when the notification names the day", () => {
    const studentId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f70";
    expect(resolveDeepLink({ path: "/children", studentId, date: "2026-11-25" })).toBe(`/family/children/${studentId}#attendance`);
    expect(resolveDeepLink({ path: "/children", studentId, date: "tomorrow" })).toBe(`/family/children/${studentId}`);
  });

  it("opens the class's absence inbox for an absence report, once the school's slug is known", () => {
    const classId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f71";
    const data = { path: `/classes/${classId}/attendance`, classId };
    expect(deepLinkNeedsSchool(data)).toBe(true);
    expect(resolveDeepLink(data, { schoolSlug: "sunrise" })).toBe(`/s/sunrise/classes/${classId}?tab=absences`);
    expect(resolveDeepLink(data)).toBeNull();
    expect(resolveDeepLink(data, { schoolSlug: "../evil" })).toBeNull();
    expect(deepLinkNeedsSchool({ path: "/children" })).toBe(false);
    expect(deepLinkNeedsSchool(null)).toBe(false);
  });

  describe("feed links", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
    const postId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f02";

    it("opens a post or a story under the notification's school", () => {
      expect(resolveDeepLink({ path: `/feed/posts/${postId}`, postId }, { schoolId })).toBe(`/feed/posts/${schoolId}/${postId}`);
      expect(resolveDeepLink({ path: `/feed/stories/${postId}` }, { schoolId })).toBe(`/feed/stories/${schoolId}/${postId}`);
    });

    it("needs the school and strict ids, otherwise just marks the item read", () => {
      expect(resolveDeepLink({ path: `/feed/posts/${postId}` })).toBeNull();
      expect(resolveDeepLink({ path: `/feed/posts/${postId}` }, { schoolId: "../x" })).toBeNull();
      expect(resolveDeepLink({ path: "/feed/posts/not-an-id" }, { schoolId })).toBe("/feed/posts/not-an-id");
      expect(resolveDeepLink({ path: `/feed/posts/${postId}/extra` }, { schoolId })).toBe(`/feed/posts/${postId}/extra`);
    });

    it("opens the approvals queue once the school's slug is known", () => {
      const data = { path: "/feed/approvals", classId: postId };
      expect(deepLinkNeedsSchool(data)).toBe(true);
      expect(resolveDeepLink(data, { schoolSlug: "sunrise" })).toBe("/s/sunrise/feed/approvals");
      expect(resolveDeepLink(data)).toBeNull();
      expect(resolveDeepLink(data, { schoolSlug: "../evil" })).toBeNull();
      expect(deepLinkNeedsSchool({ path: `/feed/posts/${postId}` })).toBe(false);
    });
  });

  describe("portfolio links", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
    const itemId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f0a";

    it("opens the item under the notification's school", () => {
      expect(resolveDeepLink({ path: `/portfolio/items/${itemId}` }, { schoolId })).toBe(`/portfolio/items/${schoolId}/${itemId}`);
    });

    it("needs the school and a strict id, otherwise just marks the item read", () => {
      expect(resolveDeepLink({ path: `/portfolio/items/${itemId}` })).toBeNull();
      expect(resolveDeepLink({ path: `/portfolio/items/${itemId}` }, { schoolId: "../x" })).toBeNull();
      expect(resolveDeepLink({ path: "/portfolio/items/not-an-id" }, { schoolId })).toBe("/portfolio/items/not-an-id");
    });
  });

  describe("assignment links", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
    const id = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f0b";

    it("opens the assignment under the notification's school (the page works out who is looking)", () => {
      expect(resolveDeepLink({ path: `/assignments/${id}` }, { schoolId })).toBe(`/assignments/${schoolId}/${id}`);
    });

    it("needs the school and a strict id, otherwise just marks the item read", () => {
      expect(resolveDeepLink({ path: `/assignments/${id}` })).toBeNull();
      expect(resolveDeepLink({ path: `/assignments/${id}` }, { schoolId: "../x" })).toBeNull();
    });
  });

  describe("results links", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";

    it("opens the results of the notification's school (the page works out student or guardian)", () => {
      expect(resolveDeepLink({ path: "/grades" }, { schoolId })).toBe(`/grades/${schoolId}`);
    });

    it("falls back to the student's own list without a valid school", () => {
      expect(resolveDeepLink({ path: "/grades" })).toBe("/grades");
      expect(resolveDeepLink({ path: "/grades" }, { schoolId: "../x" })).toBe("/grades");
    });
  });

  describe("fee links", () => {
    const id = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f0b";

    it("opens a guardian's invoice with no school needed", () => {
      expect(resolveDeepLink({ path: `/fees/invoices/${id}` })).toBe(`/family/fees/invoices/${id}`);
    });

    it("opens a guardian's receipt, by a strict id only", () => {
      expect(resolveDeepLink({ path: `/fees/receipts/${id}` })).toBe(`/family/fees/receipts/${id}`);
      expect(resolveDeepLink({ path: `/fees/credits/${id}` })).toBe(`/family/fees/credits/${id}`);
      expect(resolveDeepLink({ path: "/fees/credits/not-an-id" })).not.toContain("/family/");
      expect(resolveDeepLink({ path: "/fees/receipts/not-an-id" })).not.toContain("/family/");
    });

    it("opens a run summary in the school named by its own path", () => {
      expect(resolveDeepLink({ path: `/s/sunrise/fees/runs/${id}` })).toBe(`/s/sunrise/fees/runs/${id}`);
      expect(deepLinkNeedsSchool({ path: `/s/sunrise/fees/runs/${id}` })).toBe(false);
    });

    it("accepts strict ids only", () => {
      expect(resolveDeepLink({ path: "/fees/invoices/not-an-id" })).toBe("/fees/invoices/not-an-id");
      expect(resolveDeepLink({ path: "/fees/invoices/not-an-id" })).not.toContain("/family/");
      expect(resolveDeepLink({ path: `/s/Bad_Slug/fees/runs/${id}` })).toBe(`/s/Bad_Slug/fees/runs/${id}`);
    });
  });

  describe("announcement links", () => {
    const schoolId = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f01";
    const id = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f09";

    it("opens the announcement under the notification's school", () => {
      expect(resolveDeepLink({ path: `/announcements/${id}`, announcementId: id, schoolId }, { schoolId })).toBe(`/announcements/${schoolId}/${id}`);
    });

    it("falls back to the school named in the data, not to anything else", () => {
      expect(resolveDeepLink({ path: `/announcements/${id}`, schoolId })).toBe(`/announcements/${schoolId}/${id}`);
      expect(resolveDeepLink({ path: `/announcements/${id}`, schoolId: 42 })).toBe("/announcements");
      expect(resolveDeepLink({ path: `/announcements/${id}`, schoolId: "../x" })).toBe("/announcements");
      expect(resolveDeepLink({ path: `/announcements/${id}` }, { schoolId: "https://evil.example" })).toBe("/announcements");
    });

    it("prefers the notification's own school over the data's", () => {
      const other = "0198b3a2-7c1e-7b34-9f4d-2a6c8e1d5f77";
      expect(resolveDeepLink({ path: `/announcements/${id}`, schoolId: other }, { schoolId })).toBe(`/announcements/${schoolId}/${id}`);
    });

    it("only opens well-formed ids, never a path that merely starts like one", () => {
      for (const bad of ["not-an-id", `${id}/extra`, `${id}/../x`, `${id}x`, "../../x", ""]) {
        expect(resolveDeepLink({ path: `/announcements/${bad}`, schoolId }, { schoolId })).toBeNull();
      }
      expect(resolveDeepLink({ path: "/announcements" })).toBe("/announcements");
      expect(resolveDeepLink({ path: "/announcements?x=1" })).toBe("/announcements");
      expect(resolveDeepLink({ path: `/announcements/${id}?next=https://evil.example#x`, schoolId }, { schoolId })).toBe(`/announcements/${schoolId}/${id}`);
    });

    it("needs no school slug", () => {
      expect(deepLinkNeedsSchool({ path: `/announcements/${id}` })).toBe(false);
    });
  });

  describe("calendar events", () => {
    const id = "0b9d8f6c-3f4e-4a63-9d86-0f9b2c7a1e55";

    it("opens the event detail, for every notification type that names an event", () => {
      for (const type of ["EVENT_INVITATION", "EVENT_UPDATED", "EVENT_CANCELLED", "UPCOMING_EVENT"]) {
        expect(resolveDeepLink({ path: `/calendar/events/${id}`, type }), type).toBe(`/calendar/events/${id}`);
      }
    });

    it("needs no school and keeps only the id", () => {
      expect(deepLinkNeedsSchool({ path: `/calendar/events/${id}` })).toBe(false);
      expect(resolveDeepLink({ path: `/calendar/events/${id}?next=https://evil.example#x` })).toBe(`/calendar/events/${id}`);
      expect(resolveDeepLink({ path: `/calendar/events/${id.toUpperCase()}` })).toBe(`/calendar/events/${id.toUpperCase()}`);
    });

    it("refuses anything that is not a well-formed event id", () => {
      for (const bad of ["x", "../announcements", `${id}/edit`, `${id}%2F..`, "1234", `${id}x`, ""]) {
        expect(resolveDeepLink({ path: `/calendar/events/${bad}` }), bad).toBeNull();
      }
      // the bare events path has no page of its own: the calendar opens
      expect(resolveDeepLink({ path: "/calendar/events" })).toBe("/calendar");
    });

    it("opens the calendar itself for the bare path", () => {
      expect(resolveDeepLink({ path: "/calendar" })).toBe("/calendar");
      expect(resolveDeepLink({ path: "/calendar?x=1" })).toBe("/calendar");
    });
  });

  describe("timetable links", () => {
    const classId = "11111111-2222-3333-4444-555555555555";

    it("opens the workspace timetable of the notification's school, with the day when there is one", () => {
      expect(deepLinkNeedsSchool({ path: "/timetable" })).toBe(true);
      expect(deepLinkNeedsSchool({ path: "/timetable?date=2026-12-03" })).toBe(true);
      expect(resolveDeepLink({ path: "/timetable" }, { schoolSlug: "sunrise" })).toBe("/s/sunrise/timetable");
      expect(resolveDeepLink({ path: "/timetable?date=2026-12-03" }, { schoolSlug: "sunrise" })).toBe("/s/sunrise/timetable?date=2026-12-03");
    });

    it("has nowhere to go without the school's slug", () => {
      expect(resolveDeepLink({ path: "/timetable" })).toBeNull();
      expect(resolveDeepLink({ path: "/timetable" }, { schoolSlug: "Bad Slug!" })).toBeNull();
    });

    it("sends a guardian's class link to the family timetable and copies nothing but a plain date", () => {
      expect(deepLinkNeedsSchool({ path: `/timetable/classes/${classId}?date=2026-12-03` })).toBe(false);
      expect(resolveDeepLink({ path: `/timetable/classes/${classId}?date=2026-12-03` })).toBe("/family/timetable?date=2026-12-03");
      expect(resolveDeepLink({ path: `/timetable/classes/${classId}` })).toBe("/family/timetable");
      expect(resolveDeepLink({ path: `/timetable/classes/${classId}?date=x&next=//evil.example` })).toBe("/family/timetable");
      expect(resolveDeepLink({ path: "/timetable?date=2026-12-03&x=1" }, { schoolSlug: "sunrise" })).toBe("/s/sunrise/timetable?date=2026-12-03");
    });
  });

  it("finds a school's slug from memberships first, then grants", () => {
    const me = {
      memberships: [{ schoolId: "s1", schoolSlug: "sunrise" }],
      scopes: [{ schoolSlug: "moon", scope: { schoolId: "s2" } }],
    };
    expect(schoolSlugOf(me, "s1")).toBe("sunrise");
    expect(schoolSlugOf(me, "s2")).toBe("moon");
    expect(schoolSlugOf(me, "s3")).toBeNull();
    expect(schoolSlugOf({}, "s1")).toBeNull();
  });

  it("rejects anything that could leave the origin", () => {
    for (const path of ["//evil.example", "https://evil.example", "javascript:alert(1)", "/\\evil.example", "/a\tb", "relative", ""]) {
      expect(resolveDeepLink({ path })).toBeNull();
    }
  });

  it("is null without a usable path", () => {
    expect(resolveDeepLink(undefined)).toBeNull();
    expect(resolveDeepLink(null)).toBeNull();
    expect(resolveDeepLink({})).toBeNull();
    expect(resolveDeepLink({ path: 5 })).toBeNull();
  });
});

describe("a quiz that was given", () => {
  it("opens the student's quizzes", () => {
    expect(resolveDeepLink({ path: "/quizzes" }, { schoolId: "0198c2f0-1111-7000-8000-000000000001" })).toBe("/quizzes");
  });
});

describe("lesson plan notifications", () => {
  const planId = "0192f0a0-1111-7222-8333-444455556666";
  const data = { path: `/lesson-plans/${planId}` };

  it("opens the plan in the workspace of the notification's school", () => {
    expect(deepLinkNeedsSchool(data)).toBe(true);
    expect(resolveDeepLink(data, { schoolSlug: "sunrise" })).toBe(`/s/sunrise/lesson-plans/${planId}`);
  });

  it("opens nothing without a school or for anything but a plan id", () => {
    expect(resolveDeepLink(data)).toBeNull();
    expect(deepLinkNeedsSchool({ path: "/lesson-plans/not-an-id" })).toBe(false);
  });
});
