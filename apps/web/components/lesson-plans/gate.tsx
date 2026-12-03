"use client";

import { NotebookPenIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import type { Capabilities } from "@/lib/lesson-plans/types";
import { useCapabilities } from "./use-lesson-plans";

/**
 * Shows its children only when the API says the school has lesson planning on (the feature ships off). Menus already hide the
 * link: this covers typed addresses. Once the answer is known it is not dropped because a later re-read failed, so a form
 * below keeps what was typed.
 */
export function LessonPlansGate({ children }: { children: (caps: Capabilities) => React.ReactNode }) {
  const t = useTranslations("school.lessonPlans.gate");
  const caps = useCapabilities();
  if (!caps.data) {
    return caps.isError ? <ErrorNotice message={errorMessage(caps.error, t("loadFailed"))} onRetry={() => void caps.refetch()} /> : <LoadingRows rows={3} />;
  }
  if (!caps.data.enabled) return <EmptyNotice icon={NotebookPenIcon}>{t("off")}</EmptyNotice>;
  return <>{children(caps.data)}</>;
}
