"use client";

import { AwardIcon, PencilIcon, PlusIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { certificateColors, pageGeometry } from "@school/certificates";
import { EmptyNotice, ErrorNotice, LoadingRows } from "@/components/console/states";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { errorMessage } from "@/lib/console/errors";
import { designOf, paletteOf } from "@school/certificates";
import type { CertificateTemplate } from "@/lib/certificates/queries";
import { TemplateEditor } from "./template-editor";
import { useTemplates } from "./use-certificates";

/** The school's certificate templates: a list (the default first) and the editor. Printing works without any of them (the built-in design). */
export function TemplatesPanel() {
  const t = useTranslations("school.certificates.admin.templates");
  const templates = useTemplates();
  const [editing, setEditing] = useState<CertificateTemplate | "new" | null>(null);

  if (editing && templates.data) {
    return <TemplateEditor template={editing === "new" ? null : editing} templates={templates.data} onClose={() => setEditing(null)} />;
  }

  return (
    <section className="flex flex-col gap-4" aria-labelledby="cert-templates-title" data-testid="certificate-templates">
      <div className="flex flex-wrap items-start justify-between gap-3">
        <div>
          <h2 id="cert-templates-title" className="text-lg font-bold">
            {t("title")}
          </h2>
          <p className="text-muted-foreground">{t("intro")}</p>
        </div>
        {templates.isSuccess ? (
          <Button onClick={() => setEditing("new")} data-testid="certificate-template-new">
            <PlusIcon aria-hidden />
            {t("new")}
          </Button>
        ) : null}
      </div>
      {templates.isPending ? (
        <LoadingRows rows={2} />
      ) : templates.isError ? (
        <ErrorNotice message={errorMessage(templates.error, t("loadFailed"))} onRetry={() => void templates.refetch()} />
      ) : templates.data.length === 0 ? (
        <EmptyNotice
          icon={AwardIcon}
          action={
            <Button onClick={() => setEditing("new")}>
              <PlusIcon aria-hidden />
              {t("new")}
            </Button>
          }
        >
          {t("empty")}
        </EmptyNotice>
      ) : (
        <ul className="flex flex-col gap-2">
          {[...templates.data]
            .sort((a, b) => Number(b.isDefault) - Number(a.isDefault) || a.name.localeCompare(b.name))
            .map((template) => (
              <TemplateRow key={template.id} template={template} onEdit={() => setEditing(template)} />
            ))}
        </ul>
      )}
    </section>
  );
}

function TemplateRow({ template, onEdit }: { template: CertificateTemplate; onEdit: () => void }) {
  const t = useTranslations("school.certificates.admin.templates");
  const tDesign = useTranslations("school.certificates.admin.design");
  const tPalette = useTranslations("school.certificates.admin.palette");
  const tPaper = useTranslations("school.certificates.admin.paper");
  const page = pageGeometry(template.pageSize, template.orientation);
  const palette = paletteOf(template.palette);
  return (
    <li className="flex flex-wrap items-center gap-x-3 gap-y-2 rounded-2xl border bg-card p-3" data-testid={`certificate-template-${template.id}`}>
      <span aria-hidden className="size-8 shrink-0 rounded-full border" style={{ backgroundColor: certificateColors(palette).accent }} />
      <div className="min-w-0 flex-1">
        <p className="flex flex-wrap items-center gap-2 font-semibold break-words">
          {template.name}
          {template.isDefault ? <Badge>{t("default")}</Badge> : null}
          <Badge variant={template.active ? "secondary" : "outline"}>{template.active ? t("active") : t("inactive")}</Badge>
        </p>
        <p className="text-sm text-muted-foreground">
          {t("summary", {
            design: tDesign(designOf(template.design)),
            palette: tPalette(palette),
            size: tPaper(`size.${page.pageSize}`),
            orientation: tPaper(`orientation.${page.orientation}`).toLowerCase(),
          })}
          {" · "}
          {t("badges", { count: template.badgeIds.length })}
        </p>
      </div>
      <Button variant="outline" size="sm" className="min-h-11" onClick={onEdit} aria-label={t("editFor", { name: template.name })}>
        <PencilIcon aria-hidden />
        {t("edit")}
      </Button>
    </li>
  );
}
