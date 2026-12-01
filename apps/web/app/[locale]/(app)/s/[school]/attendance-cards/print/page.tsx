import { getTranslations } from "next-intl/server";
import { CardSheetPrint } from "@/components/attendance/qr/card-sheet-print";

export async function generateMetadata() {
  const t = await getTranslations("school.attendanceQr.print");
  return { title: t("title") };
}

export default function AttendanceCardsPrintPage() {
  return <CardSheetPrint />;
}
