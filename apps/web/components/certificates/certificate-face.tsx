"use client";

import { Fragment, useEffect, useMemo, useState, type CSSProperties } from "react";
import { CERTIFICATE_CSS, certificateStyleVars, medal, signatureSlots, type CertificateModel } from "@school/certificates";
import { MediaImage } from "@/components/media/media-image";
import { CERTIFICATE_FONT_CSS } from "./fonts";
import { SvgTree } from "./svg-node";

/** The image of a certificate that is a school's own (logo, background, emblem, signature art). */
export type CertificateImageSlot = "logo" | "background" | "emblem" | "signature";

export interface CertificateImageRequest {
  slot: CertificateImageSlot;
  mediaId: string;
  /** The class the stylesheet of the certificate styles the picture by. */
  className: string;
  /** Call once the picture has loaded or cannot be shown. */
  onSettled: (ok: boolean) => void;
}

export type RenderCertificateImage = (request: CertificateImageRequest) => React.ReactNode;

const BOX: Record<CertificateImageSlot, { width: number; height: number }> = {
  logo: { width: 200, height: 64 },
  background: { width: 1600, height: 1131 },
  emblem: { width: 120, height: 96 },
  signature: { width: 200, height: 56 },
};

/** The default picture: a signed link of the media's variant through `<MediaImage>` (the data saver's rules apply to it). */
function mediaImage(variant: "SMALL" | "MEDIUM" | "LARGE"): RenderCertificateImage {
  return function Render({ slot, mediaId, className, onSettled }) {
    // Plain `alt=""`: the pictures are decoration of the sheet (the text beside them says everything). A failed picture
    // leaves nothing behind: a missing logo must not print a grey box.
    return <MediaImage mediaId={mediaId} variant={variant} alt="" {...BOX[slot]} eager className={className} fallback={<></>} onSettled={onSettled} />;
  };
}

const RENDERERS = { SMALL: mediaImage("SMALL"), MEDIUM: mediaImage("MEDIUM"), LARGE: mediaImage("LARGE") } as const;

/** The images the model asks for, as keys: used to know when every picture of the sheet has settled. */
export function expectedImages(model: CertificateModel): string[] {
  const keys: string[] = [];
  if (model.media.logo) keys.push(`logo:${model.media.logo}`);
  if (model.media.background) keys.push(`background:${model.media.background}`);
  if (model.media.emblem) keys.push(`emblem:${model.media.emblem}`);
  const [left, right] = signatureSlots(model);
  [left, right].forEach((index) => {
    const id = index === null ? null : model.media.signatures[index];
    if (id) keys.push(`signature:${id}`);
  });
  return keys;
}

/**
 * One certificate, drawn as the structure documented at `certificateBodyHtml` (the phone prints that markup; this is the same
 * elements, classes and data attributes), so the shared `CERTIFICATE_CSS` styles both. The sheet is millimetres of paper: a
 * preview scales it with a transform, the printed page does not.
 *
 * `variant` is the picture size: LARGE where the sheet is printed, SMALL in a preview. `onReady(true)` is called when every
 * picture has loaded and been decoded (or failed), so "Print" never prints a half-drawn sheet. `renderImage` replaces the
 * pictures (tests, the design tiles).
 */
export function CertificateFace({
  model,
  variant = "LARGE",
  onReady,
  renderImage,
  testId,
}: {
  model: CertificateModel;
  variant?: "SMALL" | "MEDIUM" | "LARGE";
  onReady?: (ready: boolean) => void;
  renderImage?: RenderCertificateImage;
  testId?: string;
}) {
  const render = renderImage ?? RENDERERS[variant];
  const expected = useMemo(() => expectedImages(model), [model]);
  const [settled, setSettled] = useState<ReadonlySet<string>>(new Set());
  const ready = expected.every((key) => settled.has(key));
  useEffect(() => {
    onReady?.(ready);
  }, [ready, onReady]);

  const picture = (slot: CertificateImageSlot, mediaId: string | null | undefined, className: string) => {
    if (!mediaId) return null;
    const key = `${slot}:${mediaId}`;
    // A fragment, not a wrapper: the stylesheet and the phone's markup expect the picture as a direct child.
    return <Fragment key={key}>{render({ slot, mediaId, className, onSettled: () => setSettled((now) => (now.has(key) ? now : new Set(now).add(key))) })}</Fragment>;
  };

  const signature = (index: number | null) => {
    const block = index === null ? undefined : model.signatures[index];
    if (index === null || !block) return <div className="cert__signature" />;
    return (
      <div className="cert__signature">
        {picture("signature", model.media.signatures[index], "cert__signature-art")}
        {block.name ? <p className="cert__signature-name">{block.name}</p> : null}
        {block.title ? <p className="cert__signature-title">{block.title}</p> : null}
      </div>
    );
  };
  const [left, right] = signatureSlots(model);
  const background = model.media.background;

  return (
    <article
      className="cert"
      data-design={model.design}
      data-orientation={model.page.orientation}
      {...(background ? { "data-background": "" } : {})}
      lang={model.language}
      dir={model.dir}
      style={certificateStyleVars(model) as CSSProperties}
      {...(testId ? { "data-testid": testId } : {})}
    >
      {picture("background", background, "cert__background")}
      {model.decoration ? (
        <div className="cert__decoration" aria-hidden="true">
          <SvgTree node={model.decoration} />
        </div>
      ) : null}
      <div className="cert__content">
        <header className="cert__header">
          {picture("logo", model.media.logo, "cert__logo")}
          {model.schoolName ? <p className="cert__school">{model.schoolName}</p> : null}
        </header>
        <div className="cert__main">
          <h2 className="cert__headline">{model.headline}</h2>
          {model.presented ? <p className="cert__presented">{model.presented}</p> : null}
          <p className="cert__name">{model.studentName}</p>
          {model.earned ? <p className="cert__earned">{model.earned}</p> : null}
          <p className="cert__badge">
            {model.showBadgeIcon ? (
              <span className="cert__medal" aria-hidden="true">
                <SvgTree node={medal(model.colors)} />
              </span>
            ) : null}
            <span>{model.badgeName}</span>
          </p>
          {model.description ? <p className="cert__description">{model.description}</p> : null}
          {model.closing ? <p className="cert__closing">{model.closing}</p> : null}
        </div>
        <footer className="cert__footer">
          {signature(left)}
          <div className="cert__seal">
            {picture("emblem", model.media.emblem, "cert__emblem")}
            {model.dateLine ? <p className="cert__date">{model.dateLine}</p> : null}
          </div>
          {signature(right)}
        </footer>
      </div>
    </article>
  );
}

/** The shared stylesheet of the certificate, as an inline `<style>` (the CSP allows inline styles). Render it once per page. */
export function CertificateStyles({ extraCss }: { extraCss?: string }) {
  return <style>{`${CERTIFICATE_CSS}${CERTIFICATE_FONT_CSS}${extraCss ?? ""}`}</style>;
}
