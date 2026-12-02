"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { BanIcon, SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { toast } from "sonner";
import { FormField } from "@/components/console/form-field";
import { CheckboxField } from "@/components/school/fields";
import { FormDialog } from "@/components/school/form-dialog";
import { Textarea } from "@/components/ui/textarea";
import { errorMessage } from "@/lib/console/errors";
import { MAX_REASON } from "@/lib/library/form";
import { lk, publishResource, takeDownResource } from "@/lib/library/queries";
import type { LibraryResource } from "@/lib/library/types";

/**
 * Publish: shares the resource with the audience of its access rules. The rights attestation (spec section 35) is asked for
 * here when the resource does not carry one yet; a resource that does is published with one click of the button.
 */
export function PublishDialog({ schoolId, resource, onClose }: { schoolId: string; resource: LibraryResource; onClose: () => void }) {
  const t = useTranslations("school.library.publish");
  const tf = useTranslations("school.library.form");
  const queryClient = useQueryClient();
  const [rights, setRights] = useState(false);
  const [showProblem, setShowProblem] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const needsRights = !resource.rightsConfirmed;

  const publish = useMutation({
    gcTime: 0,
    mutationFn: () => publishResource(schoolId, resource.id, needsRights ? rights : undefined),
    onSuccess: async () => {
      toast.success(t("done"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={SendIcon}
      submitLabel={t("submit")}
      pending={publish.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (needsRights && !rights) {
          setShowProblem(true);
          return;
        }
        publish.mutate();
      }}
      onClose={onClose}
    >
      <div className="flex flex-col gap-3" data-testid="library-publish">
        {needsRights ? (
          <div className="rounded-2xl border p-3">
            <p className="text-sm font-semibold">{tf("rightsTitle")}</p>
            <CheckboxField label={tf("rights")} hint={tf("rightsHint")} checked={rights} onChange={setRights} />
            {showProblem && !rights ? (
              <p role="alert" className="ps-8 text-sm font-medium text-destructive">
                {t("rightsRequired")}
              </p>
            ) : null}
          </div>
        ) : (
          <p className="text-sm text-muted-foreground">{t("rightsKept")}</p>
        )}
      </div>
    </FormDialog>
  );
}

/** A library manager takes a resource down with a reason: hidden from every audience, kept for its owner and the managers. */
export function TakedownDialog({ schoolId, resource, onClose }: { schoolId: string; resource: LibraryResource; onClose: () => void }) {
  const t = useTranslations("school.library.takedown");
  const queryClient = useQueryClient();
  const [reason, setReason] = useState("");
  const [showProblem, setShowProblem] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const trimmed = reason.trim();
  const tooLong = [...trimmed].length > MAX_REASON;

  const takeDown = useMutation({
    gcTime: 0,
    mutationFn: () => takeDownResource(schoolId, resource.id, trimmed),
    onSuccess: async () => {
      toast.success(t("done"));
      await queryClient.invalidateQueries({ queryKey: lk.all });
      onClose();
    },
    onError: (caught) => setError(errorMessage(caught, t("failed"))),
  });

  return (
    <FormDialog
      title={t("title")}
      description={t("help")}
      icon={BanIcon}
      submitLabel={t("submit")}
      pending={takeDown.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (!trimmed || tooLong) {
          setShowProblem(true);
          return;
        }
        takeDown.mutate();
      }}
      onClose={onClose}
    >
      <FormField label={t("reason")} hint={t("reasonHint", { max: MAX_REASON })} error={showProblem ? (tooLong ? t("reasonTooLong", { max: MAX_REASON }) : !trimmed ? t("reasonRequired") : null) : null}>
        {(props) => <Textarea {...props} rows={4} value={reason} onChange={(e) => setReason(e.target.value)} data-testid="library-takedown-reason" />}
      </FormField>
    </FormDialog>
  );
}
