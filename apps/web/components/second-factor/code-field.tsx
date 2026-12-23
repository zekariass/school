"use client";

import { useTranslations } from "next-intl";
import {
  RECOVERY_CODE_LENGTH,
  TOTP_CODE_LENGTH,
  normalizeRecoveryCode,
  normalizeTotpCode,
} from "@school/validation/second-factor";
import { CodeSlots } from "@/components/auth/code-slots";
import { Button } from "@/components/ui/button";
import { Label } from "@/components/ui/label";

/**
 * The second factor as the person types it (U-51): six digits of the authenticator app, or (after "Use a recovery code instead") a
 * recovery code in two groups of five. One real input under `CodeSlots`; the value lives in the caller's state only (never a URL,
 * storage, a query key or a log). `onComplete` fires when a whole code is in, so the caller can send it at once.
 */
export function SecondFactorCodeField({
  id,
  value,
  recovery,
  onChange,
  onRecoveryChange,
  onComplete,
  label,
  disabled,
  invalid,
  describedBy,
  autoFocus,
  ref,
}: {
  id: string;
  value: string;
  recovery: boolean;
  onChange: (value: string) => void;
  onRecoveryChange?: (recovery: boolean) => void;
  onComplete?: (value: string) => void;
  label?: string;
  disabled?: boolean;
  invalid?: boolean;
  describedBy?: string;
  autoFocus?: boolean;
  ref?: React.Ref<HTMLInputElement>;
}) {
  const t = useTranslations("secondFactor.signIn");
  const length = recovery ? RECOVERY_CODE_LENGTH : TOTP_CODE_LENGTH;
  return (
    <div className="flex flex-col gap-2">
      <Label htmlFor={id}>{label ?? (recovery ? t("recoveryLabel") : t("codeLabel"))}</Label>
      <CodeSlots
        ref={ref}
        id={id}
        name="code"
        groups={recovery ? [5, 5] : [TOTP_CODE_LENGTH]}
        type="text"
        inputMode={recovery ? "text" : "numeric"}
        pattern={recovery ? undefined : "[0-9]*"}
        autoComplete="one-time-code"
        autoCapitalize="none"
        autoCorrect="off"
        spellCheck={false}
        maxLength={recovery ? RECOVERY_CODE_LENGTH + 2 : TOTP_CODE_LENGTH}
        autoFocus={autoFocus}
        value={value}
        invalid={invalid}
        aria-describedby={describedBy}
        disabled={disabled}
        onChange={(event) => {
          const next = recovery ? normalizeRecoveryCode(event.target.value) : normalizeTotpCode(event.target.value);
          onChange(next);
          if (next.length === length) onComplete?.(next);
        }}
      />
      {onRecoveryChange ? (
        <Button
          type="button"
          variant="ghost"
          className="self-start"
          disabled={disabled}
          onClick={() => {
            onChange("");
            onRecoveryChange(!recovery);
          }}
        >
          {recovery ? t("useApp") : t("useRecovery")}
        </Button>
      ) : null}
    </div>
  );
}
