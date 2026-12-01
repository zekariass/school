import { createNavigation } from "next-intl/navigation";
import { routing } from "./routing";

/** next-intl's navigation for this app's routing. Use `@/i18n/navigation`, whose `Link` also honours the data saver. */
export const { Link: BaseLink, redirect, usePathname, useRouter, getPathname } = createNavigation(routing);
