import { ImageIcon, LanguagesIcon, UsersIcon, WifiOffIcon } from "lucide-react";
import { useTranslations } from "next-intl";

const ITEMS = [
  { key: "languages", icon: LanguagesIcon },
  { key: "offline", icon: WifiOffIcon },
  { key: "consent", icon: ImageIcon },
  { key: "family", icon: UsersIcon },
] as const;

/** Four true statements about the product, in a row of pills. */
export function TrustStrip() {
  const t = useTranslations("marketing.trust");
  return (
    <section className="border-y bg-card">
      <ul className="mx-auto grid max-w-6xl gap-3 px-4 py-5 sm:grid-cols-2 lg:grid-cols-4">
        {ITEMS.map(({ key, icon: Icon }) => (
          <li key={key} className="flex items-center gap-3 text-sm font-semibold">
            <span className="grid size-10 shrink-0 place-items-center rounded-full bg-accent text-accent-foreground">
              <Icon className="size-5" aria-hidden />
            </span>
            {t(key)}
          </li>
        ))}
      </ul>
    </section>
  );
}
