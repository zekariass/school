"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { UserPlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { SelectField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { useSchool } from "@/components/school/school-context";
import { Input } from "@/components/ui/input";
import { ApiRequestError } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import { attemptFor, keepAttemptAfter, type Attempt } from "@/lib/console/idempotency";
import { appointReviewer, lpk } from "@/lib/lesson-plans/queries";
import { alreadyAppointed, buildReviewerBody, emptyReviewerForm, reviewerProblem, type ReviewerForm } from "@/lib/lesson-plans/setup";
import type { LessonPlanReviewer } from "@/lib/lesson-plans/types";
import { useDebounced } from "@/lib/school/use-debounced";
import { useStaffChoices, useSubjects } from "./use-lesson-plans";

/**
 * Appoint an active member of staff as a reviewer of one subject or of all (a head of department). The people are the school's
 * staff list; the API decides who may be appointed and its sentence is shown as it is.
 */
export function ReviewerDialog({ current, onClose }: { current: readonly LessonPlanReviewer[]; onClose: () => void }) {
  const t = useTranslations("school.lessonPlans.setup.reviewerDialog");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const [form, setForm] = useState<ReviewerForm>(emptyReviewerForm);
  const [search, setSearch] = useState("");
  const [showProblem, setShowProblem] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const attempt = useRef<Attempt | null>(null);
  const q = useDebounced(search.trim());
  const staff = useStaffChoices(q);
  const subjects = useSubjects();

  const save = useMutation({
    gcTime: 0,
    mutationFn: () => {
      const body = buildReviewerBody(form);
      attempt.current = attemptFor(attempt.current, JSON.stringify(body));
      return appointReviewer(school.id, body, attempt.current.key);
    },
    onSuccess: async () => {
      attempt.current = null;
      await queryClient.invalidateQueries({ queryKey: lpk.reviewers(school.id) });
      toast.success(t("done"));
      onClose();
    },
    onError: (caught) => {
      if (!keepAttemptAfter(caught instanceof ApiRequestError ? caught.status : undefined)) attempt.current = null;
      setError(errorMessage(caught, t("failed")));
    },
  });

  const duplicate = form.userId !== "" && alreadyAppointed(current, form);
  const problem = reviewerProblem(form);

  return (
    <FormDialog
      icon={UserPlusIcon}
      title={t("title")}
      description={t("help")}
      submitLabel={t("submit")}
      pending={save.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (problem || duplicate) {
          setShowProblem(true);
          return;
        }
        save.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("search")}>
        {(props) => <Input {...props} type="search" value={search} onChange={(e) => setSearch(e.target.value)} autoComplete="off" />}
      </FormField>
      <SelectField
        label={t("person")}
        value={form.userId}
        onChange={(userId) => setForm((prev) => ({ ...prev, userId }))}
        placeholder={staff.isPending ? t("loading") : t("choose")}
        options={(staff.data?.items ?? []).map((s) => ({ value: s.userId, label: s.jobTitle ? `${s.displayName} · ${s.jobTitle}` : s.displayName }))}
        hint={staff.data && staff.data.items.length === 0 ? t("none") : undefined}
        error={showProblem && problem ? t("personRequired") : showProblem && duplicate ? t("exists") : null}
      />
      <SelectField
        label={t("subject")}
        value={form.subjectId}
        onChange={(subjectId) => setForm((prev) => ({ ...prev, subjectId }))}
        noneLabel={t("everySubject")}
        hint={t("subjectHint")}
        options={(subjects.data ?? []).filter((s) => s.active).map((s) => ({ value: s.id, label: s.name }))}
      />
    </FormDialog>
  );
}
