import { redirect } from "next/navigation";
import { getLocale, getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { SchoolShell, SchoolShellSkeleton } from "@/components/app-shell/school-shell";
import { placeForSchool } from "@school/validation/country";
import { SchoolPlaceProvider } from "@/components/display-place";
import { IssuedCardsProvider } from "@/components/attendance/qr/issued-cards-context";
import { IssuedIdCardsProvider } from "@/components/idcards/issued-id-cards-context";
import { PointsProvider } from "@/components/points/points-provider";
import { IssuedCodesProvider } from "@/components/school/issued-codes-context";
import { SchoolProvider } from "@/components/school/school-context";
import { roleNamesForSchool } from "@/lib/roles";
import { canManageGrading, canOpenLessonPlans, canOpenLibrary, canOpenQuestionBanks, canOpenTimetable, isStudentOnly, navItems, schoolAccess, SP, canOpenReportCards } from "@/lib/school/access";
import { getCurriculumEnabled, getGradingManageEnabled, getLessonPlansMenu, getLibraryEnabled, getQuestionBanksEnabled, getTimetableEnabled, getWorkspaceSchool, requireSession, getReportCardsEnabled } from "@/lib/server/dal";

export default function SchoolLayout({ children, params }: LayoutProps<"/[locale]/s/[school]">) {
  // `school` is runtime data (not in generateStaticParams), so it's read inside
  // Suspense: the static shell prerenders, the workspace streams in.
  return (
    <Suspense fallback={<SchoolShellSkeleton />}>
      <Workspace params={params}>{children}</Workspace>
    </Suspense>
  );
}

async function Workspace({
  params,
  children,
}: {
  params: LayoutProps<"/[locale]/s/[school]">["params"];
  children: React.ReactNode;
}) {
  const { school: slug } = await params;
  const me = await requireSession();
  // 404 for unknown slugs and for schools this user has no part in (same answer).
  const school = await getWorkspaceSchool(slug);
  const access = schoolAccess(me, school.slug);
  // Students use the mobile app: there is no web workspace for them.
  if (isStudentOnly(access)) redirect(`/${await getLocale()}/student-app`);

  // The timetable ships off: its menu item needs the school's own answer (only asked of people who could open it).
  const timetableEnabled = canOpenTimetable(access) ? await getTimetableEnabled(school.id) : false;

  // Lesson planning ships off: the school's own answer says whether this person has anything to do there.
  const lessonPlansEnabled = canOpenLessonPlans(access) ? await getLessonPlansMenu(school.id) : false;

  // The library ships off too: asked of the people who could open it, and any answer but success is "no menu item".
  const libraryEnabled = canOpenLibrary(access) ? await getLibraryEnabled(school.id) : false;

  // Grading ships off too: the schemes and rubrics page is offered to the managers of a school that has it on.
  const gradingEnabled = canManageGrading(access) ? await getGradingManageEnabled(school.id) : false;
  // The curriculum ships off as well; only the people who manage it are asked.
  const curriculumEnabled = access.permissions.has(SP.curriculumManage) ? await getCurriculumEnabled(school.id) : false;

  // Online exams ship off: asked of the people who could use the question banks.
  const questionBanksEnabled = canOpenQuestionBanks(access) ? await getQuestionBanksEnabled(school.id) : false;
  // Report cards ship off too: asked of the people who could open them.
  const reportCardsEnabled = canOpenReportCards(access) ? await getReportCardsEnabled(school.id) : false;

  const tRoles = await getTranslations("roles");
  const roles = roleNamesForSchool(me.roleAssignments, school.slug);
  if (access.isTeacher && !roles.length) roles.push(tRoles("teacher"));

  return (
    // Dates in the workspace are the school's: its zone, its calendars (D42).
    <SchoolPlaceProvider place={placeForSchool(school)}>
      <SchoolProvider
        school={{ id: school.id, slug: school.slug, name: school.name, timezone: school.timezone, country: school.country }}
        userId={me.id}
        permissions={[...access.permissions].sort()}
        isTeacher={access.isTeacher}
        isStaff={access.isStaff}
      >
        <IssuedCodesProvider>
          <IssuedCardsProvider>
            <IssuedIdCardsProvider>
              <PointsProvider>
                <SchoolShell
                  slug={school.slug}
                  schoolName={school.name}
                  items={navItems(access, { timetableEnabled, lessonPlansEnabled, libraryEnabled, gradingEnabled, curriculumEnabled, questionBanksEnabled, reportCardsEnabled })}
                  user={{ name: me.displayName, detail: roles.join(", ") || undefined }}
                >
                  {children}
                </SchoolShell>
              </PointsProvider>
            </IssuedIdCardsProvider>
          </IssuedCardsProvider>
        </IssuedCodesProvider>
      </SchoolProvider>
    </SchoolPlaceProvider>
  );
}
