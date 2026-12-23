import { useTranslations } from "next-intl";
import { Link } from "@/i18n/navigation";
import { cn } from "@/lib/utils";

/**
 * The product mark: a rounded tile in the brand colour with an open book and a small sun above it. An original, simple
 * shape (no mascot), coloured only by theme tokens, so a brand change is a token edit.
 */
export function BrandMark({ className }: { className?: string }) {
  return (
    <span aria-hidden className={cn("grid size-9 shrink-0 place-items-center rounded-md bg-primary text-primary-foreground", className)}>
      <svg viewBox="0 0 40 40" className="size-7">
        <circle cx="20" cy="9.5" r="3.6" className="fill-sunshine-300" />
        <path d="M7.5 15.5c4.2-2.1 8.6-1.9 12.5 1.2v15c-3.9-2.9-8.3-3.1-12.5-1z" className="fill-current" />
        <path d="M32.5 15.5c-4.2-2.1-8.6-1.9-12.5 1.2v15c3.9-2.9 8.3-3.1 12.5-1z" className="fill-current opacity-75" />
      </svg>
    </span>
  );
}

export function Brand() {
  const t = useTranslations();
  return (
    <Link href="/" className="flex min-h-11 items-center gap-2 rounded-md px-1 font-heading text-lg font-extrabold tracking-tight">
      <BrandMark />
      <span className="max-[400px]:sr-only">{t("app.name")}</span>
    </Link>
  );
}
