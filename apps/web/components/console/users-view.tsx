"use client";

import { useInfiniteQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { LifeBuoyIcon, LockIcon, LockOpenIcon, ShieldOffIcon, UserSearchIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useId, useState } from "react";
import { useFormatInstant } from "@/components/calendar-preference";
import { PhoneCountryPicker } from "@/components/phone-country-picker";
import { usePhoneCountry } from "@/components/use-phone-country";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from "@/components/ui/select";
import { Textarea } from "@/components/ui/textarea";
import { useRouter } from "@/i18n/navigation";
import { ApiRequestError, unwrap } from "@/lib/api-error";
import { getBrowserApi } from "@/lib/api-client";
import { P } from "@/lib/console/permissions";
import {
  LOCK_REASONS,
  PLATFORM_GC_MS,
  SUPPORT_REASONS,
  fetchLockHistory,
  pak,
  searchUser,
  type LockReason,
  type LockState,
  type SupportReason,
  type SupportSession,
  type UserSummary,
} from "@/lib/console/platform-admin";
import { NOTE_MAX, REASON_MAX, REASON_MIN, noteProblem, reasonProblem } from "@/lib/console/support";
import { SECOND_FACTOR_RESET_REASONS, resetUserSecondFactor, type SecondFactorResetReason } from "@/lib/second-factor";
import { SEARCH_KINDS, parseUserSearch, type SearchKind, type SearchProblem } from "@/lib/console/user-search";
import { shortId } from "@/lib/short-id";
import { useCan } from "./console-context";
import { FormField } from "./form-field";
import { ProblemNotice } from "./problem-notice";
import { EmptyNotice, ErrorNotice, LoadingRows, LoadMore } from "./states";
import { useSubmit } from "./use-submit";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Notice } from "@/components/ui/notice";

/**
 * Find one account by exactly one exact criterion. What is typed stays in this component's state: it is never put in the
 * address, storage, a query key or a log, and the result (masked contact data) is dropped when the screen is left.
 */
export function UsersView() {
  const t = useTranslations("console");
  const id = useId();
  const phoneCountry = usePhoneCountry();
  const [kind, setKind] = useState<SearchKind>("phone");
  const [value, setValue] = useState("");
  const [problem, setProblem] = useState<SearchProblem | null>(null);
  const [user, setUser] = useState<UserSummary | null>(null);

  const search = useMutation({
    gcTime: 0,
    mutationFn: async (input: { kind: SearchKind; value: string }) => {
      const parsed = await parseUserSearch(input.kind, input.value, {
        region: phoneCountry.regionCode,
        country: phoneCountry.country?.code,
      });
      if (!parsed.ok) throw new SearchInputError(parsed.problem);
      return searchUser(parsed.query);
    },
    onMutate: () => {
      setUser(null);
      setProblem(null);
    },
    onSuccess: (found) => setUser(found),
    onError: (error) => {
      if (error instanceof SearchInputError) setProblem(error.problem);
    },
  });
  const notFound = search.error instanceof ApiRequestError && search.error.status === 404;
  const failed = search.isError && !(search.error instanceof SearchInputError) && !notFound;

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={UserSearchIcon} title={t("users.title")} description={t("users.subtitle")} />

      <form
        noValidate
        className="flex max-w-xl flex-col gap-4"
        onSubmit={(event) => {
          event.preventDefault();
          search.mutate({ kind, value });
        }}
      >
        <FormField label={t("users.searchBy")}>
          {(props) => (
            <Select
              value={kind}
              onValueChange={(next) => {
                setKind(next as SearchKind);
                setValue("");
                setProblem(null);
              }}
            >
              <SelectTrigger {...props} className="w-full">
                <SelectValue />
              </SelectTrigger>
              <SelectContent>
                {SEARCH_KINDS.map((k) => (
                  <SelectItem key={k} value={k}>
                    {t(`users.kind.${k}`)}
                  </SelectItem>
                ))}
              </SelectContent>
            </Select>
          )}
        </FormField>

        {kind === "phone" && phoneCountry.showPicker ? (
          <PhoneCountryPicker
            countries={phoneCountry.countries}
            value={phoneCountry.country?.code}
            onChange={phoneCountry.select}
            disabled={search.isPending}
          />
        ) : null}

        <FormField
          label={t(`users.kind.${kind}`)}
          hint={t(`users.hint.${kind}`)}
          error={problem ? t(`users.problem.${problem}`) : null}
        >
          {(props) => (
            <Input
              {...props}
              name={`${id}-criterion`}
              type={kind === "email" ? "email" : kind === "phone" ? "tel" : "text"}
              inputMode={kind === "phone" ? "tel" : undefined}
              spellCheck={false}
              autoComplete="off"
              autoCapitalize="off"
              className={kind === "id" ? "font-mono" : undefined}
              value={value}
              onChange={(e) => setValue(e.target.value)}
              disabled={search.isPending}
            />
          )}
        </FormField>
        <div>
          <Button type="submit" size="lg" disabled={search.isPending || (kind === "phone" && phoneCountry.loading)}>
            {search.isPending ? t("users.searching") : t("users.search")}
          </Button>
        </div>
      </form>

      {search.isPending ? <LoadingRows rows={1} /> : null}
      {notFound ? <EmptyNotice>{t("users.noMatch")}</EmptyNotice> : null}
      {failed ? <ProblemNotice error={search.error} fallback={t("loadFailed")} /> : null}
      {user ? <UserCard key={user.id} user={user} onStatus={(status) => setUser({ ...user, status })} /> : null}
    </div>
  );
}

class SearchInputError extends Error {
  constructor(readonly problem: SearchProblem) {
    super(problem);
  }
}

export function UserCard({ user, onStatus }: { user: UserSummary; onStatus: (status: UserSummary["status"]) => void }) {
  const t = useTranslations("console");
  const tf = useTranslations("secondFactor.console");
  const formatInstant = useFormatInstant();
  const canLock = useCan(P.usersLock);
  const canSupport = useCan(P.supportView);
  const canResetFactor = useCan(P.usersMfaReset);
  const [dialog, setDialog] = useState<"lock" | "unlock" | "support" | "factor" | null>(null);
  const [secondFactor, setSecondFactor] = useState(user.secondFactor);
  const [factorReset, setFactorReset] = useState(false);
  const [history, setHistory] = useState(false);

  const locked = user.status === "LOCKED";
  const details: Array<[string, React.ReactNode]> = [
    [t("users.card.phone"), user.maskedPhone ?? "—"],
    [t("users.card.email"), user.maskedEmail ?? "—"],
    [t("users.card.type"), t(`users.accountType.${user.accountType}`)],
    [t("users.card.created"), formatInstant(user.createdAt)],
  ];

  return (
    <>
      <Card>
        <CardHeader>
          <CardTitle className="flex flex-wrap items-center gap-3">
            <span>{user.displayName}</span>
            <Badge variant={locked ? "destructive" : user.status === "ACTIVE" ? "success" : "outline"}>
              {t(`users.status.${user.status}`)}
            </Badge>
            {secondFactor ? <Badge variant="outline">{tf("badge")}</Badge> : null}
          </CardTitle>
          {user.platformRoles.length ? (
            <CardDescription className="flex flex-wrap items-center gap-2">
              {t("users.card.roles")}
              {user.platformRoles.map((role) => (
                <Badge key={role} variant="outline" className="font-mono">
                  {role}
                </Badge>
              ))}
            </CardDescription>
          ) : null}
        </CardHeader>
        <CardContent className="flex flex-col gap-5">
          <dl className="grid gap-x-6 gap-y-3 sm:grid-cols-2">
            {details.map(([label, value]) => (
              <div key={label} className="flex flex-col">
                <dt className="text-sm text-muted-foreground">{label}</dt>
                <dd className="font-semibold">{value}</dd>
              </div>
            ))}
          </dl>
          {factorReset ? (
            <p role="status" className="rounded-xl bg-success/10 p-3 text-sm font-medium text-success">
              {tf("resetDone")}
            </p>
          ) : null}
          <div className="flex flex-wrap gap-2">
            {canLock ? (
              locked ? (
                <Button variant="outline" onClick={() => setDialog("unlock")}>
                  <LockOpenIcon className="size-4" aria-hidden />
                  {t("users.unlock")}
                </Button>
              ) : (
                <Button variant="outline" onClick={() => setDialog("lock")}>
                  <LockIcon className="size-4" aria-hidden />
                  {t("users.lock")}
                </Button>
              )
            ) : null}
            {canResetFactor && secondFactor ? (
              <Button variant="outline" onClick={() => setDialog("factor")}>
                <ShieldOffIcon className="size-4" aria-hidden />
                {tf("reset")}
              </Button>
            ) : null}
            {canSupport ? (
              <Button variant="outline" onClick={() => setDialog("support")}>
                <LifeBuoyIcon className="size-4" aria-hidden />
                {t("users.openSupport")}
              </Button>
            ) : null}
            {canLock ? (
              <Button variant="ghost" aria-expanded={history} onClick={() => setHistory((open) => !open)}>
                {history ? t("users.history.hide") : t("users.history.show")}
              </Button>
            ) : null}
          </div>
        </CardContent>
      </Card>

      {canLock && history ? <LockHistory userId={user.id} /> : null}

      {dialog === "lock" || dialog === "unlock" ? (
        <LockDialog
          user={user}
          mode={dialog}
          onClose={() => setDialog(null)}
          onDone={(state) => {
            onStatus(state.status);
            setDialog(null);
          }}
        />
      ) : null}
      {dialog === "support" ? <SupportOpenDialog user={user} onClose={() => setDialog(null)} /> : null}
      {dialog === "factor" ? (
        <SecondFactorResetDialog
          user={user}
          onClose={() => setDialog(null)}
          onDone={() => {
            setSecondFactor(false);
            setFactorReset(true);
            setDialog(null);
          }}
        />
      ) : null}
    </>
  );
}

/**
 * U-51: removes another account's second factor (a lost phone). A reason code is required; every session of the account ends and
 * its owner is told. The administrator's own fresh second factor is asked for by the step-up dialog. No `Idempotency-Key`: a repeat
 * is a harmless 409.
 */
function SecondFactorResetDialog({
  user,
  onClose,
  onDone,
}: {
  user: Pick<UserSummary, "id" | "displayName">;
  onClose: () => void;
  onDone: () => void;
}) {
  const t = useTranslations("console");
  const tf = useTranslations("secondFactor.console");
  const [reasonCode, setReasonCode] = useState<SecondFactorResetReason | "">("");
  const submit = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (!reasonCode) throw new Error("reason");
      await resetUserSecondFactor(user.id, reasonCode);
    },
    onSuccess: () => onDone(),
  });

  return (
    <Dialog open onOpenChange={(open) => !open && !submit.isPending && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{tf("resetTitle", { name: user.displayName })}</DialogTitle>
          <DialogDescription>{tf("resetBody")}</DialogDescription>
        </DialogHeader>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (reasonCode) submit.mutate();
          }}
        >
          <FormField label={tf("reason")}>
            {(props) => (
              <Select value={reasonCode} onValueChange={(v) => setReasonCode(v as SecondFactorResetReason)}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue placeholder={tf("reasonChoose")} />
                </SelectTrigger>
                <SelectContent>
                  {SECOND_FACTOR_RESET_REASONS.map((code) => (
                    <SelectItem key={code} value={code}>
                      {tf(`reasonCode.${code}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          {submit.isError ? <ProblemNotice error={submit.error} fallback={t("saveFailed")} /> : null}
          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose} disabled={submit.isPending}>
              {t("cancel")}
            </Button>
            <Button type="submit" variant="destructive" disabled={!reasonCode || submit.isPending}>
              {submit.isPending ? t("saving") : tf("resetConfirm")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

/** Lock or unlock: a reason code (required), an optional plain-text note, and the confirmation. No `Idempotency-Key`: a repeat is a harmless 409. */
export function LockDialog({
  user,
  mode,
  onClose,
  onDone,
}: {
  user: Pick<UserSummary, "id" | "displayName">;
  mode: "lock" | "unlock";
  onClose: () => void;
  onDone: (state: LockState) => void;
}) {
  const t = useTranslations("console");
  const queryClient = useQueryClient();
  const [reasonCode, setReasonCode] = useState<LockReason | "">("");
  const [note, setNote] = useState("");
  const tooLong = noteProblem(note) === "long";

  const submit = useMutation({
    gcTime: 0,
    mutationFn: async () => {
      if (!reasonCode) throw new Error("reason");
      const body = { reasonCode, ...(note.trim() ? { note: note.trim() } : {}) };
      const api = getBrowserApi();
      const path = { params: { path: { userId: user.id } }, body };
      return unwrap(
        mode === "lock"
          ? await api.POST("/api/v1/platform/users/{userId}/lock", path)
          : await api.POST("/api/v1/platform/users/{userId}/unlock", path),
      );
    },
    onSuccess: async (state) => {
      await queryClient.invalidateQueries({ queryKey: pak.lockHistory(user.id) });
      onDone(state);
    },
  });

  return (
    <Dialog open onOpenChange={(open) => !open && !submit.isPending && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t(`users.${mode}Title`, { name: user.displayName })}</DialogTitle>
          <DialogDescription>{t(`users.${mode}Body`)}</DialogDescription>
        </DialogHeader>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            if (reasonCode && !tooLong) submit.mutate();
          }}
        >
          <FormField label={t("users.reason")}>
            {(props) => (
              <Select value={reasonCode} onValueChange={(v) => setReasonCode(v as LockReason)}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue placeholder={t("users.reasonChoose")} />
                </SelectTrigger>
                <SelectContent>
                  {LOCK_REASONS.map((code) => (
                    <SelectItem key={code} value={code}>
                      {t(`users.reasonCode.${code}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          <FormField
            label={t("users.note")}
            hint={t("users.noteHint", { count: note.trim().length, max: NOTE_MAX })}
            error={tooLong ? t("users.noteTooLong", { max: NOTE_MAX }) : null}
          >
            {(props) => <Textarea {...props} value={note} onChange={(e) => setNote(e.target.value)} rows={3} />}
          </FormField>
          {submit.isError ? <ProblemNotice error={submit.error} fallback={t("saveFailed")} /> : null}
          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose} disabled={submit.isPending}>
              {t("cancel")}
            </Button>
            <Button
              type="submit"
              variant={mode === "lock" ? "destructive" : "default"}
              disabled={!reasonCode || tooLong || submit.isPending}
            >
              {submit.isPending ? t("saving") : t(`users.${mode}Confirm`)}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}

/** The lock history of one account. Notes appear only here, as plain text, and are dropped soon after the panel closes. */
function LockHistory({ userId }: { userId: string }) {
  const t = useTranslations("console");
  const formatInstant = useFormatInstant();
  const history = useInfiniteQuery({
    queryKey: pak.lockHistory(userId),
    queryFn: ({ pageParam }) => fetchLockHistory(userId, pageParam),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.nextCursor,
    gcTime: PLATFORM_GC_MS,
  });
  const rows = history.data?.pages.flatMap((p) => p.items) ?? [];

  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("users.history.title")}</CardTitle>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        {history.isPending ? (
          <LoadingRows rows={2} />
        ) : history.isError ? (
          <ErrorNotice message={t("loadFailed")} onRetry={() => void history.refetch()} />
        ) : rows.length === 0 ? (
          <EmptyNotice>{t("users.history.empty")}</EmptyNotice>
        ) : (
          <ul className="flex flex-col gap-3">
            {rows.map((row) => (
              <li key={row.id} className="rounded-lg border p-3">
                <div className="flex flex-wrap items-center gap-2">
                  <Badge variant={row.action === "LOCK" ? "destructive" : "success"}>{t(`users.history.action.${row.action}`)}</Badge>
                  <span className="font-semibold">{t(`users.reasonCode.${row.reasonCode}`)}</span>
                  <span className="text-sm text-muted-foreground">{formatInstant(row.occurredAt)}</span>
                </div>
                <p className="mt-1 text-sm text-muted-foreground">
                  {t("users.history.by", { name: row.actorDisplayName ?? shortId(row.actorId) })}
                  {row.moderationCaseId ? ` · ${t("users.history.case", { id: shortId(row.moderationCaseId) })}` : ""}
                </p>
                {row.note ? <p className="mt-2 whitespace-pre-wrap break-words text-sm">{row.note}</p> : null}
              </li>
            ))}
          </ul>
        )}
        <LoadMore hasMore={!!history.hasNextPage} loading={history.isFetchingNextPage} onClick={() => void history.fetchNextPage()} />
      </CardContent>
    </Card>
  );
}

/**
 * Opening a support view: a reason code and a mandatory reason, and the plain statement that the opening is recorded and
 * visible to administrators. `POST /platform/support/sessions` is idempotent (one key per submission).
 */
export function SupportOpenDialog({ user, onClose }: { user: Pick<UserSummary, "id" | "displayName">; onClose: () => void }) {
  const t = useTranslations("console");
  const router = useRouter();
  const [reasonCode, setReasonCode] = useState<SupportReason | "">("");
  const [reason, setReason] = useState("");
  const [touched, setTouched] = useState(false);
  const problem = reasonProblem(reason);

  const open = useSubmit<void, SupportSession>({
    mutationFn: async (_vars, idempotencyKey) => {
      if (!reasonCode) throw new Error("reason");
      return unwrap(
        await getBrowserApi().POST("/api/v1/platform/support/sessions", {
          headers: { "Idempotency-Key": idempotencyKey },
          body: { userId: user.id, reasonCode, reason: reason.trim() },
        }),
      );
    },
    invalidate: [[...pak.mySessions]],
    errorFallback: t("saveFailed"),
    toastOnError: false,
    onSuccess: (session) => router.push(`/platform/support/${session.id}`),
  });

  return (
    <Dialog open onOpenChange={(next) => !next && !open.isPending && onClose()}>
      <DialogContent>
        <DialogHeader>
          <DialogTitle>{t("support.open.title", { name: user.displayName })}</DialogTitle>
          <DialogDescription>{t("support.open.body")}</DialogDescription>
        </DialogHeader>
        <form
          noValidate
          className="flex flex-col gap-4"
          onSubmit={(event) => {
            event.preventDefault();
            setTouched(true);
            if (reasonCode && !problem) open.mutate();
          }}
        >
          <FormField label={t("support.open.reasonCode")}>
            {(props) => (
              <Select value={reasonCode} onValueChange={(v) => setReasonCode(v as SupportReason)}>
                <SelectTrigger {...props} className="w-full">
                  <SelectValue placeholder={t("users.reasonChoose")} />
                </SelectTrigger>
                <SelectContent>
                  {SUPPORT_REASONS.map((code) => (
                    <SelectItem key={code} value={code}>
                      {t(`support.reasonCode.${code}`)}
                    </SelectItem>
                  ))}
                </SelectContent>
              </Select>
            )}
          </FormField>
          <FormField
            label={t("support.open.reason")}
            hint={t("support.open.reasonHint", { min: REASON_MIN, max: REASON_MAX })}
            error={touched && problem ? t(`support.open.problem.${problem}`, { min: REASON_MIN, max: REASON_MAX }) : null}
          >
            {(props) => <Textarea {...props} value={reason} onChange={(e) => setReason(e.target.value)} rows={4} />}
          </FormField>
          <Notice tone="neutral" role="status">{t("support.open.recorded")}</Notice>
          {open.isError ? <ProblemNotice error={open.error} fallback={t("saveFailed")} /> : null}
          <DialogFooter>
            <Button type="button" variant="outline" onClick={onClose} disabled={open.isPending}>
              {t("cancel")}
            </Button>
            <Button type="submit" disabled={!reasonCode || open.isPending}>
              {open.isPending ? t("saving") : t("support.open.confirm")}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  );
}
