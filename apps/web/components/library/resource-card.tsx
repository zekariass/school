"use client";

import { FileTextIcon, Link2Icon, Volume2Icon, PaperclipIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { MediaImage } from "@/components/media/media-image";
import { Link } from "@/i18n/navigation";
import { fileKind, hostOf, isOutOfCirculation, type FileKind } from "@/lib/library/view";
import type { LibraryResource } from "@/lib/library/types";
import { LicenseBadge, StatusBadge, useTypeLabel } from "./badges";

/** What the lists know to say about a resource beyond its own fields: names of grades, subjects and categories (by id). */
export interface NameLookup {
  grade: (id: string | undefined) => string;
  subject: (id: string | undefined) => string;
  category: (id: string | undefined) => string;
}

const ICONS: Record<Exclude<FileKind, "IMAGE">, typeof FileTextIcon> = { PDF: FileTextIcon, AUDIO: Volume2Icon, LINK: Link2Icon, FILE: PaperclipIcon };

/** The cover of a card: a small picture of an image resource (the THUMB rendition, lazy), else an icon for its kind. Never a PDF preview in a list. */
export function ResourceCover({ resource, size = 96 }: { resource: LibraryResource; size?: number }) {
  const kind = fileKind(resource);
  const box = { width: size, height: size };
  if (kind === "IMAGE" && resource.media) {
    return <MediaImage mediaId={resource.media.id} variant="THUMB" alt="" width={size} height={size} className="size-full object-cover" />;
  }
  const Icon = ICONS[kind === "IMAGE" ? "FILE" : kind];
  return (
    <span aria-hidden style={box} className="grid size-full place-items-center text-muted-foreground">
      <Icon className="size-8" />
    </span>
  );
}

/**
 * One resource in a list: a cover, the title, its kind, grade and subject, the licence and, when it is not simply published,
 * its status in words. The whole card is one link to the resource's page.
 */
export function ResourceCard({ resource, href, names }: { resource: LibraryResource; href: string; names: NameLookup }) {
  const t = useTranslations("school.library.card");
  const typeLabel = useTypeLabel();
  const meta = [typeLabel(resource.resourceType), names.grade(resource.gradeLevelId), names.subject(resource.subjectId)].filter(Boolean);
  const host = hostOf(resource.externalUrl);
  return (
    <li>
      <Link
        href={href}
        className="flex h-full gap-3 rounded-2xl border bg-card p-3 transition-colors hover:bg-accent/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background focus-visible:outline-none"
        data-testid="library-card"
        data-resource-id={resource.id}
        data-status={resource.status}
      >
        <span className="grid size-24 shrink-0 place-items-center overflow-hidden rounded-xl bg-muted sm:size-28">
          <ResourceCover resource={resource} size={112} />
        </span>
        <span className="flex min-w-0 flex-1 flex-col gap-1.5">
          <span className="line-clamp-2 text-base font-bold break-words">{resource.title}</span>
          <span className="text-sm text-muted-foreground">{meta.join(" · ")}</span>
          {host ? <span className="truncate text-xs text-muted-foreground">{host}</span> : null}
          <span className="flex flex-wrap items-center gap-1.5">
            {isOutOfCirculation(resource.status) ? <StatusBadge status={resource.status} /> : null}
            <LicenseBadge code={resource.licenseType} />
            {resource.mine ? <span className="text-xs font-semibold text-brand">{t("mine")}</span> : null}
          </span>
        </span>
      </Link>
    </li>
  );
}
