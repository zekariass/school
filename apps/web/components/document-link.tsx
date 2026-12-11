"use client";

import { useLocale } from "next-intl";
import type { ComponentProps } from "react";
import { documentPath, type DocumentHref } from "@/lib/document-path";

/**
 * The address of a page with the person's language, for a link that must be a **real document load**. The CSP and the
 * Permissions-Policy are headers of a document: a client-side navigation (next-intl's `Link`, `router.push`) keeps the
 * headers of the page the person started on, so a page that needs a wider policy (the online classroom's provider origins and
 * its camera and microphone; the class-code sign-in's camera) must be entered, and left, with a full load.
 */
export function useDocumentPath(): (href: DocumentHref) => string {
  const locale = useLocale();
  return (href) => documentPath(href, locale);
}

/** A plain anchor (no client routing) to a page of the app: the browser loads the document and its headers. */
export function DocumentLink({ href, ...props }: Omit<ComponentProps<"a">, "href"> & { href: DocumentHref }) {
  const path = useDocumentPath();
  return <a {...props} href={path(href)} />;
}

/** Leaves for a page with a full document load (never a soft navigation). */
export function useLoadDocument(): (href: DocumentHref) => void {
  const path = useDocumentPath();
  return (href) => window.location.assign(path(href));
}
