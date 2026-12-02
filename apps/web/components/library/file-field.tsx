"use client";

import { FileTextIcon, Trash2Icon, Volume2Icon } from "lucide-react";
import { useTranslations } from "next-intl";
import { ImageUploader } from "@/components/media/image-uploader";
import { MediaImage } from "@/components/media/media-image";
import { Button } from "@/components/ui/button";
import type { FormFile } from "@/lib/library/form";

/**
 * The one file of a resource (purpose LIBRARY, context SCHOOL): upload, preview and remove. The file is private to the
 * uploader until the resource is saved; a document is checked before it is ready ("Checking the file…") and one that is
 * refused is only "This file could not be accepted" (both come from the shared uploader). A picture shows a small rendition;
 * a PDF or an audio file shows a chip.
 */
export function LibraryFileField({
  schoolId,
  file,
  onChange,
  allowedMimeTypes,
  disabled,
}: {
  schoolId: string;
  file: FormFile | null;
  onChange: (file: FormFile | null) => void;
  allowedMimeTypes: readonly string[];
  disabled?: boolean;
}) {
  const t = useTranslations("school.library.fileField");
  return (
    <fieldset className="flex flex-col gap-3" disabled={disabled} data-testid="library-file-field">
      <legend className="text-sm font-medium">{t("legend")}</legend>
      {file ? (
        <div className="flex items-center gap-3" data-testid="library-field-file">
          <span className="grid size-20 shrink-0 place-items-center overflow-hidden rounded-xl bg-muted text-muted-foreground">
            {file.kind === "IMAGE" ? (
              <MediaImage mediaId={file.mediaId} variant="THUMB" alt={t("pictureAlt")} width={80} height={80} className="size-full object-cover" />
            ) : file.kind === "AUDIO" ? (
              <span className="flex flex-col items-center gap-1 text-xs font-medium">
                <Volume2Icon className="size-7" aria-hidden />
                {t("audio")}
              </span>
            ) : (
              <span className="flex flex-col items-center gap-1 text-xs font-medium">
                <FileTextIcon className="size-7" aria-hidden />
                {t("document")}
              </span>
            )}
          </span>
          <Button type="button" variant="ghost" size="sm" onClick={() => onChange(null)} data-testid="library-field-remove">
            <Trash2Icon aria-hidden />
            {t("remove")}
          </Button>
        </div>
      ) : null}
      <ImageUploader
        purpose="LIBRARY"
        context={{ type: "SCHOOL", id: schoolId }}
        hasImage={false}
        disabled={disabled}
        allowedMimeTypes={allowedMimeTypes}
        labels={{ choose: file ? t("replace") : t("choose"), change: file ? t("replace") : t("choose"), remove: t("remove") }}
        onUploaded={async (mediaId, media) => onChange({ mediaId, kind: media.kind, mimeType: media.mimeType })}
      />
    </fieldset>
  );
}
