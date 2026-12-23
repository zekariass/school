"use client";

import { FileTextIcon, Loader2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { MediaImage } from "@/components/media/media-image";
import { Button } from "@/components/ui/button";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "@/components/ui/dialog";
import { errorMessage } from "@/lib/console/errors";
import { fetchOriginalUrl } from "@/lib/media/queries";
import type { AssignmentFile } from "@/lib/assignments/types";
import { documentFiles, imageFiles } from "@/lib/assignments/view";

/**
 * The files of an assignment or of a hand-in, exactly as the API sent them (only files that are READY are ever listed:
 * a document still being checked or one that was rejected is never in the answer). Pictures use the small rendition and open
 * larger on request; a PDF opens in a new tab through a short-lived signed link that is used once and never kept.
 */
export function FilesView({ files, label }: { files: readonly AssignmentFile[]; label: string }) {
  const t = useTranslations("school.assignments.files");
  const [open, setOpen] = useState<number | null>(null);
  const images = imageFiles(files);
  const documents = documentFiles(files);
  if (files.length === 0) return null;

  return (
    <div className="flex flex-col gap-3" data-testid="assignment-files">
      <p className="text-sm font-medium">{label}</p>
      {images.length > 0 ? (
        <ul className="grid grid-cols-2 gap-2 sm:grid-cols-3" aria-label={t("pictures", { count: images.length })}>
          {images.map((file, index) => (
            <li key={file.mediaId}>
              <button
                type="button"
                onClick={() => setOpen(index)}
                aria-label={t("open", { number: index + 1, total: images.length })}
                className="block aspect-square w-full overflow-hidden rounded-xl bg-muted focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
                data-testid="assignment-picture"
              >
                <MediaImage mediaId={file.mediaId} variant="SMALL" alt={t("alt", { number: index + 1, total: images.length })} width={file.width ?? 400} height={file.height ?? 400} className="size-full object-cover" />
              </button>
            </li>
          ))}
        </ul>
      ) : null}
      {documents.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {documents.map((file, index) => (
            <DocumentRow key={file.mediaId} file={file} number={index + 1} total={documents.length} />
          ))}
        </ul>
      ) : null}
      {open !== null && images[open] ? (
        <Dialog open onOpenChange={(next) => !next && setOpen(null)}>
          <DialogContent className="max-h-[92dvh] overflow-auto sm:max-w-3xl">
            <DialogTitle className="sr-only">{t("viewer")}</DialogTitle>
            <DialogDescription className="sr-only">{t("alt", { number: open + 1, total: images.length })}</DialogDescription>
            <MediaImage
              mediaId={images[open].mediaId}
              variant="MEDIUM"
              alt={t("alt", { number: open + 1, total: images.length })}
              width={images[open].width ?? 1024}
              height={images[open].height ?? 768}
              className="mx-auto max-h-[75dvh] w-auto max-w-full rounded-lg object-contain"
            />
          </DialogContent>
        </Dialog>
      ) : null}
    </div>
  );
}

function DocumentRow({ file, number, total }: { file: AssignmentFile; number: number; total: number }) {
  const t = useTranslations("school.assignments.files");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);

  async function openDocument() {
    setBusy(true);
    setProblem(null);
    try {
      const signed = await fetchOriginalUrl(file.mediaId);
      window.open(signed.url, "_blank", "noopener,noreferrer");
    } catch (error) {
      setProblem(errorMessage(error, t("openFailed")));
    } finally {
      setBusy(false);
    }
  }

  return (
    <li className="flex flex-col gap-1" data-testid="assignment-document">
      <div className="flex items-center gap-3 rounded-xl border p-3">
        <FileTextIcon className="size-8 shrink-0 text-muted-foreground" aria-hidden />
        <span className="min-w-0 flex-1 text-sm font-medium">{t("document", { number, total })}</span>
        <Button type="button" variant="outline" size="sm" onClick={() => void openDocument()} disabled={busy} data-testid="assignment-document-open">
          {busy ? <Loader2Icon className="size-4 animate-spin motion-reduce:animate-none" aria-hidden /> : null}
          {t("openDocument")}
        </Button>
      </div>
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem}
        </p>
      ) : null}
    </li>
  );
}
