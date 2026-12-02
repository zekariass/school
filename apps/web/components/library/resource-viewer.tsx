"use client";

import { DownloadIcon, ExternalLinkIcon, FileTextIcon, Loader2Icon, PlayIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useDataSaver } from "@/components/data-saver";
import { MediaImage } from "@/components/media/media-image";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { fetchOriginalUrl } from "@/lib/media/queries";
import type { LibraryResource } from "@/lib/library/types";
import { fileKind, hostOf, resourceActions, safeExternalHref } from "@/lib/library/view";

/**
 * How a resource is read, from what the API sent: a picture in the viewer's rendition (MEDIUM; the data saver lowers it
 * and offers "Load full quality"), the first page of a PDF (the API's preview rendition, never the original), an audio file
 * played from a short-lived signed link, or a link to another site. Signed links are asked for when the person presses a
 * button, used once and never kept; the original of a document is signed only where the API allows it (`canDownload`).
 */
export function ResourceViewer({ resource, canManage }: { resource: LibraryResource; canManage: boolean }) {
  const t = useTranslations("school.library.viewer");
  const kind = fileKind(resource);
  const actions = resourceActions(resource, { canManage });
  return (
    <div className="flex flex-col gap-3" data-testid="library-viewer" data-kind={kind}>
      {kind === "IMAGE" && resource.media ? <PictureView resource={resource} /> : null}
      {kind === "PDF" && resource.media ? <PdfView resource={resource} /> : null}
      {kind === "AUDIO" && resource.media ? <AudioView mediaId={resource.media.id} canPlay={actions.download} /> : null}
      {kind === "LINK" ? <LinkView url={resource.externalUrl} /> : null}
      {actions.download && resource.media && kind !== "AUDIO" ? <DownloadButton mediaId={resource.media.id} /> : null}
      {kind === "FILE" && !actions.download && !resource.externalUrl ? <p className="text-sm text-muted-foreground">{t("noPreview")}</p> : null}
    </div>
  );
}

function PictureView({ resource }: { resource: LibraryResource }) {
  const t = useTranslations("school.library.viewer");
  const media = resource.media!;
  return (
    <div className="flex justify-center overflow-hidden rounded-2xl border bg-muted/30 p-2">
      <MediaImage
        mediaId={media.id}
        variant="MEDIUM"
        alt={t("pictureAlt")}
        width={media.width ?? 1024}
        height={media.height ?? 768}
        className="max-h-[75dvh] w-auto max-w-full rounded-lg object-contain"
      />
    </div>
  );
}

/**
 * The first page of a PDF as a picture (the "PDF_PREVIEW" rendition). Under the data saver it is loaded only when asked for.
 * Reading the rest needs the download, where the licence allows it.
 */
function PdfView({ resource }: { resource: LibraryResource }) {
  const t = useTranslations("school.library.viewer");
  const { saver, ready } = useDataSaver();
  const [asked, setAsked] = useState(false);
  const media = resource.media!;
  const hasPreview = media.variants.includes("PDF_PREVIEW");
  const show = hasPreview && ready && (!saver || asked);
  return (
    <div className="flex flex-col gap-2" data-testid="library-pdf">
      {show ? (
        <div className="flex justify-center overflow-hidden rounded-2xl border bg-muted/30 p-2">
          <MediaImage mediaId={media.id} variant="PDF_PREVIEW" alt={t("pdfAlt")} width={media.width ?? 900} height={media.height ?? 1200} className="max-h-[80dvh] w-auto max-w-full rounded-lg object-contain" />
        </div>
      ) : (
        <div className="flex items-center gap-3 rounded-2xl border p-4">
          <FileTextIcon className="size-8 shrink-0 text-muted-foreground" aria-hidden />
          <div className="min-w-0 flex-1 text-sm">
            <p className="font-medium">{t("pdfTitle")}</p>
            <p className="text-muted-foreground">{hasPreview ? t("saverHint") : t("noPreview")}</p>
          </div>
          {hasPreview && saver ? (
            <Button type="button" variant="outline" onClick={() => setAsked(true)} data-testid="library-pdf-show">
              {t("showPreview")}
            </Button>
          ) : null}
        </div>
      )}
      {show ? <p className="text-sm text-muted-foreground">{t("firstPageOnly")}</p> : null}
    </div>
  );
}

/** Fetches a one-time link to the file and opens it in a new tab. The link is never kept. */
export function DownloadButton({ mediaId }: { mediaId: string }) {
  const t = useTranslations("school.library.viewer");
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  async function download() {
    setBusy(true);
    setProblem(null);
    try {
      const signed = await fetchOriginalUrl(mediaId);
      window.open(signed.url, "_blank", "noopener,noreferrer");
    } catch (error) {
      setProblem(errorMessage(error, t("downloadFailed")));
    } finally {
      setBusy(false);
    }
  }
  return (
    <div className="flex flex-col gap-1">
      <div>
        <Button type="button" variant="outline" onClick={() => void download()} disabled={busy} data-testid="library-download">
          {busy ? <Loader2Icon className="animate-spin motion-reduce:animate-none" aria-hidden /> : <DownloadIcon aria-hidden />}
          {t("download")}
        </Button>
      </div>
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem}
        </p>
      ) : null}
    </div>
  );
}

/**
 * An audio file is played from its original, which the API signs only for a downloadable resource (an audio file needs an open
 * licence). Nothing is fetched until "Play" is pressed (a data-saving default); the signed link lives in this component's
 * state only.
 */
function AudioView({ mediaId, canPlay }: { mediaId: string; canPlay: boolean }) {
  const t = useTranslations("school.library.viewer");
  const [url, setUrl] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  async function load() {
    setBusy(true);
    setProblem(null);
    try {
      setUrl((await fetchOriginalUrl(mediaId)).url);
    } catch (error) {
      setProblem(errorMessage(error, t("audioFailed")));
    } finally {
      setBusy(false);
    }
  }
  if (!canPlay) return <p className="text-sm text-muted-foreground">{t("audioNotShared")}</p>;
  return (
    <div className="flex flex-col gap-2 rounded-2xl border p-4" data-testid="library-audio">
      {url ? (
        <audio controls autoPlay src={url} preload="none" className="w-full" onError={() => { setUrl(null); setProblem(t("audioFailed")); }} />
      ) : (
        <div>
          <Button type="button" variant="outline" onClick={() => void load()} disabled={busy} data-testid="library-audio-play">
            {busy ? <Loader2Icon className="animate-spin motion-reduce:animate-none" aria-hidden /> : <PlayIcon aria-hidden />}
            {t("play")}
          </Button>
        </div>
      )}
      {problem ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {problem}
        </p>
      ) : null}
    </div>
  );
}

/** A link resource: the host it leads to and a button that opens it in a new tab, with the reminder that it is another site. */
function LinkView({ url }: { url: string | undefined }) {
  const t = useTranslations("school.library.viewer");
  const href = safeExternalHref(url);
  if (!href) return <p className="text-sm text-muted-foreground">{t("linkInvalid")}</p>;
  return (
    <div className="flex flex-col gap-2 rounded-2xl border p-4" data-testid="library-link-view">
      <p className="text-sm text-muted-foreground">{t("linkNotice", { host: hostOf(url) ?? "" })}</p>
      <div>
        <Button asChild variant="outline">
          <a href={href} target="_blank" rel="noopener noreferrer" data-testid="library-open-link">
            <ExternalLinkIcon aria-hidden />
            {t("openLink")}
          </a>
        </Button>
      </div>
    </div>
  );
}
