import { BackpackIcon, HeartHandshakeIcon, PresentationIcon, SchoolIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { DocumentLink } from "@/components/document-link";
import { Link } from "@/i18n/navigation";
import { cn } from "@/lib/utils";

const ROLES = [
  { key: "teacher", href: "/sign-in", icon: PresentationIcon, tone: "bg-primary-soft text-brand" },
  { key: "parent", href: "/sign-in", icon: HeartHandshakeIcon, tone: "bg-primary-soft text-brand" },
  { key: "student", href: "/student-code", icon: BackpackIcon, tone: "bg-highlight text-highlight-foreground" },
  { key: "leader", href: "/sign-in", icon: SchoolIcon, tone: "bg-primary-soft text-brand" },
] as const;

/** "Get started as a…": the four kinds of people send them to the right sign-in (students use their class code). */
export function RolePicker() {
  const t = useTranslations("marketing");
  return (
    <div>
      <h2 id="role-picker" className="text-overline text-muted-foreground">
        {t("hero.pickerTitle")}
      </h2>
      <ul aria-labelledby="role-picker" className="mt-3 grid grid-cols-2 gap-3">
        {ROLES.map(({ key, href, icon: Icon, tone }) => {
          // The class-code sign-in is a whole document load: its camera is allowed on its own response (Permissions-Policy).
          const Anchor = href === "/student-code" ? DocumentLink : Link;
          return (
          <li key={key}>
            <Anchor
              href={href}
              className="group flex h-full flex-col items-start gap-2 rounded-lg border bg-card p-4 text-start transition-all outline-none hover:border-primary/40 focus-visible:ring-2 focus-visible:ring-ring focus-visible:ring-offset-2 focus-visible:ring-offset-background"
            >
              <span className={cn("grid size-11 place-items-center rounded-md", tone)}>
                <Icon className="size-6" aria-hidden />
              </span>
              <span className="font-heading text-heading">{t(`roles.${key}`)}</span>
              <span className="text-callout text-muted-foreground">{t(`roles.${key}Hint`)}</span>
            </Anchor>
          </li>
          );
        })}
      </ul>
    </div>
  );
}
