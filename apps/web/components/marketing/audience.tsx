import { CheckIcon, HeartHandshakeIcon, PresentationIcon, SchoolIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";

const CARDS: { key: "teachers" | "families" | "leaders"; icon: LucideIcon; tone: string }[] = [
  { key: "teachers", icon: PresentationIcon, tone: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200" },
  { key: "families", icon: HeartHandshakeIcon, tone: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200" },
  { key: "leaders", icon: SchoolIcon, tone: "bg-sunshine-100 text-sunshine-800 dark:bg-sunshine-900/60 dark:text-sunshine-200" },
];

/** "Made for everyone at school": one card for each of the three audiences, with three things they can do. */
export function Audience() {
  const t = useTranslations("marketing.audience");
  return (
    <section id="roles" aria-labelledby="audience-title" className="scroll-mt-20 bg-muted/40 py-14 sm:py-20">
      <div className="mx-auto max-w-6xl px-4">
        <div className="mx-auto max-w-2xl text-center">
          <h2 id="audience-title" className="text-3xl font-extrabold tracking-tight text-balance sm:text-4xl">
            {t("title")}
          </h2>
          <p className="mt-3 text-lg text-muted-foreground">{t("subtitle")}</p>
        </div>
        <ul className="mt-10 grid gap-5 md:grid-cols-3">
          {CARDS.map(({ key, icon: Icon, tone }) => (
            <li key={key} className="rounded-3xl border bg-card p-6 shadow-sm">
              <span className={cn("grid size-14 place-items-center rounded-2xl", tone)}>
                <Icon className="size-7" aria-hidden />
              </span>
              <h3 className="mt-4 text-xl font-extrabold">{t(`${key}.title`)}</h3>
              <ul className="mt-4 space-y-3">
                {(["a", "b", "c"] as const).map((item) => (
                  <li key={item} className="flex items-start gap-3 text-base">
                    <span className="mt-0.5 grid size-6 shrink-0 place-items-center rounded-full bg-meadow-100 text-meadow-700 dark:bg-meadow-900/60 dark:text-meadow-200">
                      <CheckIcon className="size-3.5" aria-hidden />
                    </span>
                    {t(`${key}.${item}`)}
                  </li>
                ))}
              </ul>
            </li>
          ))}
        </ul>
      </div>
    </section>
  );
}
