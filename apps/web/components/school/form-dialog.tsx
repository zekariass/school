"use client";

import { AlertCircleIcon, Loader2Icon, type LucideIcon } from "lucide-react";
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
import { cn } from "@/lib/utils";

/**
 * A modal form: title, fields, the API's problem inline, Cancel and a submit button.
 * `onSubmit` runs only when the browser's own checks pass (forms use `noValidate`, so
 * pages validate themselves and show messages next to the fields).
 */
export function FormDialog({
  title,
  description,
  icon,
  submitLabel,
  pending,
  error,
  onSubmit,
  onClose,
  hideCancel = false,
  cancelLabel,
  className,
  children,
}: {
  title: string;
  description?: string;
  /** The dialog's icon, in a soft tile beside the title. */
  icon?: LucideIcon;
  submitLabel?: string;
  pending?: boolean;
  error?: string | null;
  onSubmit: () => void;
  onClose: () => void;
  /** Leaves out Cancel where there is nothing to cancel (a dialog that only shows a result and ends with its one button). */
  hideCancel?: boolean;
  /** Wording of the dismiss button when "Cancel" would sit next to a confirm button that also says cancel (a lesson). */
  cancelLabel?: string;
  className?: string;
  children: React.ReactNode;
}) {
  const t = useTranslations("console");
  return (
    <Dialog open onOpenChange={(open) => !open && !pending && onClose()}>
      <DialogContent className={cn("max-h-[90dvh] overflow-y-auto", className)}>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            onSubmit();
          }}
        >
          <div className="mb-1 flex items-start gap-3">
            {icon ? <DialogIcon icon={icon} /> : null}
            <DialogHeader className="min-w-0 flex-1 justify-center self-stretch">
              <DialogTitle>{title}</DialogTitle>
              {description ? <DialogDescription>{description}</DialogDescription> : null}
            </DialogHeader>
          </div>
          {children}
          {error ? (
            <p role="alert" className="flex items-start gap-2 rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              <AlertCircleIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
              {error}
            </p>
          ) : null}
          <DialogFooter>
            {hideCancel ? null : (
              <Button type="button" variant="outline" onClick={onClose} disabled={pending}>
                {cancelLabel ?? t("cancel")}
              </Button>
            )}
            <Button type="submit" disabled={pending}>
              {pending ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : null}
              {pending ? t("saving") : (submitLabel ?? t("save"))}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
