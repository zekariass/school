import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { StaffCodePage } from "@/components/attendance/qr/staff-code-page";
import { Skeleton } from "@/components/ui/skeleton";

export async function generateMetadata() {
  const t = await getTranslations("school.attendanceQr.staffOpen");
  return { title: t("title") };
}

export default function StaffAttendanceCodePage({ searchParams }: PageProps<"/[locale]/s/[school]/attendance/staff-code">) {
  // `?session=` is runtime data, so it is read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Code searchParams={searchParams} />
    </Suspense>
  );
}

async function Code({ searchParams }: { searchParams: PageProps<"/[locale]/s/[school]/attendance/staff-code">["searchParams"] }) {
  const query = await searchParams;
  const session = typeof query.session === "string" ? query.session : undefined;
  return <StaffCodePage sessionId={session} />;
}
