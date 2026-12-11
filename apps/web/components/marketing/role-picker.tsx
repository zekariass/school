import { BackpackIcon, HeartHandshakeIcon, PresentationIcon, SchoolIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { DocumentLink } from "@/components/document-link";
import { Link } from "@/i18n/navigation";
import { cn } from "@/lib/utils";

const ROLES = [
  { key: "teacher", href: "/sign-in", icon: PresentationIcon, tone: "bg-grape-100 text-grape-700 dark:bg-grape-900/60 dark:text-grape-200" },
  { key: "parent", href: "/sign-in", icon: HeartHandshakeIcon, tone: "bg-coral-100 text-coral-700 dark:bg-coral-900/60 dark:text-coral-200" },
  { key: "student", href: "/student-code", icon: BackpackIcon, tone: "bg-sky-100 text-sky-700 dark:bg-sky-900/60 dark:text-sky-200" },
  { key: "leader", href: "/sign-in", icon: SchoolIcon, tone: "bg-sunshine-100 text-sunshine-700 dark:bg-sunshine-900/60 dark:text-sunshine-200" },
] as const;

/** "Get started as a…": the four kinds of people send them to the right sign-in (students use their class code). */
export function RolePicker() {
  const t = useTranslations("marketing");
  return (
    <div>
      <h2 id="role-picker" className="text-sm font-bold tracking-wide text-muted-foreground uppercase">
        {t("hero.pickerTitle")}
      </h2>
      <ul aria-labelledby="role-picker" className="mt-3 grid grid-cols-2 gap-3 sm:grid-cols-4">
        {ROLES.map(({ key, href, icon: Icon, tone }) => {
          // The class-code sign-in is a whole document load: its camera is allowed on its own response (Permissions-Policy).
          const Anchor = href === "/student-code" ? DocumentLink : Link;
          return (
          <li key={key}>
            <Anchor
              href={href}
              className="group flex h-full flex-col items-center gap-2 rounded-2xl border bg-card p-4 text-center shadow-xs transition-all outline-none hover:-translate-y-0.5 hover:border-primary/40 hover:shadow-md focus-visible:ring-[3px] focus-visible:ring-ring/50"
            >
              <span className={cn("grid size-12 place-items-center rounded-2xl transition-transform group-hover:scale-105", tone)}>
                <Icon className="size-6" aria-hidden />
              </span>
              <span className="text-base font-bold">{t(`roles.${key}`)}</span>
              <span className="text-xs leading-snug text-muted-foreground">{t(`roles.${key}Hint`)}</span>
            </Anchor>
          </li>
          );
        })}
      </ul>
    </div>
  );
}
