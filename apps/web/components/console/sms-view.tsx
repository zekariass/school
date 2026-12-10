"use client";

import { useQuery } from "@tanstack/react-query";
import { SendIcon } from "lucide-react";
import { useTranslations } from "next-intl";
import { NothingHere } from "@/components/moderation/nothing-here";
import { PageHeader, pageContainerClass } from "@/components/school/page-header";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { P } from "@/lib/console/permissions";
import { SMS_GC_MS, fetchSmsOverview, sendSmsTest, smk, type SmsTestResult } from "@/lib/console/sms";
import { useCan } from "./console-context";
import { ProblemNotice } from "./problem-notice";
import { SmsCountries, SmsLimits, SmsProviders } from "./sms-config";
import { SmsDelivery } from "./sms-delivery";
import { SECTION_ICONS } from "./section-icons";
import { LoadingRows } from "./states";
import { useSubmit } from "./use-submit";

/**
 * `/platform/sms`: how sign-in codes (and invitation and notice texts) reach people. Per country: whether codes are sent, the
 * providers in order and the sender id; the providers themselves (a credential is the NAME of an environment variable, never a
 * value); the limits and budgets with their safe bounds; a test message to one's own number; and what was delivered. Everything is
 * data a platform administrator changes here; the API refuses anything weaker than a safe bound and checks every call again.
 */
export function SmsView() {
  const t = useTranslations("console.sms");
  const mayRead = useCan(P.smsRead);
  const canManage = useCan(P.smsManage);
  const canRead = mayRead || canManage;
  const overview = useQuery({ queryKey: smk.overview, queryFn: fetchSmsOverview, gcTime: SMS_GC_MS, enabled: canRead });
  if (!canRead) return <NothingHere homeHref="/platform" />;

  return (
    <div className={pageContainerClass("wide")}>
      <PageHeader icon={SECTION_ICONS.sms} title={t("title")} description={t("subtitle")} actions={canManage ? <TestSend /> : null} />
      {overview.isPending ? <LoadingRows /> : null}
      {overview.isError ? <ProblemNotice error={overview.error} fallback={t("loadFailed")} /> : null}
      {overview.data ? (
        <Tabs defaultValue="countries">
          <TabsList aria-label={t("tabsLabel")} className="h-auto w-full justify-start gap-1 overflow-x-auto sm:w-fit">
            {(["countries", "providers", "limits", "delivery"] as const).map((tab) => (
              <TabsTrigger key={tab} value={tab} className="min-h-11 shrink-0 px-4">
                {t(`tabs.${tab}`)}
              </TabsTrigger>
            ))}
          </TabsList>
          <TabsContent value="countries" className="mt-4">
            <SmsCountries overview={overview.data} canManage={canManage} />
          </TabsContent>
          <TabsContent value="providers" className="mt-4">
            <SmsProviders overview={overview.data} canManage={canManage} />
          </TabsContent>
          <TabsContent value="limits" className="mt-4">
            <SmsLimits overview={overview.data} canManage={canManage} />
          </TabsContent>
          <TabsContent value="delivery" className="mt-4">
            <SmsDelivery overview={overview.data} canManage={canManage} />
          </TabsContent>
        </Tabs>
      ) : null}
    </div>
  );
}

/** One test message to the administrator's own verified number through the whole path. The answer is an outcome, never the text. */
function TestSend() {
  const t = useTranslations("console.sms");
  const send = useSubmit<void, SmsTestResult>({
    mutationFn: () => sendSmsTest(),
    errorFallback: t("test.failed"),
    toastOnError: false,
    gcTime: 0,
  });
  const result = send.data;
  return (
    <div className="flex flex-col items-end gap-2">
      <Button variant="outline" onClick={() => send.mutate()} disabled={send.isPending}>
        <SendIcon className="size-4" aria-hidden />
        {t("test.button")}
      </Button>
      <div role="status" aria-live="polite" className="max-w-sm text-end text-sm">
        {send.isError ? <ProblemNotice error={send.error} fallback={t("test.failed")} /> : null}
        {result ? (
          <span className="inline-flex flex-wrap items-center justify-end gap-2" data-testid="sms-test-result">
            <Badge variant={result.status === "SENT" ? "default" : "destructive"}>{t(`test.status.${result.status}`)}</Badge>
            <span className="text-muted-foreground">{t("test.to", { number: result.maskedNumber })}</span>
            {result.code ? <span className="font-mono text-xs">{result.code}</span> : null}
          </span>
        ) : null}
      </div>
    </div>
  );
}
