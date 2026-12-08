"use client";

import { MapPinIcon } from "lucide-react";
import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { useState } from "react";
import { FormField } from "@/components/console/form-field";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { useSubmit } from "@/components/console/use-submit";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { getBrowserApi } from "@/lib/api-client";
import { unwrap } from "@/lib/api-error";
import { errorMessage } from "@/lib/console/errors";
import {
  AREA_NAME_MAX,
  CONTACT_MAX,
  areaName,
  isDirty,
  parentFor,
  toAddressForm,
  toAddressRequest,
  withLevel,
  type AddressData,
  type AddressForm,
  type AddressLevel,
  type LevelValue,
} from "@/lib/school/address";
import { sk } from "@/lib/school/queries";
import { SelectField } from "./fields";
import { useSchool } from "./school-context";

const addressKey = (schoolId: string) => ["school", schoolId, "address"] as const;

/** The value of the list entry that keeps text typed before the level had areas to choose from. */
const TYPED = "__typed__";

async function fetchAreas(country: string, level: number, parent: string | undefined) {
  const areas = [];
  let cursor: string | undefined;
  do {
    const page = unwrap(
      await getBrowserApi().GET("/api/v1/reference/countries/{code}/administrative-areas", {
        params: { path: { code: country }, query: { level, parent, cursor, limit: 100 } },
      }),
    );
    areas.push(...page.items);
    cursor = page.nextCursor ?? undefined;
  } while (cursor);
  return areas;
}

/** The school's address and the contact lines printed on its report cards and transcripts. */
export function SchoolAddressSection() {
  const t = useTranslations("school.settings.address");
  const locale = useLocale();
  const { school } = useSchool();
  const address = useQuery({
    queryKey: [...addressKey(school.id), locale],
    queryFn: async () =>
      unwrap(await getBrowserApi().GET("/api/v1/schools/{schoolId}/address", { params: { path: { schoolId: school.id } } })),
  });

  return (
    <section id="school-address" aria-labelledby="school-address-title" className="scroll-mt-24">
      <Card className="gap-0 py-0">
        <header className="flex items-center gap-3 border-b px-5 py-4">
          <span aria-hidden className="grid size-11 shrink-0 place-items-center rounded-2xl bg-accent">
            <MapPinIcon className="size-5 text-primary" />
          </span>
          <div className="min-w-0">
            <h2 id="school-address-title" className="text-lg font-extrabold">
              {t("title")}
            </h2>
            <p className="text-sm text-muted-foreground">{t("description")}</p>
          </div>
        </header>
        <CardContent className="px-5 py-4">
          {address.isPending ? (
            <LoadingRows rows={2} />
          ) : address.isError ? (
            <ErrorNotice message={errorMessage(address.error, t("loadFailed"))} onRetry={() => void address.refetch()} />
          ) : (
            // Remounted when the stored address changes, so the fields show what was saved.
            <AddressFields key={JSON.stringify(address.data)} address={address.data} country={address.data.countryCode} />
          )}
        </CardContent>
      </Card>
    </section>
  );
}

function AddressFields({ address, country }: { address: AddressData & { schoolPhone?: string | null }; country: string }) {
  const t = useTranslations("school.settings.address");
  const { school } = useSchool();
  const [form, setForm] = useState<AddressForm>(() => toAddressForm(address));
  const save = useSubmit({
    mutationFn: async (next: AddressForm) =>
      unwrap(
        await getBrowserApi().PUT("/api/v1/schools/{schoolId}/address", {
          params: { path: { schoolId: school.id } },
          body: toAddressRequest(next),
        }),
      ),
    // the contact lines are school settings too
    invalidate: [addressKey(school.id), sk.configuration(school.id)],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
  });
  const dirty = isDirty(form, address);

  const contact = (field: "phone" | "poBox" | "fax", hint?: string) => (
    <FormField label={t(field)} hint={hint}>
      {(props) => (
        <Input
          {...props}
          type={field === "poBox" ? "text" : "tel"}
          maxLength={CONTACT_MAX}
          value={form[field]}
          onChange={(e) => setForm({ ...form, [field]: e.target.value })}
        />
      )}
    </FormField>
  );

  return (
    <form
      className="flex flex-col gap-4"
      onSubmit={(e) => {
        e.preventDefault();
        save.mutate(form);
      }}
    >
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {address.levels.map((level) => (
          <LevelField
            key={level.level}
            country={country}
            level={level}
            value={form.levels[level.level] ?? { areaId: null, name: "" }}
            under={parentFor(form, level.level)}
            onChange={(value) => setForm(withLevel(form, level.level, value))}
          />
        ))}
      </div>
      <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {contact("phone", address.schoolPhone ? t("phoneHint", { phone: address.schoolPhone }) : undefined)}
        {contact("poBox")}
        {contact("fax")}
      </div>
      {save.isError ? (
        <p role="alert" className="text-sm font-medium text-destructive">
          {errorMessage(save.error, t("saveFailed"))}
        </p>
      ) : null}
      {dirty || save.isPending ? (
        <div className="flex gap-2">
          <Button type="submit" disabled={save.isPending}>
            {save.isPending ? t("saving") : t("save")}
          </Button>
        </div>
      ) : null}
    </form>
  );
}

function LevelField({
  country,
  level,
  value,
  under,
  onChange,
}: {
  country: string;
  level: AddressLevel;
  value: LevelValue;
  under: { enabled: boolean; parent: string | undefined };
  onChange: (value: LevelValue) => void;
}) {
  const t = useTranslations("school.settings.address");
  const locale = useLocale();
  const areas = useQuery({
    queryKey: ["reference", "areas", country, level.level, under.parent ?? null],
    queryFn: () => fetchAreas(country, level.level, under.parent),
    enabled: under.enabled,
    staleTime: 600_000,
  });
  const label = level.required ? level.label : t("optional", { label: level.label });
  const options = under.enabled ? (areas.data ?? []) : [];

  if (options.length > 0) {
    const kept = level.name ? [{ value: TYPED, label: t("typed", { name: level.name }) }] : [];
    return (
      <SelectField
        label={label}
        value={value.areaId ?? (value.name ? TYPED : "")}
        noneLabel={t("none")}
        options={[...kept, ...options.map((a) => ({ value: a.id, label: areaName(a.nameI18n, locale) }))]}
        onChange={(next) =>
          onChange(next === TYPED ? { areaId: null, name: level.name ?? "" } : { areaId: next || null, name: "" })
        }
      />
    );
  }
  return (
    <FormField label={label}>
      {(props) => (
        <Input
          {...props}
          maxLength={AREA_NAME_MAX}
          // while the list of areas is still on its way, typing would be thrown away
          disabled={under.enabled && areas.isPending}
          value={value.name}
          onChange={(e) => onChange({ areaId: null, name: e.target.value })}
        />
      )}
    </FormField>
  );
}
