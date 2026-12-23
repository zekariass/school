"use client";

import { useQueryClient } from "@tanstack/react-query";
import { ImageOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useEffect, useRef, useState } from "react";
import { useDataSaver } from "@/components/data-saver";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import { imageVariant, offersFullQuality } from "@/lib/data-saver";
import { cn } from "@/lib/utils";
import { useMediaUrl } from "@/lib/media/queries";
import { mediaUrlKey, type MediaVariantName } from "@/lib/media/url-cache";

interface MediaImageProps {
  mediaId: string | null | undefined;
  variant: MediaVariantName;
  alt: string;
  width: number;
  height: number;
  className?: string;
  /** Shown when there is no media (or it cannot be loaded). */
  fallback?: React.ReactNode;
  /** Load at once instead of when scrolled near: for a page that is printed (a lazy picture below the fold would print blank). */
  eager?: boolean;
  /**
   * Called once the picture has loaded and been decoded (`true`), or cannot be shown (`false`: no link, or the browser
   * failed twice). A page that is printed waits for every picture to settle before it offers "Print".
   */
  onSettled?: (ok: boolean) => void;
}

/**
 * An image served through a short-lived signed URL (`GET /media/{id}/url`). A plain `<img>`:
 * `next/image` would try to optimize (and cache) a link that expires in minutes. When the
 * browser fails to load it (the link expired), the link is fetched again once.
 *
 * `variant` is what the screen asks for: THUMB/SMALL in lists, MEDIUM only in viewers. With the data saver on
 * (`lib/data-saver.ts`) a list gets THUMB and a viewer SMALL plus a "Load full quality" button.
 */
export function MediaImage({ mediaId, variant, alt, width, height, className, fallback, eager = false, onSettled }: MediaImageProps) {
  const t = useTranslations("media.errors");
  const tSaver = useTranslations("media.dataSaver");
  const queryClient = useQueryClient();
  const { saver, ready } = useDataSaver();
  const [fullQuality, setFullQuality] = useState(false);
  const shown = imageVariant({ requested: variant, saver, fullQuality });
  // Nothing is fetched until the preference is known (after hydration), so a data-saver user never pays for the big one first.
  const url = useMediaUrl(ready ? mediaId : null, shown);
  const retried = useRef(false);
  const box = { width, height };
  const failed = url.isError;
  useEffect(() => {
    if (failed) onSettled?.(false);
    // `onSettled` is a callback of the caller: only a change of the outcome matters
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [failed]);

  if (!mediaId) return <>{fallback ?? null}</>;
  if (url.isError) {
    return (
      fallback ?? (
        <span role="img" aria-label={t("unavailable")} style={box} className={cn("grid place-items-center bg-muted text-muted-foreground", className)}>
          <ImageOffIcon className="size-1/3" aria-hidden />
        </span>
      )
    );
  }
  if (!url.data) return <Skeleton style={box} className={className} aria-hidden />;

  const image = (
    // eslint-disable-next-line @next/next/no-img-element -- signed, expiring URL: not for next/image
    <img
      src={url.data.url}
      alt={alt}
      width={width}
      height={height}
      className={className}
      loading={eager ? "eager" : "lazy"}
      decoding="async"
      onLoad={
        onSettled
          ? (event) => {
              const picture = event.currentTarget;
              void Promise.resolve(picture.decode?.())
                .catch(() => undefined)
                .then(() => onSettled(true));
            }
          : undefined
      }
      onError={() => {
        if (retried.current) {
          onSettled?.(false);
          return;
        }
        retried.current = true;
        void queryClient.invalidateQueries({ queryKey: mediaUrlKey(mediaId, shown) });
      }}
    />
  );
  if (!offersFullQuality({ requested: variant, saver, fullQuality })) return image;
  // A viewer under the data saver: the smaller picture with a button on it that asks for the full one.
  return (
    <span className="relative inline-flex max-w-full">
      {image}
      <Button type="button" variant="secondary" size="sm" className="absolute end-2 bottom-2 min-h-8 shadow-md" onClick={() => setFullQuality(true)}>
        {tSaver("loadFull")}
      </Button>
    </span>
  );
}
