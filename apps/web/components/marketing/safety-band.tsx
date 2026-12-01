import { LifeBuoyIcon, LockKeyholeIcon, ScrollTextIcon, ShieldCheckIcon, type LucideIcon } from "lucide-react";
import { useTranslations } from "next-intl";

const ITEMS: { key: "a" | "b" | "c" | "d"; icon: LucideIcon }[] = [
  { key: "a", icon: ShieldCheckIcon },
  { key: "b", icon: LockKeyholeIcon },
  { key: "c", icon: LifeBuoyIcon },
  { key: "d", icon: ScrollTextIcon },
];

/** The safeguarding promises, on a full brand-coloured band. Every line describes a rule the product enforces. */
export function SafetyBand() {
  const t = useTranslations("marketing.safety");
  return (
    <section id="safety" aria-labelledby="safety-title" className="scroll-mt-20 px-4 py-14 sm:py-20">
      <div className="relative mx-auto max-w-6xl overflow-hidden rounded-[2rem] bg-primary px-6 py-10 text-primary-foreground sm:px-12 sm:py-14">
        <span aria-hidden className="pointer-events-none absolute -end-16 -top-20 size-64 rounded-full bg-primary-foreground/10" />
        <span aria-hidden className="pointer-events-none absolute -bottom-24 start-1/3 size-56 rounded-full bg-primary-foreground/10" />
        <div className="relative max-w-2xl">
          <h2 id="safety-title" className="text-3xl font-extrabold tracking-tight text-balance sm:text-4xl">
            {t("title")}
          </h2>
          <p className="mt-3 text-lg text-primary-foreground/85">{t("subtitle")}</p>
        </div>
        <ul className="relative mt-8 grid gap-4 sm:grid-cols-2">
          {ITEMS.map(({ key, icon: Icon }) => (
            <li key={key} className="flex items-start gap-4 rounded-2xl bg-primary-foreground/10 p-4 ring-1 ring-primary-foreground/15">
              <span className="grid size-11 shrink-0 place-items-center rounded-xl bg-primary-foreground/15">
                <Icon className="size-6" aria-hidden />
              </span>
              <p className="pt-1.5 text-base font-semibold">{t(key)}</p>
            </li>
          ))}
        </ul>
      </div>
    </section>
  );
}
