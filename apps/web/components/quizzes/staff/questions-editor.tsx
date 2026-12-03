"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Loader2Icon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { toast } from "sonner";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { qzk } from "@/lib/quizzes/keys";
import { moveItem } from "@/lib/quizzes/move";
import { putQuestions } from "@/lib/quizzes/staff/queries";
import { draftFromQuestion, emptyQuestion, MAX_QUESTIONS, questionProblems, questionRequest, type QuestionDraft } from "@/lib/quizzes/staff/question-form";
import type { QuizDetail } from "@/lib/quizzes/staff/types";
import { QuestionEditor } from "./question-editor";

/**
 * The questions of a draft quiz, edited as a whole list and saved in one call. The drafts (with their keys) live in this
 * component only; the page warns before it is closed with changes that are not saved.
 */
export function QuestionsEditor({
  schoolId,
  classId,
  quiz,
  onDirtyChange,
}: {
  schoolId: string;
  classId: string;
  quiz: QuizDetail;
  onDirtyChange: (dirty: boolean) => void;
}) {
  const t = useTranslations("school.quizzes.questions");
  const queryClient = useQueryClient();
  const [saved, setSaved] = useState<QuestionDraft[]>(() => quiz.questions.map(draftFromQuestion));
  const [drafts, setDrafts] = useState<QuestionDraft[]>(saved);
  const [showProblems, setShowProblems] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const dirty = drafts !== saved && JSON.stringify(drafts) !== JSON.stringify(saved);

  useEffect(() => {
    onDirtyChange(dirty);
    if (!dirty) return;
    const leaving = (event: BeforeUnloadEvent) => event.preventDefault();
    window.addEventListener("beforeunload", leaving);
    return () => {
      window.removeEventListener("beforeunload", leaving);
      onDirtyChange(false);
    };
  }, [dirty, onDirtyChange]);

  const save = useMutation({
    gcTime: 0,
    mutationFn: () =>
      putQuestions(
        schoolId,
        classId,
        quiz.id,
        drafts.map((d) => questionRequest(d)),
      ),
    onSuccess: async (result) => {
      const next = result.questions.map(draftFromQuestion);
      setSaved(next);
      setDrafts(next);
      setShowProblems(false);
      toast.success(t("saved"));
      await queryClient.invalidateQueries({ queryKey: qzk.classAll(schoolId, classId) });
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  const invalid = drafts.some((d) => questionProblems(d).length > 0);

  return (
    <div className="flex flex-col gap-3" data-testid="questions-editor">
      {drafts.length === 0 ? <p className="text-muted-foreground">{t("empty")}</p> : null}
      <ol className="flex flex-col gap-3">
        {drafts.map((draft, index) => (
          <QuestionEditor
            key={draft.uid}
            draft={draft}
            index={index}
            total={drafts.length}
            showProblems={showProblems}
            onChange={(next) => setDrafts((prev) => prev.map((d) => (d.uid === draft.uid ? next : d)))}
            onMove={(delta) => setDrafts((prev) => moveItem(prev, index, delta))}
            onRemove={() => setDrafts((prev) => prev.filter((d) => d.uid !== draft.uid))}
          />
        ))}
      </ol>
      {showProblems && invalid ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {t("needsAttention")}
        </p>
      ) : null}
      {error ? (
        <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      <div className="flex flex-wrap items-center gap-2">
        <Button type="button" variant="outline" disabled={drafts.length >= MAX_QUESTIONS} onClick={() => setDrafts((prev) => [...prev, emptyQuestion()])} data-testid="question-add">
          <PlusIcon aria-hidden />
          {t("add")}
        </Button>
        <span role="status" className="ms-auto text-sm text-muted-foreground">
          {dirty ? t("unsaved") : ""}
        </span>
        {dirty ? (
          <Button
            type="button"
            variant="ghost"
            disabled={save.isPending}
            onClick={() => {
              setDrafts(saved);
              setShowProblems(false);
              setError(null);
            }}
          >
            {t("discard")}
          </Button>
        ) : null}
        <Button
          type="button"
          disabled={!dirty || save.isPending}
          onClick={() => {
            setError(null);
            if (invalid) {
              setShowProblems(true);
              return;
            }
            save.mutate();
          }}
          data-testid="questions-save"
        >
          {save.isPending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
          {t("save")}
        </Button>
      </div>
    </div>
  );
}
