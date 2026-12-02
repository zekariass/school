"use client";

import { FileTextIcon, Trash2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ImageUploader } from "@/components/media/image-uploader";
import { MediaImage } from "@/components/media/media-image";
import { Button } from "@/components/ui/button";
import { MAX_FILES } from "@/lib/assignments/view";

export interface FieldFile {
  mediaId: string;
  kind: string;
}

/**
 * The files of an assignment (purpose ASSIGNMENT, set by a teacher) or of a hand-in (purpose SUBMISSION): upload, preview and
 * remove. The upload is private to the uploader until it is attached; a document is checked before it is ready ("Checking the
 * file…") and one that is refused is only "This file could not be accepted" (both come from the shared uploader). Photos
 * show a small rendition; a PDF shows a file chip.
 */
export function FileField({
  schoolId,
  purpose,
  legend,
  files,
  onChange,
  allowedMimeTypes,
  disabled,
  testId,
}: {
  schoolId: string;
  purpose: "ASSIGNMENT" | "SUBMISSION";
  legend: string;
  files: readonly FieldFile[];
  onChange: (files: FieldFile[]) => void;
  allowedMimeTypes: readonly string[];
  disabled?: boolean;
  testId?: string;
}) {
  const t = useTranslations("school.assignments.fileField");
  return (
    <fieldset className="flex flex-col gap-3" disabled={disabled} data-testid={testId ?? "assignment-file-field"}>
      <legend className="text-sm font-medium">{legend}</legend>
      {files.length > 0 ? (
        <ul className="flex flex-wrap gap-3">
          {files.map((file, index) => (
            <li key={file.mediaId} className="flex w-28 flex-col gap-1" data-testid="assignment-field-file">
              <span className="grid size-28 place-items-center overflow-hidden rounded-xl bg-muted">
                {file.kind === "IMAGE" ? (
                  <MediaImage mediaId={file.mediaId} variant="THUMB" alt={t("fileAlt", { number: index + 1 })} width={112} height={112} className="size-full object-cover" />
                ) : (
                  <span className="flex flex-col items-center gap-1 text-xs font-medium text-muted-foreground">
                    <FileTextIcon className="size-8" aria-hidden />
                    {t("pdf")}
                  </span>
                )}
              </span>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                onClick={() => onChange(files.filter((f) => f.mediaId !== file.mediaId))}
                aria-label={t("removeFile", { number: index + 1 })}
                data-testid="assignment-field-remove"
              >
                <Trash2Icon aria-hidden />
                {t("remove")}
              </Button>
            </li>
          ))}
        </ul>
      ) : null}
      {files.length < MAX_FILES ? (
        <ImageUploader
          purpose={purpose}
          context={{ type: "SCHOOL", id: schoolId }}
          hasImage={false}
          disabled={disabled}
          allowedMimeTypes={allowedMimeTypes}
          labels={{ choose: t("add"), change: t("add"), remove: t("remove") }}
          onUploaded={async (mediaId, media) => onChange([...files, { mediaId, kind: media.kind === "IMAGE" ? "IMAGE" : "DOCUMENT" }])}
        />
      ) : (
        <p className="text-sm text-muted-foreground">{t("limit", { max: MAX_FILES })}</p>
      )}
    </fieldset>
  );
}
