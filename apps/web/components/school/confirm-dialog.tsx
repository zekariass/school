"use client";

import { CircleHelpIcon, TriangleAlertIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogIcon,
  DialogTitle,
} from "@/components/ui/dialog";
import { Notice } from "@/components/ui/notice";

/** "Are you sure?" for destructive or hard-to-undo actions. */
export function ConfirmDialog({
  title,
  description,
  confirmLabel,
  destructive = true,
  pending,
  error,
  onConfirm,
  onClose,
  hideCancel = false,
}: {
  title: string;
  description: string;
  confirmLabel: string;
  destructive?: boolean;
  pending?: boolean;
  error?: string | null;
  onConfirm: () => void;
  onClose: () => void;
  /** A notice that only needs acknowledging (a finished result): one button, no Cancel beside it. */
  hideCancel?: boolean;
}) {
  const t = useTranslations("console");
  return (
    <Dialog open onOpenChange={(open) => !open && !pending && onClose()}>
      <DialogContent>
        <div className="mb-1 flex items-start gap-3">
          <DialogIcon icon={destructive ? TriangleAlertIcon : CircleHelpIcon} tone={destructive ? "danger" : "brand"} />
          <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
            <DialogTitle>{title}</DialogTitle>
            <DialogDescription>{description}</DialogDescription>
          </DialogHeader>
        </div>
        {error ? (
          <Notice tone="danger" role="alert">
            {error}
          </Notice>
        ) : null}
        <DialogFooter>
          {hideCancel ? null : (
            <Button variant="outline" onClick={onClose} disabled={pending}>
              {t("cancel")}
            </Button>
          )}
          <Button variant={destructive ? "destructive" : "default"} onClick={onConfirm} disabled={pending}>
            {confirmLabel}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  );
}
