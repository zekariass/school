"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CalendarPlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { FormField } from "@/components/console/form-field";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { Link } from "@/i18n/navigation";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { lessonPlanPath } from "@/lib/lesson-plans/paths";
import { weekOf } from "@/lib/lesson-plans/plan";
import { lpk, planWeek } from "@/lib/lesson-plans/queries";
import type { WeekResult } from "@/lib/lesson-plans/types";
import { localDateIn } from "@/lib/timetable/week";
import { TemplateChoice } from "./template-field";

/**
 * "Plan this week": the API makes one empty daily draft for every lesson of the week that the person leads in the published
 * timetable and has no plan yet (safe to repeat). The dialog then says what it made and links to each draft.
 */
export function WeekDialog({ onClose }: { onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.week");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const formatDate = useFormatDate();
  const [date, setDate] = useState(() => localDateIn(school.timezone, new Date()));
  const [templateId, setTemplateId] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [result, setResult] = useState<WeekResult | null>(null);
  const key = useRef<{ fingerprint: string; key: string } | null>(null);
  const week = weekOf(date);

  const make = useMutation({
    gcTime: 0,
    mutationFn: (weekStart: string) => {
      const body = { weekStart, ...(templateId ? { templateId } : {}) };
      const fingerprint = JSON.stringify(body);
      if (!key.current || key.current.fingerprint !== fingerprint) key.current = { fingerprint, key: newIdempotencyKey() };
      return planWeek(school.id, body, key.current.key);
    },
    onSuccess: async (made) => {
      key.current = null;
      setResult(made);
      await queryClient.invalidateQueries({ queryKey: lpk.lists(school.id) });
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={CalendarPlusIcon}
      submitLabel={result ? t("done") : t("submit")}
      pending={make.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (result) onClose();
        else if (week) make.mutate(week.from);
      }}
      onClose={onClose}
      hideCancel={result !== null}
      className="sm:max-w-xl"
    >
      {result ? (
        <div role="status" className="flex flex-col gap-3" data-testid="lesson-plan-week-result">
          {result.lessons === 0 ? (
            <p>{t("noLessons")}</p>
          ) : (
            <p>{t("summary", { created: result.created.length, planned: result.alreadyPlanned, lessons: result.lessons })}</p>
          )}
          {result.created.length > 0 ? (
            <ul className="flex max-h-72 flex-col gap-1.5 overflow-y-auto">
              {result.created.map((plan) => (
                <li key={plan.id}>
                  <Link href={lessonPlanPath(school.slug, plan.id)} className="flex min-h-11 flex-col justify-center rounded-xl border px-3 py-2 hover:bg-muted">
                    <span className="text-sm font-semibold">{plan.title}</span>
                    <span className="text-xs text-muted-foreground">{formatDate(plan.planDate)}</span>
                  </Link>
                </li>
              ))}
            </ul>
          ) : null}
        </div>
      ) : (
        <div className="flex flex-col gap-4">
          <FormField label={t("week")} hint={week ? t("weekRange", { from: formatDate(week.from), to: formatDate(week.to) }) : t("weekHint")}>
            {(props) => <Input {...props} type="date" value={date} onChange={(e) => setDate(e.target.value)} data-testid="lesson-plan-week-date" />}
          </FormField>
          <TemplateChoice level="DAILY" value={templateId} onChange={setTemplateId} />
        </div>
      )}
    </FormDialog>
  );
}
