"use client";

import { useTranslations } from "next-intl";
import { toast } from "sonner";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { ensureOk, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { queryKeys, type ScopeRef } from "@/lib/console/queries";
import { useSubmit } from "./use-submit";

export type OverrideChoice = "INHERIT" | "ON" | "OFF";

export function choiceOf(current: boolean | undefined): OverrideChoice {
  return current === undefined ? "INHERIT" : current ? "ON" : "OFF";
}

/** Inherit, on or off for one feature at one level; "inherit" removes the override. */
export function FeatureOverrideSelect({
  scope,
  featureKey,
  current,
  alsoInvalidate = [],
}: {
  scope: ScopeRef;
  featureKey: string;
  current: boolean | undefined;
  /** Other queries that show the result (a school's effective configuration). */
  alsoInvalidate?: ReadonlyArray<readonly unknown[]>;
}) {
  const t = useTranslations("console");

  const change = useSubmit({
    mutationFn: async (next: OverrideChoice) => {
      const api = getBrowserApi();
      if (next === "INHERIT") {
        return ensureOk(
          await api.DELETE("/api/v1/platform/feature-overrides", {
            params: {
              query: {
                featureKey,
                scopeType: scope.type,
                countryCode: scope.countryCode,
                organizationId: scope.organizationId,
                schoolId: scope.schoolId,
              },
            },
          }),
        );
      }
      return unwrap(
        await api.PUT("/api/v1/platform/feature-overrides", {
          body: { featureKey, scope, enabled: next === "ON" },
        }),
      );
    },
    invalidate: [queryKeys.featureOverrides(scope), ...alsoInvalidate],
    errorFallback: t("saveFailed"),
    onSuccess: () => toast.success(t("featureFlags.saved", { key: featureKey })),
  });

  return (
    <Select value={choiceOf(current)} disabled={change.isPending} onValueChange={(v) => change.mutate(v as OverrideChoice)}>
      <SelectTrigger className="w-full" aria-label={t("featureFlags.overrideFor", { key: featureKey })}>
        <SelectValue />
      </SelectTrigger>
      <SelectContent>
        <SelectItem value="INHERIT">{t("featureFlags.inherit")}</SelectItem>
        <SelectItem value="ON">{t("featureFlags.on")}</SelectItem>
        <SelectItem value="OFF">{t("featureFlags.off")}</SelectItem>
      </SelectContent>
    </Select>
  );
}
