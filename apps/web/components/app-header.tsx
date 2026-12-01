import { getTranslations } from "next-intl/server";
import { FamilyNav } from "@/components/family/family-nav";
import { SiteHeader } from "@/components/site-header";
import { isGuardianOnly } from "@/lib/family/guardian-only";
import type { Me } from "@/lib/server/dal";

/**
 * The top bar of a signed-in page that serves guardians and staff alike: a guardian gets the family navigation pills and the
 * "Parent" label under their name; everybody else the plain bar. The navigation only decides which links are shown: the API
 * decides what each page may read.
 */
export async function AppHeader({ me }: { me: Pick<Me, "displayName" | "memberships" | "scopes"> }) {
  const guardian = isGuardianOnly(me);
  const t = await getTranslations("roles");
  return (
    <SiteHeader
      user={{ name: me.displayName, ...(guardian ? { detail: t("guardian") } : {}) }}
      nav={guardian ? <FamilyNav /> : undefined}
    />
  );
}
