"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { KeyRoundIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogIcon, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import { exk } from "@/lib/exams/staff/keys";
import { newAccessCode, removeAccessCode } from "@/lib/exams/staff/sitting-queries";

/**
 * The access code of a sitting. The API returns a new one once; it is held in this component's state only and is gone when
 * the dialog is closed: never in the query cache, storage, the address or a log.
 */
export function AccessCodeControls({
  schoolId,
  classId,
  quizId,
  codeSet,
  canCreate,
  canRemove,
}: {
  schoolId: string;
  classId: string;
  quizId: string;
  codeSet: boolean;
  canCreate: boolean;
  canRemove: boolean;
}) {
  const t = useTranslations("school.exams.code");
  const queryClient = useQueryClient();
  const [asking, setAsking] = useState<"replace" | "remove" | null>(null);
  const [code, setCode] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const refresh = () => queryClient.invalidateQueries({ queryKey: exk.sitting(schoolId, quizId) });

  const create = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      // The code goes into state here and not into the mutation's result.
      setCode((await newAccessCode(schoolId, classId, quizId)).code);
    },
    onSuccess: async () => {
      setAsking(null);
      await refresh();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });
  const remove = useMutation({
    gcTime: 0,
    mutationFn: () => removeAccessCode(schoolId, classId, quizId),
    onSuccess: async () => {
      setAsking(null);
      toast.success(t("removed"));
      await refresh();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <div className="flex flex-col gap-2" data-testid="access-code">
      <p className="text-sm">{t(codeSet ? "set" : "notSet")}</p>
      <div className="flex flex-wrap gap-2">
        {canCreate ? (
          <Button
            type="button"
            variant="outline"
            disabled={create.isPending}
            onClick={() => {
              setError(null);
              if (codeSet) setAsking("replace");
              else create.mutate();
            }}
            data-testid="access-code-new"
          >
            <KeyRoundIcon aria-hidden />
            {t(codeSet ? "replace" : "create")}
          </Button>
        ) : null}
        {canRemove ? (
          <Button
            type="button"
            variant="ghost"
            onClick={() => {
              setError(null);
              setAsking("remove");
            }}
          >
            {t("remove")}
          </Button>
        ) : null}
      </div>
      {error && asking === null ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {error}
        </p>
      ) : null}
      {asking ? (
        <ConfirmDialog
          title={t(asking === "replace" ? "replaceTitle" : "removeTitle")}
          description={t(asking === "replace" ? "replaceBody" : "removeBody")}
          confirmLabel={t(asking === "replace" ? "replace" : "remove")}
          pending={create.isPending || remove.isPending}
          error={error}
          onConfirm={() => {
            setError(null);
            if (asking === "replace") create.mutate();
            else remove.mutate();
          }}
          onClose={() => setAsking(null)}
        />
      ) : null}
      {code ? (
        <Dialog open onOpenChange={(open) => !open && setCode(null)}>
          <DialogContent>
            <div className="mb-1 flex items-start gap-3">
              <DialogIcon icon={KeyRoundIcon} />
              <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
                <DialogTitle>{t("title")}</DialogTitle>
                <DialogDescription>{t("once")}</DialogDescription>
              </DialogHeader>
            </div>
            <p dir="ltr" className="rounded-2xl bg-muted p-4 text-center font-mono text-4xl font-bold tracking-widest select-all" data-testid="access-code-value">
              {code}
            </p>
            <DialogFooter>
              <Button type="button" onClick={() => setCode(null)}>
                {t("done")}
              </Button>
            </DialogFooter>
          </DialogContent>
        </Dialog>
      ) : null}
    </div>
  );
}
