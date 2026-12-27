"use client";

import { useQuery, useQueryClient } from "@tanstack/react-query";
import { BellRingIcon, Loader2Icon, MonitorSmartphoneIcon, SmartphoneIcon, Trash2Icon } from "lucide-react";
import { useLocale, useTranslations } from "next-intl";
import { useEffect, useState } from "react";
import { toast } from "sonner";
import { useFormatInstant } from "@/components/calendar-preference";
import { ErrorNotice, LoadingRows } from "@/components/console/states";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Notice } from "@/components/ui/notice";
import { getBrowserApi } from "@/lib/api-client";
import { ensureOk, unwrap } from "@/lib/api-error";
import { notificationKeys } from "@/lib/notifications/keys";
import { browserPushState, type BrowserPermission } from "@/lib/web-push/browser";
import {
  browserPermission,
  browserSupportsPush,
  disableBrowserPush,
  enableBrowserPush,
  hasBrowserSubscription,
  storedBrowserDeviceId,
} from "@/lib/web-push/client";

/**
 * Browser notifications (Web Push) of this person's notification settings. Hidden while the server has browser push off (no VAPID
 * keys). The permission prompt and the service worker's registration happen only when "Turn on browser notifications" is pressed.
 * The devices list below shows every phone and browser that gets notifications, and lets the person remove one.
 */
export function BrowserPushCard() {
  const t = useTranslations("notifications.browser");
  const locale = useLocale();
  const queryClient = useQueryClient();
  const config = useQuery({
    queryKey: notificationKeys.webPushConfig,
    queryFn: async () => unwrap(await getBrowserApi().GET("/api/v1/me/push-devices/web-config")),
    staleTime: 10 * 60_000,
  });
  const [supported, setSupported] = useState(false);
  const [permission, setPermission] = useState<BrowserPermission>("default");
  const [subscribed, setSubscribed] = useState(false);
  const [busy, setBusy] = useState(false);

  // what this browser says about itself: read after mount (the server render knows nothing of it)
  useEffect(() => {
    let current = true;
    void hasBrowserSubscription().then((value) => {
      if (!current) return;
      setSupported(browserSupportsPush());
      setPermission(browserPermission());
      setSubscribed(value);
    });
    return () => {
      current = false;
    };
  }, []);

  const state = browserPushState({ serverEnabled: config.data?.enabled, supported, permission, subscribed });

  async function turnOn() {
    if (!config.data?.vapidPublicKey) return;
    setBusy(true);
    try {
      const result = await enableBrowserPush(config.data.vapidPublicKey, locale);
      setPermission(browserPermission());
      setSubscribed(result === "enabled");
      if (result === "enabled") toast.success(t("enabled"));
      else if (result === "failed") toast.error(t("enableFailed"));
      await queryClient.invalidateQueries({ queryKey: notificationKeys.devices });
    } finally {
      setBusy(false);
    }
  }

  async function turnOff() {
    setBusy(true);
    try {
      await disableBrowserPush({ strict: true });
      setSubscribed(false);
      toast.success(t("disabled"));
    } catch {
      toast.error(t("disableFailed"));
    } finally {
      setBusy(false);
      await queryClient.invalidateQueries({ queryKey: notificationKeys.devices });
    }
  }

  if (state === "hidden") return null;
  return (
    <Card>
      <CardHeader>
        <CardTitle className="flex items-center gap-2">
          <MonitorSmartphoneIcon className="size-5" aria-hidden />
          {t("title")}
        </CardTitle>
        <CardDescription>{t("hint")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-4">
        {state === "unsupported" ? <Notice tone="neutral" role="status">{t("unsupported")}</Notice> : null}
        {state === "blocked" ? <Notice tone="warning" role="status">{t("blocked")}</Notice> : null}
        {state === "on" ? <p role="status">{t("on")}</p> : null}
        {state === "off" ? <p role="status">{t("off")}</p> : null}
        {state === "on" || state === "off" ? (
          <div>
            <Button
              variant={state === "on" ? "outline" : "default"}
              className="min-h-11 gap-2"
              disabled={busy}
              onClick={() => void (state === "on" ? turnOff() : turnOn())}
            >
              {busy ? <Loader2Icon className="size-4 animate-spin" aria-hidden /> : <BellRingIcon className="size-4" aria-hidden />}
              {state === "on" ? t("turnOff") : t("turnOn")}
            </Button>
          </div>
        ) : null}
        <DevicesList onThisBrowserRemoved={() => setSubscribed(false)} />
      </CardContent>
    </Card>
  );
}

/** Every phone and browser that gets this person's notifications (the API never returns tokens or keys). */
function DevicesList({ onThisBrowserRemoved }: { onThisBrowserRemoved: () => void }) {
  const t = useTranslations("notifications.browser.devices");
  const queryClient = useQueryClient();
  const formatInstant = useFormatInstant();
  const devices = useQuery({
    queryKey: notificationKeys.devices,
    queryFn: async () => unwrap(await getBrowserApi().GET("/api/v1/me/push-devices")),
  });

  async function remove(id: string) {
    try {
      if (id === storedBrowserDeviceId()) {
        // this very browser: drop its subscription too, or it would keep a subscription the server no longer knows
        await disableBrowserPush({ strict: true });
        onThisBrowserRemoved();
      } else {
        ensureOk(await getBrowserApi().DELETE("/api/v1/me/push-devices/{id}", { params: { path: { id } } }));
      }
      toast.success(t("removed"));
    } catch {
      toast.error(t("removeFailed"));
    }
    await queryClient.invalidateQueries({ queryKey: notificationKeys.devices });
  }

  return (
    <section aria-labelledby="push-devices-title" className="flex flex-col gap-2">
      <h3 id="push-devices-title" className="text-sm font-medium">
        {t("title")}
      </h3>
      {devices.isPending ? (
        <LoadingRows rows={2} />
      ) : devices.isError ? (
        <ErrorNotice message={t("loadFailed")} onRetry={() => void devices.refetch()} />
      ) : devices.data.length === 0 ? (
        <p role="status" className="text-sm text-muted-foreground">
          {t("empty")}
        </p>
      ) : (
        <ul className="flex flex-col divide-y">
          {devices.data.map((device) => {
            const name = device.deviceModel ?? (device.platform === "WEB" ? t("browser") : t("phone"));
            return (
              <li key={device.id} className="flex items-center justify-between gap-3 py-2">
                <div className="flex min-w-0 items-center gap-3">
                  {device.platform === "WEB" ? (
                    <MonitorSmartphoneIcon className="size-5 shrink-0 text-muted-foreground" aria-hidden />
                  ) : (
                    <SmartphoneIcon className="size-5 shrink-0 text-muted-foreground" aria-hidden />
                  )}
                  <div className="min-w-0">
                    <p className="truncate text-sm font-medium">{name}</p>
                    <p className="text-xs text-muted-foreground">{t("added", { date: formatInstant(device.createdAt) })}</p>
                  </div>
                </div>
                <Button
                  variant="ghost"
                  size="icon"
                  className="size-11"
                  aria-label={t("remove", { name })}
                  onClick={() => void remove(device.id)}
                >
                  <Trash2Icon className="size-4" aria-hidden />
                </Button>
              </li>
            );
          })}
        </ul>
      )}
    </section>
  );
}
