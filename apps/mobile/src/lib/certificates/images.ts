import { imageDataUri } from './data-uri';

/**
 * The pictures of a certificate (logo, background, emblem, signatures), resolved to inline data URIs **in memory**: a signed link
 * is asked for only now, used for one download and dropped; nothing is written to disk and nothing is cached in a query. A
 * picture that cannot be fetched is dropped and the certificate still prints without it.
 *
 * Variants: the school's art (background, emblem, signature) has a LARGE rendition made for print (about 200 dpi on A4); with the
 * data saver on, or on a long class sheet (one picture is repeated on every page), MEDIUM is asked for instead. The school's
 * logo belongs to another media purpose and has no LARGE, so it always asks MEDIUM. A LARGE that the API does not have falls back
 * to MEDIUM before the picture is given up.
 */

export type ImageKind = 'logo' | 'background' | 'emblem' | 'signature';
export type PrintVariant = 'LARGE' | 'MEDIUM';

/** A class sheet with more certificates than this asks MEDIUM art: the same picture is inlined once per page. */
export const SHEET_LARGE_LIMIT = 10;

export function variantsFor(kind: ImageKind, options: { dataSaver: boolean; count: number }): PrintVariant[] {
  if (kind === 'logo') return ['MEDIUM'];
  if (options.dataSaver || options.count > SHEET_LARGE_LIMIT) return ['MEDIUM'];
  return ['LARGE', 'MEDIUM'];
}

export interface ImageDeps {
  /** A fresh signed link for a media id and variant (an `ApiRequestError` when the API refuses). */
  link: (mediaId: string, variant: PrintVariant) => Promise<string>;
  /** The bytes behind a link. */
  download: (url: string) => Promise<Uint8Array>;
}

export interface ImageRequest {
  mediaId: string;
  kind: ImageKind;
}

/** The inline picture of every distinct media id (`null` for one that failed), fetched once however many certificates use it. */
export async function resolveImages(
  requests: readonly ImageRequest[],
  deps: ImageDeps,
  options: { dataSaver: boolean; count: number },
): Promise<Map<string, string | null>> {
  const wanted = new Map<string, ImageKind>();
  for (const request of requests) if (!wanted.has(request.mediaId)) wanted.set(request.mediaId, request.kind);

  const entries = await Promise.all(
    [...wanted].map(async ([mediaId, kind]): Promise<[string, string | null]> => {
      for (const variant of variantsFor(kind, options)) {
        try {
          const bytes = await deps.download(await deps.link(mediaId, variant));
          const uri = imageDataUri(bytes);
          if (uri) return [mediaId, uri];
        } catch {
          // Try the next variant, then leave the picture out.
        }
      }
      return [mediaId, null];
    }),
  );
  return new Map(entries);
}
