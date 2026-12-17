"use client";

import { HeartIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useProblemText } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { cn } from "@/lib/utils";
import { useToggleSaved } from "./use-saved";

/**
 * The heart of a tutor. `saved` is the flag the API sends on every card and profile; the button shows it, and after a change shows
 * the new state at once (and keeps it while the card in hand still carries the old flag: a search is never asked again just for a
 * heart, searches are counted). `labelled` is the profile's "Save" button, the icon-only form sits on a card. A refusal (the limit
 * of 200, a tutor who is no longer listed) is the API's own sentence beside the button.
 */
export function SaveTutorButton({ tutorId, name, saved, labelled = false, className }: { tutorId: string; name: string; saved: boolean | undefined; labelled?: boolean; className?: string }) {
  const t = useTranslations("tutoring.save");
  const problemText = useProblemText();
  const toggle = useToggleSaved(tutorId);
  // The state after the last change, valid only against the flag it was made over.
  const [changed, setChanged] = useState<{ over: boolean; to: boolean } | null>(null);
  const flag = saved === true;
  const isSaved = toggle.isPending ? toggle.variables === true : changed && changed.over === flag ? changed.to : flag;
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
        onClick={() => toggle.mutate(!isSaved, { onSuccess: () => setChanged({ over: flag, to: !isSaved }) })}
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
