"use client";

import { useTranslations } from "next-intl";
import { CheckboxField } from "@/components/school/fields";
import { METHODS, hasMethod, methodsValue, parseMethodsText, type Method } from "@/lib/attendance/qr";

export const METHODS_SETTING_KEY = "attendance.methods.enabled";

/**
 * The editor of `attendance.methods.enabled`: a checkbox per way of taking attendance instead of JSON text. Manual
 * marking is always available (the API says so), so it is shown ticked and cannot be switched off. It speaks the settings
 * page's own language (the JSON text of the value), so saving, resetting and the validation stay the page's.
 */
export function MethodsEditor({ text, onText }: { text: string; onText: (text: string) => void }) {
  const t = useTranslations("school.attendanceQr.methodsEditor");
  const selected = parseMethodsText(text);
  function toggle(method: Method, on: boolean) {
    const next = on ? [...selected, method] : selected.filter((m) => m !== method);
    onText(JSON.stringify(methodsValue(next), null, 2));
  }
  return (
    <fieldset className="flex flex-col gap-1" data-testid="methods-editor">
      <legend className="sr-only">{t("legend")}</legend>
      {METHODS.map((method) => (
        <CheckboxField key={method} label={t(method)} checked={hasMethod(selected, method)} disabled={method === "MANUAL"} onChange={(on) => toggle(method, on)} />
      ))}
    </fieldset>
  );
}
