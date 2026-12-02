"use client";

import { CalendarClockIcon, LockKeyholeIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import type { Capabilities } from "@/lib/timetable/queries";
import { useCapabilities } from "./use-timetable";

/**
 * Shows its children only when the API says the school has the timetable on (`GET .../timetable/capabilities`; the feature
 * ships off) and, with `manageOnly`, only to people who build and change it. Menus already hide the link: this covers typed
 * addresses. Every call is checked by the API again.
 */
export function TimetableGate({ manageOnly = false, children }: { manageOnly?: boolean; children: (caps: Capabilities) => React.ReactNode }) {
  const t = useTranslations("school.timetable.gate");
  const caps = useCapabilities();
  if (caps.isPending) return <LoadingRows rows={3} />;
  if (caps.isError) return <ErrorNotice message={errorMessage(caps.error, t("loadFailed"))} onRetry={() => void caps.refetch()} />;
  if (!caps.data.enabled) return <EmptyNotice icon={CalendarClockIcon}>{t("off")}</EmptyNotice>;
  if (manageOnly && !caps.data.canManage) return <EmptyNotice icon={LockKeyholeIcon}>{t("managersOnly")}</EmptyNotice>;
  return <>{children(caps.data)}</>;
}
