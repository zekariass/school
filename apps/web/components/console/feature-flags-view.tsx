"use client";

import { FlagIcon } from "lucide-react";
import { useQuery } from "@tanstack/react-query";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from "@/components/ui/table";
import { errorMessage } from "@/lib/console/errors";
import {
  fetchDefinitions,
  fetchFeatureOverrides,
  queryKeys,
  type ScopeRef,
} from "@/lib/console/queries";
import { ErrorNotice, LoadingRows } from "./states";
import { FeatureOverrideSelect } from "./feature-override-select";
import { ScopePicker } from "./scope-picker";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";

/** A change at some level can alter the effective configuration of the schools below it. */
function schoolConfigKeys(scope: ScopeRef): ReadonlyArray<readonly unknown[]> {
  return scope.type === "SCHOOL" && scope.schoolId ? [queryKeys.configuration(scope.schoolId)] : [["platform", "school"]];
}

export function FeatureFlagsView() {
  const t = useTranslations("console");
  const [scope, setScope] = useState<ScopeRef | null>({ type: "PLATFORM" });

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={FlagIcon} title={t("featureFlags.title")} description={t("featureFlags.subtitle")} />
      <ScopePicker allowed={["PLATFORM", "COUNTRY", "ORGANIZATION", "SCHOOL"]} onChange={setScope} />
      {scope ? <FeatureTable scope={scope} /> : <p className="text-muted-foreground">{t("scope.pickPrompt")}</p>}
    </div>
  );
}

function FeatureTable({ scope }: { scope: ScopeRef }) {
  const t = useTranslations("console");
  const definitions = useQuery({ queryKey: queryKeys.definitions, queryFn: fetchDefinitions, staleTime: 600_000 });
  const overrides = useQuery({
    queryKey: queryKeys.featureOverrides(scope),
    queryFn: () => fetchFeatureOverrides(scope),
  });

  if (definitions.isPending || overrides.isPending) return <LoadingRows />;
  if (definitions.isError || overrides.isError) {
    const error = definitions.error ?? overrides.error;
    return (
      <ErrorNotice
        message={errorMessage(error, t("loadFailed"))}
        onRetry={() => {
          void definitions.refetch();
          void overrides.refetch();
        }}
      />
    );
  }
  const byKey = new Map(overrides.data.map((o) => [o.featureKey, o]));

  return (
    <div className="rounded-2xl border">
      <Table>
        <TableHeader>
          <TableRow>
            <TableHead>{t("featureFlags.feature")}</TableHead>
            <TableHead>{t("featureFlags.default")}</TableHead>
            <TableHead className="w-48">{t("featureFlags.override")}</TableHead>
          </TableRow>
        </TableHeader>
        <TableBody>
          {definitions.data.features.map((feature) => (
            <FeatureRow
              key={feature.key}
              scope={scope}
              featureKey={feature.key}
              description={feature.description}
              defaultEnabled={feature.defaultEnabled}
              current={byKey.get(feature.key)?.enabled}
            />
          ))}
        </TableBody>
      </Table>
    </div>
  );
}

function FeatureRow({
  scope,
  featureKey,
  description,
  defaultEnabled,
  current,
}: {
  scope: ScopeRef;
  featureKey: string;
  description?: string;
  defaultEnabled: boolean;
  current: boolean | undefined;
}) {
  const t = useTranslations("console");

  return (
    <TableRow>
      <TableCell>
        <div className="font-mono text-sm font-semibold">{featureKey}</div>
        {description ? <div className="text-sm text-muted-foreground">{description}</div> : null}
      </TableCell>
      <TableCell>
        <Badge variant="outline">{defaultEnabled ? t("featureFlags.on") : t("featureFlags.off")}</Badge>
      </TableCell>
      <TableCell>
        <FeatureOverrideSelect scope={scope} featureKey={featureKey} current={current} alsoInvalidate={schoolConfigKeys(scope)} />
      </TableCell>
    </TableRow>
  );
}
