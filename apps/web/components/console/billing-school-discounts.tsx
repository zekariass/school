"use client";

import { useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { BadgePercentIcon, PlusIcon, SearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { useFormatDate } from "@/components/calendar-preference";
import { ConfirmDialog } from "@/components/school/confirm-dialog";
import { FormDialog } from "@/components/school/form-dialog";
import { ToneBadge } from "@/components/tutors/shared";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { BILLING_GC_MS } from "@/lib/console/billing";
import { errorMessage } from "@/lib/console/errors";
import {
  createSchoolDiscount,
  DISCOUNT_REASONS,
  fetchCurrentDiscounts,
  fetchSchoolDiscounts,
  NOTE_MAX,
  parsePercent,
  parseSchoolId,
  percentText,
  revokeSchoolDiscount,
  sbkc,
  type DiscountReason,
  type SchoolDiscount,
} from "@/lib/console/school-billing";
import { FormField } from "./form-field";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "./states";
import { useSubmit } from "./use-submit";

const TONE: Record<string, "good" | "neutral"> = { ACTIVE: "good", SCHEDULED: "neutral" };

/**
 * Per-school discounts (M31): a percentage off a school's plan with a reason code, from a day and optionally until one, set by a
 * platform billing person. A discount reaches invoices issued while it is in force (never one already issued) and is revoked, never
 * edited. A school is found by its id (from the schools page), never by a name typed here.
 */
export function SchoolDiscountsTab() {
  const t = useTranslations("console.schoolBilling.discounts");
  const [typed, setTyped] = useState("");
  const [schoolId, setSchoolId] = useState<string | null>(null);
  const [badId, setBadId] = useState(false);
  return (
    <div className="flex flex-col gap-6" data-testid="school-discounts">
      <p className="text-sm text-muted-foreground">{t("intro")}</p>
      <form
        className="flex flex-wrap items-end gap-2"
        onSubmit={(e) => {
          e.preventDefault();
          const id = parseSchoolId(typed);
          setBadId(id === null);
          setSchoolId(id);
        }}
      >
        <FormField label={t("schoolId")} hint={t("schoolIdHint")} error={badId ? t("schoolIdInvalid") : null} className="min-w-72 flex-1">
          {(props) => <Input {...props} value={typed} onChange={(e) => setTyped(e.target.value)} autoComplete="off" />}
        </FormField>
        <Button type="submit" className="min-h-11">
          <SearchIcon aria-hidden />
          {t("open")}
        </Button>
      </form>
      {schoolId ? <SchoolDiscounts schoolId={schoolId} /> : null}
      <CurrentDiscounts onOpen={(id) => {
        setTyped(id);
        setSchoolId(id);
        setBadId(false);
      }} />
    </div>
  );
}

function DiscountRow({ discount, onRevoke, onOpen }: { discount: SchoolDiscount; onRevoke?: () => void; onOpen?: () => void }) {
  const t = useTranslations("console.schoolBilling.discounts");
  const formatDate = useFormatDate();
  return (
    <li className="flex flex-wrap items-center justify-between gap-2 rounded-2xl border bg-card px-4 py-3" data-testid="school-discount">
      <div className="flex flex-col">
        <span className="font-semibold">
          {discount.schoolName ?? discount.schoolId} · {t("percent", { percent: percentText(discount.percentBasisPoints ?? 0) })}
        </span>
        <span className="text-sm text-muted-foreground">
          {t(`reason.${discount.reasonCode}`)} · {discount.endsOn ? t("window", { from: formatDate(discount.startsOn), to: formatDate(discount.endsOn) }) : t("from", { from: formatDate(discount.startsOn) })}
        </span>
        {discount.note ? <span className="text-sm whitespace-pre-wrap">{discount.note}</span> : null}
      </div>
      <div className="flex items-center gap-2">
        <ToneBadge tone={TONE[discount.state] ?? "neutral"}>{t(`state.${discount.state}`)}</ToneBadge>
        {onOpen ? (
          <Button variant="outline" className="min-h-11" onClick={onOpen}>
            {t("openSchool")}
          </Button>
        ) : null}
        {onRevoke && (discount.state === "ACTIVE" || discount.state === "SCHEDULED") ? (
          <Button variant="outline" className="min-h-11" onClick={onRevoke}>
            {t("revoke")}
          </Button>
        ) : null}
      </div>
    </li>
  );
}

export function SchoolDiscounts({ schoolId }: { schoolId: string }) {
  const t = useTranslations("console.schoolBilling.discounts");
  const [adding, setAdding] = useState(false);
  const [revoking, setRevoking] = useState<SchoolDiscount | null>(null);
  const list = useQuery({ queryKey: sbkc.schoolDiscounts(schoolId), queryFn: () => fetchSchoolDiscounts(schoolId), gcTime: BILLING_GC_MS, retry: false });
  const revoke = useSubmit({
    mutationFn: (id: string) => revokeSchoolDiscount(schoolId, id),
    invalidate: [sbkc.discounts],
    successMessage: t("revoked"),
    errorFallback: t("revokeFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setRevoking(null),
  });
  return (
    <section aria-labelledby="school-discounts-one" className="flex flex-col gap-3">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <h3 id="school-discounts-one" className="text-lg font-extrabold">
          {t("ofSchool")}
        </h3>
        <Button className="min-h-11" onClick={() => setAdding(true)} disabled={!list.isSuccess}>
          <PlusIcon aria-hidden />
          {t("add")}
        </Button>
      </div>
      {list.isPending ? <LoadingRows rows={2} /> : null}
      {list.isError ? <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} /> : null}
      {list.isSuccess && list.data.length === 0 ? <EmptyNotice icon={BadgePercentIcon}>{t("none")}</EmptyNotice> : null}
      {list.isSuccess && list.data.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {list.data.map((d) => (
            <DiscountRow key={d.id} discount={d} onRevoke={() => setRevoking(d)} />
          ))}
        </ul>
      ) : null}
      {adding ? <AddDiscountDialog schoolId={schoolId} onClose={() => setAdding(false)} /> : null}
      {revoking ? (
        <ConfirmDialog
          title={t("revokeTitle")}
          description={t("revokeBody")}
          confirmLabel={t("revoke")}
          pending={revoke.isPending}
          error={revoke.isError ? errorMessage(revoke.error, t("revokeFailed")) : null}
          onConfirm={() => revoke.mutate(revoking.id)}
          onClose={() => setRevoking(null)}
        />
      ) : null}
    </section>
  );
}

function AddDiscountDialog({ schoolId, onClose }: { schoolId: string; onClose: () => void }) {
  const t = useTranslations("console.schoolBilling.discounts");
  const [percent, setPercent] = useState("");
  const [reason, setReason] = useState<DiscountReason>("PILOT");
  const [note, setNote] = useState("");
  const [startsOn, setStartsOn] = useState("");
  const [endsOn, setEndsOn] = useState("");
  const [problem, setProblem] = useState<string | null>(null);
  const save = useSubmit({
    mutationFn: (body: Parameters<typeof createSchoolDiscount>[1], key) => createSchoolDiscount(schoolId, body, key),
    invalidate: [sbkc.discounts],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: onClose,
  });
  function submit() {
    const bp = parsePercent(percent);
    if (bp === null || bp < 1) {
      setProblem(t("percentInvalid"));
      return;
    }
    setProblem(null);
    save.mutate({
      percentBasisPoints: bp,
      reasonCode: reason,
      ...(note.trim() ? { note: note.trim() } : {}),
      ...(startsOn ? { startsOn } : {}),
      ...(endsOn ? { endsOn } : {}),
    });
  }
  return (
    <FormDialog
      title={t("addTitle")}
      description={t("addBody")}
      icon={BadgePercentIcon}
      submitLabel={t("save")}
      pending={save.isPending}
      error={problem ?? (save.isError ? errorMessage(save.error, t("saveFailed")) : null)}
      onSubmit={submit}
      onClose={onClose}
    >
      <FormField label={t("percentLabel")}>{(props) => <Input {...props} inputMode="decimal" value={percent} onChange={(e) => setPercent(e.target.value)} />}</FormField>
      <FormField label={t("reasonLabel")}>
        {(props) => (
          <Select value={reason} onValueChange={(v) => setReason(v as DiscountReason)}>
            <SelectTrigger {...props} className="w-full">
              <SelectValue />
            </SelectTrigger>
            <SelectContent>
              {DISCOUNT_REASONS.map((r) => (
                <SelectItem key={r} value={r}>
                  {t(`reason.${r}`)}
                </SelectItem>
              ))}
            </SelectContent>
          </Select>
        )}
      </FormField>
      <FormField label={t("startsOn")} hint={t("startsOnHint")}>{(props) => <Input {...props} type="date" value={startsOn} onChange={(e) => setStartsOn(e.target.value)} />}</FormField>
      <FormField label={t("endsOn")} hint={t("endsOnHint")}>{(props) => <Input {...props} type="date" value={endsOn} onChange={(e) => setEndsOn(e.target.value)} />}</FormField>
      <FormField label={t("noteLabel")} hint={t("noteHint", { max: NOTE_MAX })}>
        {(props) => <Textarea {...props} maxLength={NOTE_MAX} value={note} onChange={(e) => setNote(e.target.value)} />}
      </FormField>
    </FormDialog>
  );
}

function CurrentDiscounts({ onOpen }: { onOpen: (schoolId: string) => void }) {
  const t = useTranslations("console.schoolBilling.discounts");
  const list = useInfiniteQuery({
    queryKey: sbkc.discounts,
    queryFn: ({ pageParam }) => fetchCurrentDiscounts(pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (page) => page.nextCursor ?? undefined,
    gcTime: BILLING_GC_MS,
    retry: false,
  });
  const items = list.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <section aria-labelledby="school-discounts-current" className="flex flex-col gap-3">
      <h3 id="school-discounts-current" className="text-lg font-extrabold">
        {t("current")}
      </h3>
      {list.isPending ? <LoadingRows rows={2} /> : null}
      {list.isError ? <ErrorNotice message={errorMessage(list.error, t("loadFailed"))} onRetry={() => void list.refetch()} /> : null}
      {list.isSuccess && items.length === 0 ? <EmptyNotice icon={BadgePercentIcon}>{t("noneCurrent")}</EmptyNotice> : null}
      {items.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {items.map((d) => (
            <DiscountRow key={d.id} discount={d} onOpen={() => onOpen(d.schoolId)} />
          ))}
        </ul>
      ) : null}
      <LoadMore hasMore={list.hasNextPage} loading={list.isFetchingNextPage} onClick={() => void list.fetchNextPage()} />
    </section>
  );
}
