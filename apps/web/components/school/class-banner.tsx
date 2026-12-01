import { ArrowLeftIcon, SmileIcon } from "lucide-react";
import { Badge } from "@/components/ui/badge";
import { Link } from "@/i18n/navigation";
import { readableOn } from "@/lib/points/categories";
import type { ClassCardModel } from "@/lib/school/class-view";

/**
 * The top of a class page: a banner in the class's own colour (the teacher chose it) with its icon, name, grade and year,
 * and a way back. The text colour is picked for contrast from the background, and the soft shapes use the text colour at
 * low opacity, so any colour a teacher picks stays readable. Decoration only; nothing here is private.
 */
export function ClassBanner({
  card,
  backHref,
  backLabel,
  studentsLabel,
  archivedLabel,
}: {
  card: ClassCardModel;
  backHref: string;
  backLabel: string;
  studentsLabel: string;
  archivedLabel: string;
}) {
  return (
    <header
      data-testid="class-banner"
      style={{ backgroundColor: card.color, color: readableOn(card.color) }}
      className="relative isolate overflow-hidden rounded-3xl px-5 py-5 shadow-sm sm:px-8 sm:py-7"
    >
      <span aria-hidden className="pointer-events-none absolute -end-12 -top-20 -z-10 size-56 rounded-full bg-current opacity-10" />
      <span aria-hidden className="pointer-events-none absolute -bottom-24 end-40 -z-10 size-44 rounded-full bg-current opacity-10" />
      <span aria-hidden className="pointer-events-none absolute start-2/3 top-5 -z-10 size-6 rounded-full bg-current opacity-15" />
      <Link
        href={backHref}
        className="inline-flex min-h-11 items-center gap-1.5 rounded-full bg-current/10 px-3.5 text-sm font-bold transition-colors hover:bg-current/20 focus-visible:ring-[3px] focus-visible:ring-ring/60 focus-visible:outline-none"
      >
        <ArrowLeftIcon className="size-4 rtl:rotate-180" aria-hidden />
        {backLabel}
      </Link>
      <div className="mt-3 flex flex-wrap items-center gap-4 sm:gap-5">
        <span aria-hidden className="grid size-20 shrink-0 place-items-center rounded-3xl bg-white/35 text-5xl shadow-inner sm:size-24 sm:text-6xl">
          {card.icon}
        </span>
        <div className="min-w-0 flex-1">
          <h1 className="text-3xl leading-tight font-extrabold break-words sm:text-4xl">{card.name}</h1>
          {card.grade || card.year ? <p className="text-base font-semibold opacity-80">{[card.grade, card.year].filter(Boolean).join(" · ")}</p> : null}
          <div className="flex flex-wrap items-center gap-2 pt-2">
            <span className="inline-flex items-center gap-1.5 rounded-full bg-current/10 px-3 py-1 text-sm font-bold">
              <SmileIcon className="size-4" aria-hidden />
              {studentsLabel}
            </span>
            {card.archived ? <Badge variant="outline" className="border-current/40 bg-transparent text-current">{archivedLabel}</Badge> : null}
          </div>
        </div>
      </div>
    </header>
  );
}
