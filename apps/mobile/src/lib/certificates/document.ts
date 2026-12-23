import { buildCertificate, certificateDocumentHtml, type CertificateImages, type CertificateModel } from '@school/certificates';

import { awardDate } from './date-line';
import { certificateWords } from './defaults';
import type { ImageRequest } from './images';
import type { CertificateView } from './types';

/**
 * From the API's certificates to one printable document, in two pure steps so that the pictures (which need the network) sit
 * between them: `prepare` decides what every certificate shows and which pictures it needs, `documentOf` draws them once the
 * pictures are in. The drawing itself is `@school/certificates`, shared with the web and not changed here.
 */

export interface Prepared {
  /** The model of every certificate, in the API's order. */
  models: CertificateModel[];
  /** The pictures the models name, by kind (a media id may appear on several certificates). */
  requests: ImageRequest[];
  /** The fixed title of the document: a catalog sentence in the certificate's language, never a name. */
  title: string;
}

export function modelOf(view: CertificateView): CertificateModel {
  const words = certificateWords(view.language);
  const date = awardDate({
    awardedAt: view.awardedAt,
    timeZone: view.school.timeZone,
    calendarCode: view.school.calendarCode,
    language: view.language,
  });
  return buildCertificate(view, { defaults: words.defaults, dateLine: date ? words.awardedOn(date) : null });
}

export function imageRequests(model: CertificateModel): ImageRequest[] {
  const requests: ImageRequest[] = [];
  if (model.media.logo) requests.push({ mediaId: model.media.logo, kind: 'logo' });
  if (model.media.background) requests.push({ mediaId: model.media.background, kind: 'background' });
  if (model.media.emblem) requests.push({ mediaId: model.media.emblem, kind: 'emblem' });
  for (const id of model.media.signatures) if (id) requests.push({ mediaId: id, kind: 'signature' });
  return requests;
}

export function prepare(views: readonly CertificateView[]): Prepared {
  const models = views.map(modelOf);
  return {
    models,
    requests: models.flatMap(imageRequests),
    title: certificateWords(views[0]?.language ?? 'en').documentTitle,
  };
}

function imagesOf(model: CertificateModel, pictures: ReadonlyMap<string, string | null>): CertificateImages {
  const pick = (id: string | null) => (id ? (pictures.get(id) ?? null) : null);
  return {
    logo: pick(model.media.logo),
    background: pick(model.media.background),
    emblem: pick(model.media.emblem),
    signatures: model.media.signatures.map(pick),
  };
}

/** The complete HTML document: one certificate per sheet, escaped, pictures inline. */
export function documentOf(prepared: Prepared, pictures: ReadonlyMap<string, string | null>): string {
  return certificateDocumentHtml(
    prepared.models.map((model) => ({ model, images: imagesOf(model, pictures) })),
    { title: prepared.title },
  );
}

const MM_PER_INCH = 25.4;
const POINTS_PER_INCH = 72;

/** The sheet in points (72 per inch), which is what `expo-print` takes for the page of a PDF. */
export function pagePoints(model: CertificateModel): { width: number; height: number } {
  const points = (mm: number) => Math.round((mm / MM_PER_INCH) * POINTS_PER_INCH);
  return { width: points(model.page.widthMm), height: points(model.page.heightMm) };
}
