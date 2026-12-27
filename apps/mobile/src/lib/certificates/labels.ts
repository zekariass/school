/** Catalog keys chosen by an enum value of the API's template (the catalog test reads these maps). */

export const DESIGN_LABEL = {
  CLASSIC: 'mobile.certificates.design.classic',
  RIBBON: 'mobile.certificates.design.ribbon',
  STARS: 'mobile.certificates.design.stars',
  MODERN: 'mobile.certificates.design.modern',
  PLAIN: 'mobile.certificates.design.plain',
} as const;

export const PAPER_LABEL = {
  A4: 'mobile.certificates.paper.a4',
  LETTER: 'mobile.certificates.paper.letter',
} as const;

export const ORIENTATION_LABEL = {
  LANDSCAPE: 'mobile.certificates.orientation.landscape',
  PORTRAIT: 'mobile.certificates.orientation.portrait',
} as const;
