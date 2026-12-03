"use client";

import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice } from "@/components/console/states";
import { errorMessage } from "@/lib/console/errors";
import { DIRECTORY_GC_MS, REFERENCE_STALE_MS, dk, fetchAreas } from "@/lib/tutor-directory/queries";
import { localName } from "@/lib/tutor-directory/view";
import { ChoiceSelect } from "./choice-select";

/** One step of a chosen place: the area and its name as shown. */
export interface AreaStep {
  id: string;
  label: string;
}

/**
 * An area of the caller's country, chosen level by level from `GET /tutor-directory/areas` (the API decides which
 * country). `path` is the chosen chain from the top; its last step is the chosen area. Never an address.
 */
export function AreaPicker({ path, onChange, noneLabel }: { path: readonly AreaStep[]; onChange: (path: AreaStep[]) => void; noneLabel: string }) {
  return <AreaLevel depth={0} path={path} onChange={onChange} noneLabel={noneLabel} />;
}

function AreaLevel({
  depth,
  path,
  onChange,
  noneLabel,
}: {
  depth: number;
  path: readonly AreaStep[];
  onChange: (path: AreaStep[]) => void;
  noneLabel: string;
}) {
  const t = useTranslations("tutorDirectory.area");
  const locale = useLocale();
  const parentId = depth === 0 ? undefined : path[depth - 1]?.id;
  const areas = useQuery({ queryKey: dk.areas(parentId), queryFn: () => fetchAreas(parentId), gcTime: DIRECTORY_GC_MS, staleTime: REFERENCE_STALE_MS, retry: false });

  if (areas.isError) return <ErrorNotice message={errorMessage(areas.error, t("loadFailed"))} onRetry={() => void areas.refetch()} />;
  const options = (areas.data?.areas ?? []).flatMap((area) => (area.id ? [{ value: area.id, label: localName(area.name, locale) || area.code || area.id }] : []));
  // Nothing below the chosen area (or the country has no areas yet): no further choice.
  if (options.length === 0) {
    return depth === 0 && areas.data ? <p className="text-sm text-muted-foreground">{t("none")}</p> : null;
  }
  const chosen = path[depth];

  return (
    <>
      <FormField label={depth === 0 ? t("area") : t("within", { name: path[depth - 1]?.label ?? "" })} className="min-w-48">
        {(props) => (
          <ChoiceSelect
            {...props}
            value={chosen?.id ?? ""}
            noneLabel={depth === 0 ? noneLabel : t("all")}
            options={options}
            onChange={(id) => {
              const option = options.find((o) => o.value === id);
              onChange(option ? [...path.slice(0, depth), { id: option.value, label: option.label }] : path.slice(0, depth));
            }}
          />
        )}
      </FormField>
      {chosen ? <AreaLevel depth={depth + 1} path={path} onChange={onChange} noneLabel={noneLabel} /> : null}
    </>
  );
}
