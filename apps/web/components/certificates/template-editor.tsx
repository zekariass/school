"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { ArrowLeftIcon, Loader2Icon, PlusIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useMemo, useState } from "react";
import { certificateColors, decoration, pageGeometry, type CertificateDesign } from "@school/certificates";
import { languageLabel } from "@school/i18n/locales";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { MediaImage } from "@/components/media/media-image";
import { CheckboxField, SelectField, SwatchPicker } from "@/components/school/fields";
import { FormCard } from "@/components/school/form-card";
import { LocalizedInputs } from "@/components/school/localized-fields";
import { useDisplayPlace } from "@/components/display-context";
import { useSchool } from "@/components/school/school-context";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { ck, createTemplate, fetchLogoId, updateTemplate, CERT_GC_MS, type CertificateArt, type CertificateArtKind, type CertificateTemplate } from "@/lib/certificates/queries";
import { sampleView } from "@/lib/certificates/sample";
import {
  badgeOwners,
  CERTIFICATE_DESIGNS,
  CERTIFICATE_ORIENTATIONS,
  CERTIFICATE_PAGE_SIZES,
  emptyForm,
  emptyTexts,
  formFromTemplate,
  LIMITS,
  OPTION_KEYS,
  PALETTE_SWATCHES,
  paletteOfSwatch,
  parseTemplateForm,
  templateLanguages,
  updateFromForm,
  type TemplateErrors,
  type TemplateForm,
} from "@/lib/certificates/template-form";
import { modelOf, textSetFor } from "@/lib/certificates/texts";
import { errorMessage } from "@/lib/console/errors";
import { fetchBadges, pk } from "@/lib/points/queries";
import { cn } from "@/lib/utils";
import { CertificateFace, CertificateStyles } from "./certificate-face";
import { ScaledSheet } from "./scaled-sheet";
import { SvgTree } from "./svg-node";
import { useCertificateTexts } from "./texts-provider";
import { useArt } from "./use-certificates";

/**
 * The editor of one template: numbered cards of choices from the closed vocabulary of docs/Certificate_Rules.md C4, and a live
 * preview of the certificate drawn from a sample student and the school's first badge. On a wide screen the preview stays beside
 * the form; on a phone it sits above it. The API checks everything again (400 `certificate.template_invalid`, shown inline).
 */
export function TemplateEditor({ template, templates, onClose }: { template: CertificateTemplate | null; templates: readonly CertificateTemplate[]; onClose: () => void }) {
  const t = useTranslations("school.certificates.editor");
  const tPalette = useTranslations("school.certificates.admin.palette");
  const tPaper = useTranslations("school.certificates.admin.paper");
  const { school } = useSchool();
  const queryClient = useQueryClient();
  const art = useArt();
  const badges = useQuery({ queryKey: [...pk.badges(school.id), "all"], queryFn: () => fetchBadges(school.id, true), gcTime: CERT_GC_MS, staleTime: 60_000 });
  const [form, setForm] = useState<TemplateForm>(() => (template ? formFromTemplate(template) : emptyForm()));
  const [errors, setErrors] = useState<TemplateErrors>({});
  const patch = (change: Partial<TemplateForm>) => setForm((f) => ({ ...f, ...change }));

  const save = useSubmit({
    mutationFn: async (_: void, key) => {
      const parsed = parseTemplateForm(form);
      if (!parsed.ok) throw new Error("invalid");
      return template ? updateTemplate(school.id, template.id, updateFromForm(parsed.body, form)) : createTemplate(school.id, parsed.body, key);
    },
    successMessage: template ? t("saved") : t("created"),
    errorFallback: t("failed"),
    toastOnError: false,
    onSuccess: () => {
      void queryClient.invalidateQueries({ queryKey: ck.templates(school.id) });
      void queryClient.invalidateQueries({ queryKey: ck.art(school.id) });
      onClose();
    },
  });

  const languages = templateLanguages(school.country.languageCodes, form);

  return (
    <form
      noValidate
      className="flex flex-col gap-4"
      data-testid="certificate-template-editor"
      onSubmit={(event) => {
        event.preventDefault();
        const parsed = parseTemplateForm(form);
        setErrors(parsed.ok ? {} : parsed.errors);
        if (parsed.ok) save.mutate();
      }}
    >
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="flex items-center gap-2">
          <Button type="button" variant="ghost" onClick={onClose} disabled={save.isPending}>
            <ArrowLeftIcon className="rtl:rotate-180" aria-hidden />
            {t("back")}
          </Button>
          <h2 className="text-xl font-bold">{template ? t("editTitle") : t("newTitle")}</h2>
        </div>
        <div className="flex gap-2">
          <Button type="button" variant="outline" onClick={onClose} disabled={save.isPending}>
            {t("cancel")}
          </Button>
          <Button type="submit" disabled={save.isPending} data-testid="certificate-template-save">
            {save.isPending ? <Loader2Icon className="animate-spin motion-reduce:animate-none" aria-hidden /> : null}
            {save.isPending ? t("saving") : template ? t("save") : t("create")}
          </Button>
        </div>
      </div>

      <div className="grid gap-6 xl:grid-cols-[minmax(0,1fr)_minmax(0,26rem)]">
        <aside className="xl:order-2 xl:self-start xl:sticky xl:top-20">
          <Preview form={form} languages={languages} art={art.data ?? []} badges={badges.data} />
        </aside>
        <div className="flex min-w-0 flex-col gap-4 xl:order-1">
          <FormCard step={1} title={t("steps.name")}>
            <FormField label={t("name")} hint={t("nameHint")} error={errors.name ? t(`errors.name.${errors.name}`, { max: LIMITS.name }) : null}>
              {(props) => <Input {...props} autoComplete="off" maxLength={LIMITS.name + 20} value={form.name} onChange={(e) => patch({ name: e.target.value })} data-testid="certificate-template-name" />}
            </FormField>
            <CheckboxField label={t("default")} hint={t("defaultHint")} checked={form.isDefault && form.active} disabled={!form.active} onChange={(on) => patch({ isDefault: on })} />
            <CheckboxField label={t("active")} hint={t("activeHint")} checked={form.active} onChange={(on) => patch({ active: on, ...(on ? {} : { isDefault: false }) })} />
          </FormCard>

          <FormCard step={2} title={t("steps.design")}>
            <DesignPicker form={form} onChange={(design) => patch({ design })} />
            <SwatchPicker
              label={t("paletteLabel")}
              kind="color"
              value={PALETTE_SWATCHES[form.palette]}
              choices={CERTIFICATE_PALETTE_HEX}
              onChange={(hex) => patch({ palette: paletteOfSwatch(hex) })}
              describe={(hex) => tPalette(paletteOfSwatch(hex))}
            />
          </FormCard>

          <FormCard step={3} title={t("steps.paper")}>
            <div className="grid gap-4 sm:grid-cols-2">
              <SelectField label={t("sizeLabel")} value={form.pageSize} onChange={(v) => patch({ pageSize: v as TemplateForm["pageSize"] })} options={CERTIFICATE_PAGE_SIZES.map((v) => ({ value: v, label: tPaper(`size.${v}`) }))} />
              <SelectField label={t("orientationLabel")} value={form.orientation} onChange={(v) => patch({ orientation: v as TemplateForm["orientation"] })} options={CERTIFICATE_ORIENTATIONS.map((v) => ({ value: v, label: tPaper(`orientation.${v}`) }))} />
            </div>
          </FormCard>

          <FormCard step={4} title={t("steps.words")} hint={t("wordsIntro")}>
            <WordsFields form={form} languages={languages} errors={errors} onChange={(texts) => patch({ texts })} />
          </FormCard>

          <FormCard step={5} title={t("steps.show")}>
            <div className="flex flex-col">
              {OPTION_KEYS.map((key) => (
                <CheckboxField key={key} label={t(`options.${key}`)} checked={form.options[key]} onChange={(on) => patch({ options: { ...form.options, [key]: on } })} />
              ))}
            </div>
          </FormCard>

          <FormCard step={6} title={t("steps.art")}>
            {art.isError ? <ErrorNotice message={errorMessage(art.error, t("failed"))} onRetry={() => void art.refetch()} /> : null}
            <ArtSelect kind="BACKGROUND" label={t("art.background")} hint={t("art.hint.BACKGROUND")} art={art.data} value={form.backgroundArtId} onChange={(backgroundArtId) => patch({ backgroundArtId })} />
            <ArtSelect kind="EMBLEM" label={t("art.emblem")} hint={t("art.hint.EMBLEM")} art={art.data} value={form.emblemArtId} onChange={(emblemArtId) => patch({ emblemArtId })} />
          </FormCard>

          <FormCard step={7} title={t("steps.signatures")}>
            <SignaturesFields form={form} languages={languages} art={art.data} errors={errors} onChange={(signatures) => patch({ signatures })} />
          </FormCard>

          <FormCard step={8} title={t("steps.badges")} hint={t("badges.intro")}>
            {badges.isPending ? (
              <LoadingRows rows={2} />
            ) : badges.isError ? (
              <ErrorNotice message={errorMessage(badges.error, t("badges.loadFailed"))} onRetry={() => void badges.refetch()} />
            ) : (
              <BadgeChoices badges={badges.data} templates={templates} current={template?.id ?? null} chosen={form.badgeIds} onChange={(badgeIds) => patch({ badgeIds })} />
            )}
          </FormCard>

          {save.isError && save.error.message !== "invalid" ? (
            <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {errorMessage(save.error, t("failed"))}
            </p>
          ) : null}
          {Object.keys(errors).length > 0 ? (
            <p role="alert" className="rounded-2xl bg-destructive/10 p-3 text-sm font-medium text-destructive">
              {t("invalid")}
            </p>
          ) : null}
        </div>
      </div>
    </form>
  );
}

const CERTIFICATE_PALETTE_HEX = Object.values(PALETTE_SWATCHES);

/** The five designs as small drawings of the real decoration (the school's palette), one chosen. */
function DesignPicker({ form, onChange }: { form: TemplateForm; onChange: (design: CertificateDesign) => void }) {
  const t = useTranslations("school.certificates.editor");
  const tDesign = useTranslations("school.certificates.admin.design");
  const page = pageGeometry("A4", "LANDSCAPE");
  const colors = certificateColors(form.palette);
  return (
    <div role="radiogroup" aria-label={t("designLabel")} className="grid grid-cols-2 gap-3 sm:grid-cols-3">
      {CERTIFICATE_DESIGNS.map((design) => {
        const node = decoration(design, colors, page);
        const selected = form.design === design;
        return (
          <button
            key={design}
            type="button"
            role="radio"
            aria-checked={selected}
            onClick={() => onChange(design)}
            className={cn("flex min-h-11 flex-col gap-2 rounded-2xl border-2 p-2 text-start outline-none transition-colors focus-visible:ring-[3px] focus-visible:ring-ring/50", selected ? "border-primary bg-accent/50" : "border-border hover:bg-muted/50")}
          >
            <span aria-hidden className="block aspect-[297/210] w-full overflow-hidden rounded-lg border bg-white">
              {node ? <SvgTree node={node} /> : null}
            </span>
            <span className="text-sm font-semibold">{tDesign(design)}</span>
            {design === "PLAIN" ? <span className="text-xs text-muted-foreground">{t("plainHint")}</span> : null}
          </button>
        );
      })}
    </div>
  );
}

/** Headline, "presented" line and closing line for every language of the school; the catalog's sentence is the placeholder. */
function WordsFields({ form, languages, errors, onChange }: { form: TemplateForm; languages: readonly string[]; errors: TemplateErrors; onChange: (texts: TemplateForm["texts"]) => void }) {
  const t = useTranslations("school.certificates.editor");
  const locale = useLocale();
  const table = useCertificateTexts();
  const set = (language: string, key: "headline" | "presented" | "closing", value: string) => onChange({ ...form.texts, [language]: { ...(form.texts[language] ?? emptyTexts()), [key]: value } });
  return (
    <div className="flex flex-col gap-6">
      {languages.map((language) => {
        const texts = form.texts[language] ?? emptyTexts();
        const defaults = textSetFor(table, language);
        return (
          <fieldset key={language} className="flex flex-col gap-3 rounded-2xl border p-4">
            <legend className="px-1 text-sm font-bold">{t("languageHeading", { language: languageLabel(language, locale) })}</legend>
            <FormField label={t("headline")} error={errors.headline ? t("errors.headline.tooLong", { max: LIMITS.headline }) : null}>
              {(props) => <Input {...props} lang={language} dir="auto" autoComplete="off" placeholder={defaults.headline} value={texts.headline} onChange={(e) => set(language, "headline", e.target.value)} />}
            </FormField>
            <FormField label={t("presented")} error={errors.presented ? t("errors.presented.tooLong", { max: LIMITS.presented }) : null}>
              {(props) => <Input {...props} lang={language} dir="auto" autoComplete="off" placeholder={defaults.presented} value={texts.presented} onChange={(e) => set(language, "presented", e.target.value)} />}
            </FormField>
            <FormField label={t("closing")} error={errors.closing ? t("errors.closing.tooLong", { max: LIMITS.closing }) : null}>
              {(props) => <Input {...props} lang={language} dir="auto" autoComplete="off" value={texts.closing} onChange={(e) => set(language, "closing", e.target.value)} />}
            </FormField>
          </fieldset>
        );
      })}
    </div>
  );
}

/** A choice among the library's pictures of one kind (or none), with a small preview of the chosen one. */
function ArtSelect({ kind, label, hint, art, value, onChange }: { kind: CertificateArtKind; label: string; hint?: string; art: readonly CertificateArt[] | undefined; value: string | null; onChange: (id: string | null) => void }) {
  const t = useTranslations("school.certificates.editor");
  const options = (art ?? []).filter((a) => a.kind === kind && (a.active || a.id === value));
  const chosen = art?.find((a) => a.id === value);
  return (
    <div className="flex flex-col gap-2">
      <div className="flex flex-wrap items-end gap-3">
        <SelectField
          className="min-w-56 flex-1"
          label={label}
          hint={hint}
          noneLabel={t("art.none")}
          value={value ?? ""}
          onChange={(v) => onChange(v || null)}
          options={options.map((a) => ({ value: a.id, label: a.active ? a.name : t("art.switchedOff", { name: a.name }) }))}
        />
        {chosen ? (
          <span className="grid size-20 shrink-0 place-items-center overflow-hidden rounded-xl border bg-white">
            <MediaImage mediaId={chosen.mediaId} variant="THUMB" alt="" width={80} height={80} className="size-20 object-contain" />
          </span>
        ) : null}
      </div>
      {art && options.length === 0 ? <p className="text-sm text-muted-foreground">{t("art.empty")}</p> : null}
    </div>
  );
}

function SignaturesFields({ form, languages, art, errors, onChange }: { form: TemplateForm; languages: readonly string[]; art: readonly CertificateArt[] | undefined; errors: TemplateErrors; onChange: (signatures: TemplateForm["signatures"]) => void }) {
  const t = useTranslations("school.certificates.editor");
  const set = (index: number, change: Partial<TemplateForm["signatures"][number]>) => onChange(form.signatures.map((s, i) => (i === index ? { ...s, ...change } : s)));
  return (
    <div className="flex flex-col gap-4">
      <p role="note" className="rounded-xl bg-warning/15 p-3 text-sm font-medium">
        {t("signature.warning")}
      </p>
      {form.signatures.length === 0 ? <p className="text-sm text-muted-foreground">{t("signature.empty")}</p> : null}
      {form.signatures.map((signature, index) => (
        <fieldset key={index} className="flex flex-col gap-3 rounded-2xl border p-4">
          <legend className="px-1 text-sm font-bold">{t("signature.blockTitle", { number: index + 1 })}</legend>
          <FormField label={t("signature.name")} error={errors.signatureName ? t(`errors.signatureName.${errors.signatureName}`, { max: LIMITS.signatureName }) : null}>
            {(props) => <Input {...props} autoComplete="off" value={signature.name} onChange={(e) => set(index, { name: e.target.value })} />}
          </FormField>
          <LocalizedInputs
            languages={languages}
            values={signature.titles}
            onChange={(titles) => set(index, { titles })}
            label={(language) => t("signature.title", { language })}
            maxLength={LIMITS.signatureTitle + 20}
            error={errors.signatureTitle ? t("errors.signatureTitle.tooLong", { max: LIMITS.signatureTitle }) : null}
          />
          <ArtSelect kind="SIGNATURE" label={t("signature.art")} art={art} value={signature.artId} onChange={(artId) => set(index, { artId })} />
          <Button type="button" variant="ghost" size="sm" className="min-h-11 self-start text-destructive" onClick={() => onChange(form.signatures.filter((_, i) => i !== index))} aria-label={t("signature.remove", { number: index + 1 })}>
            <Trash2Icon aria-hidden />
            {t("signature.remove", { number: index + 1 })}
          </Button>
        </fieldset>
      ))}
      {errors.signatures ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {t("errors.signatures.tooMany")}
        </p>
      ) : null}
      {form.signatures.length < LIMITS.signatures ? (
        <Button type="button" variant="outline" className="self-start" onClick={() => onChange([...form.signatures, { name: "", titles: {}, artId: null }])}>
          <PlusIcon aria-hidden />
          {t("signature.add")}
        </Button>
      ) : (
        <p className="text-sm text-muted-foreground">{t("signature.limit")}</p>
      )}
    </div>
  );
}

function BadgeChoices({ badges, templates, current, chosen, onChange }: { badges: readonly { id: string; name: string; active?: boolean }[]; templates: readonly CertificateTemplate[]; current: string | null; chosen: readonly string[]; onChange: (ids: string[]) => void }) {
  const t = useTranslations("school.certificates.editor");
  const owners = useMemo(() => badgeOwners(templates, current), [templates, current]);
  if (badges.length === 0) return <p className="text-sm text-muted-foreground">{t("badges.none")}</p>;
  return (
    <ul className="flex flex-col">
      {badges.map((badge) => {
        const on = chosen.includes(badge.id);
        const owner = owners.get(badge.id);
        return (
          <li key={badge.id}>
            <CheckboxField
              label={badge.name}
              hint={owner && on ? t("badges.usedBy", { template: owner.name }) : undefined}
              checked={on}
              onChange={(next) => onChange(next ? [...chosen, badge.id] : chosen.filter((id) => id !== badge.id))}
            />
          </li>
        );
      })}
    </ul>
  );
}

function Preview({ form, languages, art, badges }: { form: TemplateForm; languages: readonly string[]; art: readonly CertificateArt[]; badges: readonly { name: string; description?: string; names: Record<string, string>; descriptions: Record<string, string> }[] | undefined }) {
  const t = useTranslations("school.certificates.editor");
  const { school } = useSchool();
  const place = useDisplayPlace();
  const table = useCertificateTexts();
  const [language, setLanguage] = useState<string>(languages[0] ?? "en");
  const [awardedAt] = useState(() => new Date().toISOString());
  const logo = useQuery({ queryKey: ck.logo(school.id), queryFn: () => fetchLogoId(school.slug), gcTime: CERT_GC_MS, staleTime: 5 * 60_000, retry: false });
  const shown = languages.includes(language) ? language : (languages[0] ?? "en");
  const model = useMemo(
    () =>
      modelOf(
        sampleView(form, {
          language: shown,
          schoolName: school.name,
          logoMediaId: logo.data ?? null,
          timeZone: school.timezone,
          calendarCode: place?.defaultCalendar ?? "gregorian",
          awardedAt,
          badge: badges?.[0] ?? { name: "—" },
          studentName: textSetFor(table, shown).sampleName,
          art,
        }),
        table,
      ),
    [form, shown, school.name, school.timezone, logo.data, place?.defaultCalendar, awardedAt, badges, art, table],
  );
  return (
    <section aria-label={t("previewTitle")} className="flex flex-col gap-3" data-testid="certificate-preview">
      <h3 className="text-lg font-bold">{t("previewTitle")}</h3>
      {languages.length > 1 ? <SelectLanguage languages={languages} value={shown} onChange={setLanguage} /> : null}
      <CertificateStyles />
      <ScaledSheet page={model.page}>
        <CertificateFace model={model} variant="SMALL" />
      </ScaledSheet>
      <p className="text-sm text-muted-foreground">{t("previewNote")}</p>
    </section>
  );
}

function SelectLanguage({ languages, value, onChange }: { languages: readonly string[]; value: string; onChange: (language: string) => void }) {
  const t = useTranslations("school.certificates.editor");
  const locale = useLocale();
  return <SelectField label={t("previewLanguage")} value={value} onChange={onChange} options={languages.map((code) => ({ value: code, label: languageLabel(code, locale) }))} />;
}
