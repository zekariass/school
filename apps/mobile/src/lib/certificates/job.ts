import { documentOf, pagePoints, prepare } from './document';
import { resolveImages, type ImageDeps } from './images';
import type { PrintJob } from './share';
import type { CertificateView } from './types';

/**
 * Everything between "the person pressed Print" and the system's print service: draw the certificates, fetch their pictures into
 * memory, put them in the document. The result lives only as long as the print or share call that uses it.
 */
export async function buildPrintJob(
  views: readonly CertificateView[],
  deps: ImageDeps,
  options: { dataSaver: boolean },
): Promise<PrintJob | null> {
  if (views.length === 0) return null;
  const prepared = prepare(views);
  const pictures = await resolveImages(prepared.requests, deps, { dataSaver: options.dataSaver, count: views.length });
  const first = prepared.models[0]!;
  return {
    html: documentOf(prepared, pictures),
    ...pagePoints(first),
    landscape: first.page.orientation === 'LANDSCAPE',
  };
}
