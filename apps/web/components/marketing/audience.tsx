import { CircleCheckIcon, HeartHandshakeIcon, PresentationIcon, SchoolIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { cn } from "@/lib/utils";

const CARDS: { key: "teachers" | "families" | "leaders"; icon: LucideIcon; tone: string }[] = [
  { key: "teachers", icon: PresentationIcon, tone: "bg-primary-soft text-brand" },
  { key: "families", icon: HeartHandshakeIcon, tone: "bg-primary-soft text-brand" },
  { key: "leaders", icon: SchoolIcon, tone: "bg-primary-soft text-brand" },
];

/** "Made for everyone at school": one card for each of the three audiences, with three things they can do. */
export function Audience() {
  const t = useTranslations("marketing.audience");
  return (
    <section id="roles" aria-labelledby="audience-title" className="scroll-mt-20 border-y bg-card py-14 sm:py-20">
      <div className="mx-auto max-w-6xl px-4">
        <div className="max-w-2xl">
          <h2 id="audience-title" className="text-3xl font-extrabold tracking-tight text-balance sm:text-4xl">
            {t("title")}
          </h2>
          <p className="mt-3 text-lg text-muted-foreground">{t("subtitle")}</p>
        </div>
        <ul className="mt-10 grid gap-5 md:grid-cols-3">
          {CARDS.map(({ key, icon: Icon, tone }) => (
            <li key={key} className="rounded-lg border bg-background p-6">
              <span className={cn("grid size-14 place-items-center rounded-md", tone)}>
                <Icon className="size-7" aria-hidden />
              </span>
              <h3 className="mt-4 font-heading text-title2">{t(`${key}.title`)}</h3>
              <ul className="mt-4 space-y-3">
                {(["a", "b", "c"] as const).map((item) => (
                  <li key={item} className="flex items-start gap-3 text-base">
                    <CircleCheckIcon className="mt-0.5 size-5 shrink-0 text-success" aria-hidden />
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
