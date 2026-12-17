"use client";

import { useMutation, useQueryClient } from "@tanstack/react-query";
import { MegaphoneIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useRef, useState } from "react";
import { toast } from "sonner";
import { FormDialog } from "@/components/school/form-dialog";
import { errorMessage } from "@/lib/console/errors";
import { newIdempotencyKey } from "@/lib/console/idempotency";
import { parseGateError, type PortfolioGateError } from "@/lib/portfolio/consent-error";
import { pfk, shareItemToStory, type PortfolioItem } from "@/lib/portfolio/queries";
import { GateNotice } from "./gate-notice";

/**
 * Sharing an approved item to the class story (U-26, rule book P6). The dialog says plainly what is shared (the title and
 * the pictures, as copies on the class feed that the class's families see) and nothing else. The consent gate's refusals are
 * the portfolio's own codes: a child without media consent is named (names only for a teacher who sees the roster) and the
 * dialog stays open; with nobody else tagged the API asks for the sharer's statement, shown as the checkbox of `GateNotice`.
 * A retried share keeps its `Idempotency-Key` while the statement is unchanged.
 */
export function ShareDialog({ item, onClose }: { item: PortfolioItem; onClose: () => void }) {
  const t = useTranslations("school.portfolio.share");
  const queryClient = useQueryClient();
  const [gate, setGate] = useState<PortfolioGateError | null>(null);
  const [confirmed, setConfirmed] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const key = useRef<{ confirmed: boolean; key: string } | null>(null);

  const share = useMutation({
    gcTime: 0,
    mutationFn: () => {
      if (key.current?.confirmed !== confirmed) key.current = { confirmed, key: newIdempotencyKey() };
      return shareItemToStory(item.schoolId, item.id, confirmed, key.current.key);
    },
    onSuccess: async () => {
      await queryClient.invalidateQueries({ queryKey: pfk.all });
      toast.success(t("done"));
      onClose();
    },
    onError: (caught) => {
      const refused = parseGateError(caught);
      setGate(refused);
      setError(refused ? null : errorMessage(caught, t("failed")));
    },
  });

  const needsConfirmation = gate?.kind === "confirmation_required";
  return (
    <FormDialog
      title={t("title")}
      description={t("body")}
      icon={MegaphoneIcon}
      submitLabel={t("submit")}
      pending={share.isPending}
      error={error}
      onSubmit={() => {
        setError(null);
        if (needsConfirmation && !confirmed) {
          setError(t("confirmFirst"));
          return;
        }
        share.mutate();
      }}
      onClose={onClose}
    >
      <ul className="flex list-disc flex-col gap-1 ps-5 text-sm" data-testid="portfolio-share-what">
        <li>{t("whatTitle")}</li>
        <li>{t("whatPictures")}</li>
        <li>{t("whatNot")}</li>
      </ul>
      {gate ? <GateNotice error={gate} audience="sharer" confirmed={confirmed} onConfirmChange={setConfirmed} disabled={share.isPending} /> : null}
    </FormDialog>
  );
}
