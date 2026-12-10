"use client";

import { ArrowDownIcon, ArrowUpIcon, PlusIcon, XIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { useState } from "react";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Switch } from "@/components/ui/switch";
import { Textarea } from "@/components/ui/textarea";
import {
  PROVIDER_ID,
  SECRET_NAME,
  isKnownProblem,
  limitName,
  changedLimits,
  configTemplate,
  limitProblem,
  parseConfigText,
  parseDenyPrefixes,
  saveSmsCountry,
  saveSmsDenyPrefixes,
  saveSmsLimits,
  saveSmsProvider,
  smk,
  splitProblem,
  type SmsCountry,
  type SmsOverview,
  type SmsProvider,
  type SmsProviderKind,
  type SmsWebhookMode,
} from "@/lib/console/sms";
import { EmptyNotice } from "./states";
import { FormField } from "./form-field";
import { ProblemNotice } from "./problem-notice";
import { useSubmit } from "./use-submit";

const selectClass = "h-11 w-full rounded-xl border border-input bg-transparent px-3 text-sm outline-none focus-visible:border-ring focus-visible:ring-[3px] focus-visible:ring-ring/50 disabled:opacity-50";

function useLimitLabel() {
  const t = useTranslations("console.sms");
  return (key: string) => {
    const name = limitName(key);
    return name ? t(`limits.names.${name}`) : key;
  };
}

/** A problem code of the API (or of this screen) as a sentence; an unknown one is a generic sentence, never the raw code. */
function useProblemText() {
  const t = useTranslations("console.sms");
  return (problem: string) => {
    const { code, subject } = splitProblem(problem);
    if (code === "provider_not_ready" || code === "provider_unknown") return t(`problems.${code}`, { provider: subject ?? "" });
    return isKnownProblem(code) ? t(`problems.${code}`) : t("problems.unknown");
  };
}

// ------------------------------------------------------------------ countries

/** Per country: whether codes are sent, the providers in order (the next one is tried after a transient failure), the sender id, the country's own limits. */
export function SmsCountries({ overview, canManage }: { overview: SmsOverview; canManage: boolean }) {
  const t = useTranslations("console.sms");
  if (overview.countries.length === 0) return <EmptyNotice>{t("countries.empty")}</EmptyNotice>;
  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-muted-foreground">{t("countries.intro")}</p>
      <ul className="flex flex-col gap-3" data-testid="sms-countries">
        {overview.countries.map((country) => (
          <CountryCard key={`${country.countryCode}:${JSON.stringify([country.signinEnabled, country.providerIds, country.senderId])}`} country={country} providers={overview.providers} canManage={canManage} />
        ))}
      </ul>
    </div>
  );
}

const COUNTRY_LIMITS = ["sms.budget.hourly", "sms.budget.daily", "sms.per_country_per_minute", "sms.per_prefix_per_hour"] as const;

function CountryCard({ country, providers, canManage }: { country: SmsCountry; providers: SmsProvider[]; canManage: boolean }) {
  const t = useTranslations("console.sms");
  const problemText = useProblemText();
  const limitLabel = useLimitLabel();
  const [enabled, setEnabled] = useState(country.signinEnabled);
  const [ids, setIds] = useState<string[]>(country.providerIds);
  const [sender, setSender] = useState(country.senderId ?? "");
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const limits = country.limits.filter((l) => (COUNTRY_LIMITS as readonly string[]).includes(l.key));
  const changed = changedLimits(limits, drafts);
  const dirty =
    enabled !== country.signinEnabled ||
    JSON.stringify(ids) !== JSON.stringify(country.providerIds) ||
    sender.trim() !== (country.senderId ?? "") ||
    Object.keys(changed).length > 0;
  const addable = providers.filter((p) => !ids.includes(p.id));
  const [adding, setAdding] = useState("");
  const draftProblems = limits.map((l) => (drafts[l.key] !== undefined ? limitProblem(l, drafts[l.key]!) : null));
  const invalid = draftProblems.some((p) => p !== null);

  const save = useSubmit({
    mutationFn: () => saveSmsCountry(country.countryCode, { signinEnabled: enabled, providerIds: ids, senderId: sender.trim() || undefined, limits: changed }),
    invalidate: [smk.overview],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
  });

  function move(index: number, by: -1 | 1) {
    const next = [...ids];
    const target = index + by;
    if (target < 0 || target >= next.length) return;
    [next[index], next[target]] = [next[target]!, next[index]!];
    setIds(next);
  }

  return (
    <li data-testid="sms-country" data-country={country.countryCode} data-ready={country.ready ? "true" : "false"}>
      <Card>
        <CardHeader>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="min-w-0">
              <CardTitle>
                {country.name} <span className="font-mono text-sm text-muted-foreground">{country.countryCode}</span>
              </CardTitle>
              <CardDescription>{country.countryEnabled ? t("countries.enabledCountry") : t("countries.notEnabledCountry")}</CardDescription>
            </div>
            <div className="flex items-center gap-3">
              <Badge variant={country.ready ? "default" : country.signinEnabled ? "destructive" : "outline"}>
                {country.ready ? t("countries.ready") : country.signinEnabled ? t("countries.notReady") : t("countries.off")}
              </Badge>
              <label className="flex min-h-11 items-center gap-2 text-sm font-medium">
                <Switch checked={enabled} onCheckedChange={setEnabled} disabled={!canManage} aria-label={t("countries.signin", { country: country.name })} />
                {t("countries.signinShort")}
              </label>
            </div>
          </div>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          {country.problems.length > 0 ? (
            <ul className="list-disc ps-5 text-sm text-destructive" role="alert">
              {country.problems.map((p) => (
                <li key={p}>{problemText(p)}</li>
              ))}
            </ul>
          ) : null}

          <section className="flex flex-col gap-2" aria-label={t("countries.providers")}>
            <h3 className="text-sm font-semibold">{t("countries.providers")}</h3>
            <p className="text-sm text-muted-foreground">{t("countries.order")}</p>
            {ids.length === 0 ? <p className="text-sm text-muted-foreground">{t("countries.noProviders")}</p> : null}
            <ol className="flex flex-col gap-2">
              {ids.map((id, index) => {
                const provider = providers.find((p) => p.id === id);
                return (
                  <li key={id} className="flex flex-wrap items-center gap-2 rounded-xl border p-2">
                    <span className="w-6 text-center text-sm tabular-nums text-muted-foreground">{index + 1}</span>
                    <span className="min-w-0 flex-1 truncate font-medium">{provider?.displayName ?? id}</span>
                    {provider ? <Badge variant={provider.ready ? "default" : "destructive"}>{provider.ready ? t("providers.ready") : t("providers.notReady")}</Badge> : <Badge variant="destructive">{t("providers.missing")}</Badge>}
                    {canManage ? (
                      <span className="flex gap-1">
                        <Button size="icon" variant="outline" className="size-11" onClick={() => move(index, -1)} disabled={index === 0} aria-label={t("countries.earlier", { provider: provider?.displayName ?? id })}>
                          <ArrowUpIcon className="size-4" aria-hidden />
                        </Button>
                        <Button size="icon" variant="outline" className="size-11" onClick={() => move(index, 1)} disabled={index === ids.length - 1} aria-label={t("countries.later", { provider: provider?.displayName ?? id })}>
                          <ArrowDownIcon className="size-4" aria-hidden />
                        </Button>
                        <Button size="icon" variant="outline" className="size-11" onClick={() => setIds(ids.filter((x) => x !== id))} aria-label={t("countries.remove", { provider: provider?.displayName ?? id })}>
                          <XIcon className="size-4" aria-hidden />
                        </Button>
                      </span>
                    ) : null}
                  </li>
                );
              })}
            </ol>
            {canManage && addable.length > 0 ? (
              <div className="flex flex-wrap items-end gap-2">
                <FormField label={t("countries.add")} className="min-w-48 flex-1">
                  {(p) => (
                    <select {...p} className={selectClass} value={adding} onChange={(e) => setAdding(e.target.value)}>
                      <option value="">{t("countries.pick")}</option>
                      {addable.map((a) => (
                        <option key={a.id} value={a.id}>
                          {a.displayName}
                        </option>
                      ))}
                    </select>
                  )}
                </FormField>
                <Button
                  variant="outline"
                  disabled={adding === ""}
                  onClick={() => {
                    setIds([...ids, adding]);
                    setAdding("");
                  }}
                >
                  <PlusIcon className="size-4" aria-hidden />
                  {t("countries.addButton")}
                </Button>
              </div>
            ) : null}
          </section>

          <FormField label={t("countries.sender")} hint={t("countries.senderHint")}>
            {(p) => <Input {...p} value={sender} onChange={(e) => setSender(e.target.value)} disabled={!canManage} maxLength={15} autoComplete="off" />}
          </FormField>

          <section className="grid gap-3 sm:grid-cols-2" aria-label={t("countries.limits")}>
            {limits.map((limit, i) => {
              const problem = draftProblems[i];
              return (
                <FormField key={limit.key} label={limitLabel(limit.key)} hint={t("limits.bound", { min: limit.min, max: limit.max, standard: limit.defaultValue })} error={problem ? t(`limits.problems.${problem}`, { min: limit.min, max: limit.max }) : null}>
                  {(p) => (
                    <Input {...p} inputMode="numeric" value={drafts[limit.key] ?? String(limit.value)} onChange={(e) => setDrafts({ ...drafts, [limit.key]: e.target.value })} disabled={!canManage} />
                  )}
                </FormField>
              );
            })}
          </section>

          {save.isError ? <ProblemNotice error={save.error} fallback={t("saveFailed")} /> : null}
          {canManage && dirty ? (
            <div className="flex gap-2">
              <Button onClick={() => save.mutate()} disabled={save.isPending || invalid}>
                {t("save")}
              </Button>
            </div>
          ) : null}
        </CardContent>
      </Card>
    </li>
  );
}

// ------------------------------------------------------------------ providers

export function SmsProviders({ overview, canManage }: { overview: SmsOverview; canManage: boolean }) {
  const t = useTranslations("console.sms");
  return (
    <div className="flex flex-col gap-4">
      <p className="text-sm text-muted-foreground">{t("providers.intro")}</p>
      {overview.providers.length === 0 ? <EmptyNotice>{t("providers.empty")}</EmptyNotice> : null}
      <ul className="flex flex-col gap-3" data-testid="sms-providers">
        {overview.providers.map((p) => (
          <ProviderCard key={`${p.id}:${p.updatedAt}`} provider={p} canManage={canManage} />
        ))}
      </ul>
      {canManage ? <NewProvider existing={overview.providers.map((p) => p.id)} /> : null}
    </div>
  );
}

function ProviderCard({ provider, canManage }: { provider: SmsProvider; canManage: boolean }) {
  const t = useTranslations("console.sms");
  const problemText = useProblemText();
  const [name, setName] = useState(provider.displayName);
  const [enabled, setEnabled] = useState(provider.enabled);
  const [config, setConfig] = useState(JSON.stringify(provider.config, null, 2));
  const [mode, setMode] = useState<SmsWebhookMode>(provider.webhookMode);
  const [header, setHeader] = useState(provider.webhookHeader ?? "");
  const [secret, setSecret] = useState(provider.webhookSecretRef ?? "");
  const [problem, setProblem] = useState<string | null>(null);
  const dirty =
    name !== provider.displayName ||
    enabled !== provider.enabled ||
    config !== JSON.stringify(provider.config, null, 2) ||
    mode !== provider.webhookMode ||
    header !== (provider.webhookHeader ?? "") ||
    secret !== (provider.webhookSecretRef ?? "");

  const save = useSubmit({
    mutationFn: () => {
      const parsed = parseConfigText(config);
      if (!parsed.ok) throw new Error("config");
      return saveSmsProvider(provider.id, {
        kind: provider.kind,
        displayName: name.trim(),
        enabled,
        config: parsed.value,
        webhookMode: mode,
        webhookHeader: mode === "NONE" ? undefined : header.trim(),
        webhookSecretRef: mode === "NONE" ? undefined : secret.trim(),
      });
    },
    invalidate: [smk.overview],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
  });

  function submit() {
    if (!parseConfigText(config).ok) {
      setProblem(t("providers.configNotJson"));
      return;
    }
    if (mode !== "NONE" && !SECRET_NAME.test(secret.trim())) {
      setProblem(t("providers.secretNameInvalid"));
      return;
    }
    setProblem(null);
    save.mutate();
  }

  return (
    <li data-testid="sms-provider" data-provider={provider.id} data-ready={provider.ready ? "true" : "false"}>
      <Card>
        <CardHeader>
          <div className="flex flex-wrap items-center justify-between gap-3">
            <div className="min-w-0">
              <CardTitle>{provider.displayName}</CardTitle>
              <CardDescription>
                <span className="font-mono">{provider.id}</span> · {t(`providers.kind.${provider.kind}`)}
              </CardDescription>
            </div>
            <Badge variant={provider.ready ? "default" : provider.enabled ? "destructive" : "outline"}>
              {provider.ready ? t("providers.ready") : provider.enabled ? t("providers.notReady") : t("providers.off")}
            </Badge>
          </div>
        </CardHeader>
        <CardContent className="flex flex-col gap-3">
          {provider.missingSecrets.length > 0 ? (
            <div role="alert" className="rounded-xl bg-destructive/10 p-3 text-sm text-destructive">
              <p className="font-medium">{t("providers.missingSecrets")}</p>
              <ul className="list-disc ps-5 font-mono">
                {provider.missingSecrets.map((n) => (
                  <li key={n}>{n}</li>
                ))}
              </ul>
            </div>
          ) : null}
          {provider.problems.length > 0 ? (
            <ul className="list-disc ps-5 text-sm text-destructive" role="alert">
              {provider.problems.map((p) => (
                <li key={p}>{problemText(p)}</li>
              ))}
            </ul>
          ) : null}
          <details className="rounded-xl border p-3">
            <summary className="min-h-11 cursor-pointer text-sm font-semibold leading-[2.75rem]">{t("providers.edit")}</summary>
            <div className="mt-3 flex flex-col gap-3">
              <FormField label={t("providers.name")}>{(p) => <Input {...p} value={name} onChange={(e) => setName(e.target.value)} disabled={!canManage} maxLength={80} />}</FormField>
              <label className="flex min-h-11 items-center gap-2 text-sm font-medium">
                <Switch checked={enabled} onCheckedChange={setEnabled} disabled={!canManage} aria-label={t("providers.enabled", { provider: provider.displayName })} />
                {t("providers.enabledShort")}
              </label>
              <FormField label={t("providers.config")} hint={t("providers.configHint")}>
                {(p) => <Textarea {...p} className="min-h-48 rounded-xl font-mono text-xs" value={config} onChange={(e) => setConfig(e.target.value)} disabled={!canManage} spellCheck={false} />}
              </FormField>
              <FormField label={t("providers.webhookMode")} hint={t("providers.webhookHint")}>
                {(p) => (
                  <select {...p} className={selectClass} value={mode} onChange={(e) => setMode(e.target.value as SmsWebhookMode)} disabled={!canManage}>
                    {(["NONE", "HMAC_SHA256", "TOKEN_HEADER"] as const).map((m) => (
                      <option key={m} value={m}>
                        {t(`providers.webhook.${m}`)}
                      </option>
                    ))}
                  </select>
                )}
              </FormField>
              {mode !== "NONE" ? (
                <div className="grid gap-3 sm:grid-cols-2">
                  <FormField label={t("providers.webhookHeader")}>{(p) => <Input {...p} value={header} onChange={(e) => setHeader(e.target.value)} disabled={!canManage} autoComplete="off" />}</FormField>
                  <FormField label={t("providers.webhookSecret")} hint={t("providers.secretHint")}>
                    {(p) => <Input {...p} className="font-mono" value={secret} onChange={(e) => setSecret(e.target.value)} disabled={!canManage} autoComplete="off" />}
                  </FormField>
                </div>
              ) : null}
              {problem ? <p role="alert" className="text-sm font-medium text-destructive">{problem}</p> : null}
              {save.isError ? <ProviderError error={save.error} /> : null}
              {canManage && dirty ? (
                <div className="flex gap-2">
                  <Button onClick={submit} disabled={save.isPending}>
                    {t("save")}
                  </Button>
                </div>
              ) : null}
            </div>
          </details>
        </CardContent>
      </Card>
    </li>
  );
}

/** The API's refusal of a provider: its sentence, then the problem codes it lists, each as a sentence. */
function ProviderError({ error }: { error: unknown }) {
  const t = useTranslations("console.sms");
  const problemText = useProblemText();
  const problems = (error as { problem?: { problems?: unknown } } | null)?.problem?.problems;
  return (
    <div className="flex flex-col gap-2">
      <ProblemNotice error={error} fallback={t("saveFailed")} />
      {Array.isArray(problems) ? (
        <ul className="list-disc ps-5 text-sm text-destructive">
          {problems.filter((p): p is string => typeof p === "string").map((p) => (
            <li key={p}>{problemText(p)}</li>
          ))}
        </ul>
      ) : null}
    </div>
  );
}

function NewProvider({ existing }: { existing: string[] }) {
  const t = useTranslations("console.sms");
  const [id, setId] = useState("");
  const [name, setName] = useState("");
  const [kind, setKind] = useState<SmsProviderKind>("HTTP_GATEWAY");
  const [problem, setProblem] = useState<string | null>(null);
  const create = useSubmit({
    mutationFn: () =>
      saveSmsProvider(id.trim(), { kind, displayName: name.trim(), enabled: false, config: JSON.parse(configTemplate(kind)) as Record<string, unknown>, webhookMode: "NONE" }),
    invalidate: [smk.overview],
    successMessage: t("providers.created"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => {
      setId("");
      setName("");
    },
  });
  function submit() {
    if (!PROVIDER_ID.test(id.trim()) || existing.includes(id.trim())) {
      setProblem(t("providers.idInvalid"));
      return;
    }
    if (name.trim() === "") {
      setProblem(t("providers.nameRequired"));
      return;
    }
    setProblem(null);
    create.mutate();
  }
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("providers.newTitle")}</CardTitle>
        <CardDescription>{t("providers.newHint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <div className="grid gap-3 sm:grid-cols-3">
          <FormField label={t("providers.id")} hint={t("providers.idHint")}>{(p) => <Input {...p} value={id} onChange={(e) => setId(e.target.value)} maxLength={40} autoComplete="off" />}</FormField>
          <FormField label={t("providers.name")}>{(p) => <Input {...p} value={name} onChange={(e) => setName(e.target.value)} maxLength={80} />}</FormField>
          <FormField label={t("providers.kindLabel")}>
            {(p) => (
              <select {...p} className={selectClass} value={kind} onChange={(e) => setKind(e.target.value as SmsProviderKind)}>
                {(["HTTP_GATEWAY", "AFRICASTALKING"] as const).map((k) => (
                  <option key={k} value={k}>
                    {t(`providers.kind.${k}`)}
                  </option>
                ))}
              </select>
            )}
          </FormField>
        </div>
        {problem ? <p role="alert" className="text-sm font-medium text-destructive">{problem}</p> : null}
        {create.isError ? <ProviderError error={create.error} /> : null}
        <div>
          <Button onClick={submit} disabled={create.isPending}>
            <PlusIcon className="size-4" aria-hidden />
            {t("providers.create")}
          </Button>
        </div>
      </CardContent>
    </Card>
  );
}

// ------------------------------------------------------------------ platform limits and the deny list

const PLATFORM_ONLY = ["sms.signin.codes_per_phone_per_hour", "sms.max_per_phone_per_hour", "sms.signin.resend_cooldown_seconds", "sms.signin.per_address_per_hour", "sms.provider.max_attempts", "sms.provider.breaker_failures", "sms.provider.breaker_open_seconds", "sms.share.invite_percent", "sms.share.notice_percent", "sms.invite.per_key_per_day"] as const;

/** The platform-wide limits with their safe bounds shown beside each, and the deny list (whose baseline stays). */
export function SmsLimits({ overview, canManage }: { overview: SmsOverview; canManage: boolean }) {
  const t = useTranslations("console.sms");
  const limitLabel = useLimitLabel();
  const limits = overview.limits.filter((l) => (PLATFORM_ONLY as readonly string[]).includes(l.key));
  const [drafts, setDrafts] = useState<Record<string, string>>({});
  const changed = changedLimits(limits, drafts);
  const problems = limits.map((l) => (drafts[l.key] !== undefined ? limitProblem(l, drafts[l.key]!) : null));
  const save = useSubmit({
    mutationFn: () => saveSmsLimits(changed),
    invalidate: [smk.overview],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
    onSuccess: () => setDrafts({}),
  });
  return (
    <div className="flex flex-col gap-6">
      <Card>
        <CardHeader>
          <CardTitle>{t("limits.title")}</CardTitle>
          <CardDescription>{t("limits.intro")}</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-col gap-4">
          <div className="grid gap-3 sm:grid-cols-2" data-testid="sms-limits">
            {limits.map((limit, i) => {
              const problem = problems[i];
              return (
                <FormField key={limit.key} label={limitLabel(limit.key)} hint={t("limits.bound", { min: limit.min, max: limit.max, standard: limit.defaultValue })} error={problem ? t(`limits.problems.${problem}`, { min: limit.min, max: limit.max }) : null}>
                  {(p) => <Input {...p} inputMode="numeric" value={drafts[limit.key] ?? String(limit.value)} onChange={(e) => setDrafts({ ...drafts, [limit.key]: e.target.value })} disabled={!canManage} />}
                </FormField>
              );
            })}
          </div>
          {save.isError ? <ProblemNotice error={save.error} fallback={t("saveFailed")} /> : null}
          {canManage && Object.keys(changed).length > 0 ? (
            <div>
              <Button onClick={() => save.mutate()} disabled={save.isPending || problems.some((p) => p !== null)}>
                {t("save")}
              </Button>
            </div>
          ) : null}
        </CardContent>
      </Card>
      <DenyList overview={overview} canManage={canManage} />
    </div>
  );
}

function DenyList({ overview, canManage }: { overview: SmsOverview; canManage: boolean }) {
  const t = useTranslations("console.sms");
  const stored = overview.denyPrefixes.join("\n");
  const [text, setText] = useState(stored);
  const [problem, setProblem] = useState<string | null>(null);
  const save = useSubmit({
    mutationFn: (prefixes: string[]) => saveSmsDenyPrefixes(prefixes),
    invalidate: [smk.overview],
    successMessage: t("saved"),
    errorFallback: t("saveFailed"),
    toastOnError: false,
    gcTime: 0,
  });
  function submit() {
    const parsed = parseDenyPrefixes(text, overview.baselineDenyPrefixes);
    if (!parsed.ok) {
      setProblem(t(`deny.problems.${parsed.problem}`));
      return;
    }
    setProblem(null);
    save.mutate(parsed.prefixes);
  }
  return (
    <Card>
      <CardHeader>
        <CardTitle>{t("deny.title")}</CardTitle>
        <CardDescription>{t("deny.intro")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-3">
        <FormField label={t("deny.label")} hint={t("deny.hint", { baseline: overview.baselineDenyPrefixes.join(" ") })} error={problem}>
          {(p) => <Textarea {...p} className="min-h-32 rounded-xl font-mono text-sm" value={text} onChange={(e) => setText(e.target.value)} disabled={!canManage} spellCheck={false} />}
        </FormField>
        {save.isError ? <ProblemNotice error={save.error} fallback={t("saveFailed")} /> : null}
        {canManage && text !== stored ? (
          <div>
            <Button onClick={submit} disabled={save.isPending}>
              {t("save")}
            </Button>
          </div>
        ) : null}
      </CardContent>
    </Card>
  );
}
