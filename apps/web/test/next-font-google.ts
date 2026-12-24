/**
 * Vitest stand-in for `next/font/google` (the real loader needs Next's compiler). Every font function returns the shape the
 * components read: a class name, a CSS variable and a font family.
 */
type FontResult = { className: string; variable: string; style: { fontFamily: string } };

const font = (name: string) => (): FontResult => ({ className: `font-${name}`, variable: `--font-${name}`, style: { fontFamily: `'${name}'` } });

export const Noto_Serif = font("Noto Serif");
export const Noto_Serif_Ethiopic = font("Noto Serif Ethiopic");
export const Nunito = font("Nunito");
export const Noto_Sans_Ethiopic = font("Noto Sans Ethiopic");
