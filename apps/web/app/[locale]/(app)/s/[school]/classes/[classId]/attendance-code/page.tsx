import { getTranslations } from "next-intl/server";
import { Suspense } from "react";
import { ClassCodePage } from "@/components/attendance/qr/class-code-page";
import { Skeleton } from "@/components/ui/skeleton";

// The title never carries a code, a class or a name.
export async function generateMetadata() {
  const t = await getTranslations("school.attendanceQr.open");
  return { title: t("title") };
}

export default function ClassAttendanceCodePage({ params, searchParams }: PageProps<"/[locale]/s/[school]/classes/[classId]/attendance-code">) {
  // `classId` and `?session=` are runtime data, so they are read inside Suspense (cacheComponents).
  return (
    <Suspense fallback={<Skeleton className="h-96 rounded-2xl" />}>
      <Code params={params} searchParams={searchParams} />
    </Suspense>
  );
}

async function Code({
  params,
  searchParams,
}: {
  params: PageProps<"/[locale]/s/[school]/classes/[classId]/attendance-code">["params"];
  searchParams: PageProps<"/[locale]/s/[school]/classes/[classId]/attendance-code">["searchParams"];
}) {
  const [{ classId }, query] = await Promise.all([params, searchParams]);
  const session = typeof query.session === "string" ? query.session : undefined;
  return <ClassCodePage classId={classId} sessionId={session} />;
}
