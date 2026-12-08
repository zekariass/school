/** Catalog keys by the API's codes: the words are the ones the web uses (`school.library.*`, plural-free). */

export const TYPE_LABEL = {
  BOOK: 'school.library.types.BOOK',
  NOTES: 'school.library.types.NOTES',
  PDF: 'school.library.types.PDF',
  DOCUMENT: 'school.library.types.DOCUMENT',
  PRESENTATION: 'school.library.types.PRESENTATION',
  AUDIO: 'school.library.types.AUDIO',
  VIDEO: 'school.library.types.VIDEO',
  REVISION: 'school.library.types.REVISION',
  EXAM_PAPER: 'school.library.types.EXAM_PAPER',
  LINK: 'school.library.types.LINK',
} as const;

export const LICENSE_LABEL = {
  OWNED: 'school.library.licenses.OWNED',
  CC_BY: 'school.library.licenses.CC_BY',
  CC_BY_SA: 'school.library.licenses.CC_BY_SA',
  CC_BY_NC: 'school.library.licenses.CC_BY_NC',
  PUBLIC_DOMAIN: 'school.library.licenses.PUBLIC_DOMAIN',
  LICENSED: 'school.library.licenses.LICENSED',
  UNKNOWN: 'school.library.licenses.UNKNOWN',
} as const;

export const STATUS_LABEL = {
  DRAFT: 'school.library.status.DRAFT',
  PENDING_REVIEW: 'school.library.status.PENDING_REVIEW',
  PUBLISHED: 'school.library.status.PUBLISHED',
  TAKEN_DOWN: 'school.library.status.TAKEN_DOWN',
  ARCHIVED: 'school.library.status.ARCHIVED',
} as const;

export function typeLabel(code: string) {
  return TYPE_LABEL[code as keyof typeof TYPE_LABEL] ?? TYPE_LABEL.DOCUMENT;
}

export function licenseLabel(code: string) {
  return LICENSE_LABEL[code as keyof typeof LICENSE_LABEL] ?? LICENSE_LABEL.UNKNOWN;
}
