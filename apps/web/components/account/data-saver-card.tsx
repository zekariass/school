"use client";

import { useTranslations } from "next-intl";
import { useId } from "react";
import { useDataSaver } from "@/components/data-saver";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Label } from "@/components/ui/label";
import { Switch } from "@/components/ui/switch";

/**
 * The device's data-saver preference (`lib/data-saver.ts`). A plain boolean in this browser's storage, never sent
 * anywhere. With no choice made, the browser's own request to save data decides, and this says so.
 */
export function DataSaverCard() {
  const t = useTranslations("account.dataSaver");
  const { saver, choice, browserAsks, setChoice } = useDataSaver();
  const id = useId();
  const descriptionId = `${id}-description`;
  const hintId = `${id}-hint`;
  const explainsDefault = browserAsks && choice === null;
  return (
    <Card data-testid="data-saver-card">
      <CardHeader>
        <CardTitle>{t("title")}</CardTitle>
        <CardDescription id={descriptionId}>{t("description")}</CardDescription>
      </CardHeader>
      <CardContent className="flex flex-col gap-2">
        <div className="flex items-center gap-3">
          <Switch
            id={id}
            checked={saver}
            onCheckedChange={setChoice}
            aria-describedby={explainsDefault ? `${descriptionId} ${hintId}` : descriptionId}
          />
          <Label htmlFor={id} className="min-h-6 cursor-pointer text-base">
            {t("label")}
          </Label>
        </div>
        {explainsDefault ? (
          <p id={hintId} className="text-sm text-muted-foreground" data-testid="data-saver-browser-hint">
            {t("browserAsks")}
          </p>
        ) : null}
      </CardContent>
    </Card>
  );
}
