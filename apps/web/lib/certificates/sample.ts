import type { CertificateViewLike } from "./texts";
import type { CertificateArt, CertificateTemplate } from "./queries";
import type { TemplateForm } from "./template-form";

/** What the editor's preview needs besides the form: the school, a badge, a made-up student and the school's art. */
export interface SampleContext {
  language: string;
  schoolName: string;
  logoMediaId?: string | null;
  timeZone: string;
  calendarCode: string;
  /** An ISO instant: the preview shows today's date. */
  awardedAt: string;
  badge: { name: string; description?: string | null; names?: Readonly<Record<string, string>>; descriptions?: Readonly<Record<string, string>> };
  studentName: string;
  art: readonly Pick<CertificateArt, "id" | "mediaId">[];
}

/**
 * A made-up certificate drawn from the editor's form, in one language: the texts the school typed for it (an empty one is the
 * catalog's sentence), the first badge of the school and a sample name. Pure.
 */
export function sampleView(form: TemplateForm, context: SampleContext): CertificateViewLike {
  const media = new Map(context.art.map((a) => [a.id, a.mediaId]));
  const texts = form.texts[context.language];
  const badgeName = context.badge.names?.[context.language] ?? context.badge.name;
  const badgeDescription = context.badge.descriptions?.[context.language] ?? context.badge.description ?? null;
  return {
    studentName: context.studentName,
    badge: { name: badgeName, description: badgeDescription },
    school: { name: context.schoolName, logoMediaId: context.logoMediaId ?? null, timeZone: context.timeZone, calendarCode: context.calendarCode },
    awardedAt: context.awardedAt,
    language: context.language,
    template: {
      design: form.design,
      palette: form.palette,
      pageSize: form.pageSize,
      orientation: form.orientation,
      texts: { headline: texts?.headline ?? null, presented: texts?.presented ?? null, closing: texts?.closing ?? null },
      options: form.options,
      backgroundMediaId: form.backgroundArtId ? (media.get(form.backgroundArtId) ?? null) : null,
      emblemMediaId: form.emblemArtId ? (media.get(form.emblemArtId) ?? null) : null,
      signatures: form.signatures.map((s) => ({ name: s.name, title: s.titles[context.language] ?? null, artMediaId: s.artId ? (media.get(s.artId) ?? null) : null })),
    },
  };
}

/** The template of a saved list entry by id (or null for "new"). */
export const templateById = (templates: readonly CertificateTemplate[] | undefined, id: string | null) => (id ? (templates?.find((t) => t.id === id) ?? null) : null);
