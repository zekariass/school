"use client";

import { HeartIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { useSavedIds, useToggleSaved } from "./use-saved";

/**
 * The heart of a tutor: saved or not, from the saved list the API keeps (`/tutoring/saved-tutors`). `labelled` is the profile's
 * "Save" button, the icon-only form sits on a card. While a change is on its way the button already shows the new state; a
 * refusal (the limit of 200, a tutor who is no longer listed) is the API's own sentence beside the button.
 */
export function SaveTutorButton({ tutorId, name, labelled = false, className }: { tutorId: string; name: string; labelled?: boolean; className?: string }) {
  const t = useTranslations("tutoring.save");
  const problemText = useProblemText();
  const saved = useSavedIds();
  const toggle = useToggleSaved(tutorId);
  const isSaved = toggle.isPending ? toggle.variables === true : saved.ids.has(tutorId);
  const label = isSaved ? t("remove", { name }) : t("save", { name });

  return (
    <span className={cn("inline-flex flex-col items-start gap-1", className)}>
      <Button
        type="button"
        variant={labelled ? "outline" : "ghost"}
        size={labelled ? "default" : "icon"}
        className={labelled ? "min-h-11" : "size-11"}
        aria-pressed={isSaved}
        aria-label={labelled ? undefined : label}
        disabled={toggle.isPending}
        onClick={() => toggle.mutate(!isSaved)}
        data-testid="save-tutor"
      >
        <HeartIcon className={cn("size-5", isSaved && "fill-primary text-primary")} aria-hidden />
        {labelled ? (isSaved ? t("saved") : t("saveShort")) : null}
      </Button>
      {toggle.isError ? (
        <span role="alert" className="max-w-56 text-xs font-medium text-destructive">
          {problemText(toggle.error, t("failed"))}
        </span>
      ) : null}
    </span>
  );
}
