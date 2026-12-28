"use client";

import { BackpackIcon, KeyRoundIcon, LockKeyholeIcon, MailIcon, MessageSquareTextIcon, SmartphoneIcon } from "lucide-react";
import { useId, useRef, useState, useSyncExternalStore } from "react";
import { useQuery } from "@tanstack/react-query";
import { useLocale, useTranslations } from "next-intl";
import { useSearchParams } from "next/navigation";
import { OTP_LENGTH } from "@school/validation/constants";
import type { FieldError } from "@school/validation";
import { PhoneCountryPicker } from "@/components/phone-country-picker";
import { usePhoneCountry } from "@/components/use-phone-country";
import { metaQuery } from "@/lib/meta-query";
import { Button } from "@/components/ui/button";
import { AuthCardTitle } from "@/components/auth/auth-card-title";
import { CodeSlots } from "@/components/auth/code-slots";
import { PasswordInput } from "@/components/auth/password-input";
import { SecondFactorStep } from "@/components/auth/second-factor-step";
import { Card, CardContent } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { DocumentLink } from "@/components/document-link";
import { Link } from "@/i18n/navigation";
import { getBrowserApi } from "@/lib/api-client";
import { destinationText, otpRequestBody, otpVerifyBody, type OtpDestination, type OtpMethod } from "@/lib/auth/otp-destination";
import { resolvePostSignInPath } from "@/lib/post-sign-in";
import { formatCountdown, readProblem, retryAfterSeconds, secondsUntil } from "@/lib/problem";
import { Notice } from "@/components/ui/notice";

type Translate = (key: string, values?: Record<string, string | number>) => string;

/** How long before the code can be requested again. */
const RESEND_COOLDOWN_SECONDS = 30;
const DEFAULT_CODE_TTL_SECONDS = 300;

type Step =
  | { name: "phone" }
  | { name: "password" }
  /** U-51: the first step was right and the account has a second factor; the challenge waits in an httpOnly cookie. */
  | { name: "secondFactor"; expiresAt: number }
  | {
      name: "code";
      destination: OtpDestination;
      expiresAt: number;
      resendAt: number;
    };

function subscribeToClock(onTick: () => void) {
  const id = window.setInterval(onTick, 1000);
  return () => window.clearInterval(id);
}

/** The current time, truncated to the second so the snapshot is stable between ticks. */
function readClock() {
  return Math.floor(Date.now() / 1000) * 1000;
}

/** Whole seconds until `deadline` (epoch ms); re-renders every second. */
function useSecondsLeft(deadline: number | null): number {
  const now = useSyncExternalStore(subscribeToClock, readClock, () => 0);
  return deadline === null ? 0 : secondsUntil(deadline, now);
}

/** The instant `seconds` from now (epoch ms). */
function deadlineIn(seconds: number): number {
  return Date.now() + seconds * 1000;
}

/** The answer of `/api/auth/otp/verify` and `/api/auth/password` when the account has a second factor (U-51). */
async function secondFactorOf(response: Response): Promise<number | null> {
  const body: unknown = await response.json().catch(() => null);
  if (typeof body !== "object" || body === null || (body as { secondFactor?: unknown }).secondFactor !== true) return null;
  const expiresIn = (body as { expiresIn?: unknown }).expiresIn;
  return typeof expiresIn === "number" && expiresIn > 0 ? expiresIn : DEFAULT_CODE_TTL_SECONDS;
}

export function SignInForm() {
  const search = useSearchParams();
  const [step, setStep] = useState<Step>({ name: "phone" });
  // Kept here so "change email" and "back to the code" return to the form the person was using.
  const [method, setMethod] = useState<OtpMethod>("phone");
  const onSecondFactor = (expiresIn: number) => setStep({ name: "secondFactor", expiresAt: Date.now() + expiresIn * 1000 });
  if (step.name === "secondFactor") {
    return <SecondFactorStep expiresAt={step.expiresAt} next={search.get("next")} onStartOver={() => setStep({ name: "phone" })} />;
  }
  if (step.name === "password") return <PasswordStep onUseCode={() => setStep({ name: "phone" })} onSecondFactor={onSecondFactor} />;
  return step.name === "phone" ? (
    <DestinationStep
      method={method}
      onMethodChange={setMethod}
      onUsePassword={() => setStep({ name: "password" })}
      onSent={(destination, expiresIn) => {
        const now = Date.now();
        setStep({
          name: "code",
          destination,
          expiresAt: now + expiresIn * 1000,
          resendAt: now + RESEND_COOLDOWN_SECONDS * 1000,
        });
      }}
    />
  ) : (
    <CodeStep
      step={step}
      onSecondFactor={onSecondFactor}
      onResent={(expiresIn) => {
        const now = Date.now();
        setStep({
          ...step,
          expiresAt: now + expiresIn * 1000,
          resendAt: now + RESEND_COOLDOWN_SECONDS * 1000,
        });
      }}
      onChangeNumber={() => setStep({ name: "phone" })}
    />
  );
}

type RequestOutcome =
  | { ok: true; expiresIn: number }
  | { ok: false; message: string; retryAfter: number | null };

/** Asks the BFF to send a code; maps every failure to a message for the user. */
async function requestCode(destination: OtpDestination, locale: string, fallback: string): Promise<RequestOutcome> {
  let response: Response;
  try {
    response = await fetch("/api/auth/otp/request", {
      method: "POST",
      headers: { "content-type": "application/json", "accept-language": locale },
      body: JSON.stringify(otpRequestBody(destination)),
    });
  } catch {
    return { ok: false, message: fallback, retryAfter: null };
  }
  if (response.ok) {
    const body: unknown = await response.json().catch(() => null);
    const expiresIn =
      typeof body === "object" && body !== null && typeof (body as { expiresIn?: unknown }).expiresIn === "number"
        ? (body as { expiresIn: number }).expiresIn
        : DEFAULT_CODE_TTL_SECONDS;
    return { ok: true, expiresIn };
  }
  const problem = await readProblem(response);
  return {
    ok: false,
    message: problem?.detail ?? problem?.title ?? fallback,
    retryAfter: response.status === 429 ? retryAfterSeconds(response.headers.get("retry-after")) : null,
  };
}

export function DestinationStep({
  method,
  onMethodChange,
  onSent,
  onUsePassword,
}: {
  method: OtpMethod;
  onMethodChange: (method: OtpMethod) => void;
  onSent: (destination: OtpDestination, expiresIn: number) => void;
  onUsePassword: () => void;
}) {
  const t = useTranslations();
  const translate = t as unknown as Translate;
  const locale = useLocale();
  const id = useId();
  const [phone, setPhone] = useState("");
  const [email, setEmail] = useState("");
  const [fieldError, setFieldError] = useState<FieldError | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [blockedUntil, setBlockedUntil] = useState<number | null>(null);
  const [pending, setPending] = useState(false);
  const blockedFor = useSecondsLeft(blockedUntil);
  const phoneCountry = usePhoneCountry();
  // Email codes are offered only while this server can send email (`GET /meta`); otherwise the API answers 422.
  const emailOffered = useQuery(metaQuery).data?.emailDeliveryAvailable === true;

  async function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    setFailure(null);
    // The schemas (zod, the phone-number library) are loaded when the person submits, not with the page.
    const { emailSchema, phoneSchema, toFieldErrors } = await import("@school/validation");
    const parsed =
      method === "email" ? emailSchema.safeParse(email) : phoneSchema(phoneCountry.regionCode).safeParse(phone);
    if (!parsed.success) {
      setFieldError(toFieldErrors(parsed.error)[""] ?? { key: `validation.${method}`, values: {} });
      return;
    }
    setFieldError(null);
    setPending(true);
    const destination: OtpDestination =
      method === "email"
        ? { method, email: parsed.data }
        : { method, phone: parsed.data, country: phoneCountry.country?.code };
    const outcome = await requestCode(destination, locale, t("auth.requestFailed"));
    setPending(false);
    if (outcome.ok) {
      onSent(destination, outcome.expiresIn);
      return;
    }
    setFailure(outcome.message);
    if (outcome.retryAfter !== null) setBlockedUntil(Date.now() + outcome.retryAfter * 1000);
  }

  function switchMethod() {
    setFieldError(null);
    setFailure(null);
    setBlockedUntil(null);
    onMethodChange(method === "email" ? "phone" : "email");
  }

  const byEmail = method === "email";
  // The phone country only matters for a number: the email form never waits for it.
  const loadingCountry = !byEmail && phoneCountry.loading;
  const phoneId = `${id}-phone`;
  const errorId = `${id}-phone-error`;
  const hintId = `${id}-phone-hint`;
  const emailId = `${id}-email`;
  const emailErrorId = `${id}-email-error`;
  const emailHintId = `${id}-email-hint`;

  return (
    <Card className="w-full max-w-md">
      <AuthCardTitle
        icon={byEmail ? MailIcon : SmartphoneIcon}
        title={t("auth.signInTitle")}
        description={byEmail ? t("auth.signInSubtitleEmail") : t("auth.signInSubtitle")}
      />
      <CardContent>
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-5">
          {!byEmail && phoneCountry.showPicker ? (
            <PhoneCountryPicker
              countries={phoneCountry.countries}
              value={phoneCountry.country?.code}
              onChange={phoneCountry.select}
              disabled={pending}
            />
          ) : null}
          {byEmail ? (
            // Keyed, so the field that appears takes the focus.
            <div key="email" className="flex flex-col gap-2">
              <Label htmlFor={emailId}>{t("auth.emailAddress")}</Label>
              <Input
                id={emailId}
                name="email"
                type="email"
                inputMode="email"
                autoComplete="email"
                autoCapitalize="none"
                autoCorrect="off"
                spellCheck={false}
                autoFocus
                maxLength={254}
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                aria-invalid={fieldError ? true : undefined}
                aria-describedby={fieldError ? `${emailHintId} ${emailErrorId}` : emailHintId}
                disabled={pending}
              />
              <p id={emailHintId} className="text-sm text-muted-foreground">
                {t("auth.emailHint")}
              </p>
              {fieldError ? (
                <p id={emailErrorId} role="alert" className="text-sm font-medium text-destructive">
                  {translate(fieldError.key, fieldError.values)}
                </p>
              ) : null}
            </div>
          ) : (
            <div key="phone" className="flex flex-col gap-2">
              <Label htmlFor={phoneId}>{t("auth.phoneNumber")}</Label>
              <Input
                id={phoneId}
                name="phone"
                type="tel"
                inputMode="tel"
                autoComplete="tel"
                autoFocus
                value={phone}
                onChange={(e) => setPhone(e.target.value)}
                aria-invalid={fieldError ? true : undefined}
                aria-describedby={fieldError ? `${hintId} ${errorId}` : hintId}
                disabled={pending}
              />
              <p id={hintId} className="text-sm text-muted-foreground">
                {t("auth.phoneHint")}
              </p>
              {fieldError ? (
                <p id={errorId} role="alert" className="text-sm font-medium text-destructive">
                  {translate(fieldError.key, fieldError.values)}
                </p>
              ) : null}
            </div>
          )}

          {emailOffered || byEmail ? (
            <Button type="button" variant="ghost" className="-mt-2 self-start" disabled={pending} onClick={switchMethod}>
              {byEmail ? <SmartphoneIcon aria-hidden /> : <MailIcon aria-hidden />}
              {byEmail ? t("auth.usePhone") : t("auth.useEmail")}
            </Button>
          ) : null}

          <Button type="submit" size="lg" disabled={pending || loadingCountry || blockedFor > 0}>
            {pending || loadingCountry
              ? t("common.loading")
              : blockedFor > 0
                ? t("auth.tryAgainAfter", { time: formatCountdown(blockedFor) })
                : t("auth.sendCode")}
          </Button>

          <div aria-live="polite" className="empty:hidden">
            {failure ? (
              <Notice tone="danger" role="alert">
                {failure}
              </Notice>
            ) : null}
          </div>

          <div className="flex items-center gap-3 text-overline text-muted-foreground" aria-hidden>
            <span className="h-px flex-1 bg-border" />
            {t("auth.otherWays")}
            <span className="h-px flex-1 bg-border" />
          </div>
          <div className="grid gap-3">
            {/* A parent with a printed code has no account yet: the code is accepted before signing in. */}
            <Button asChild variant="outline" className="h-auto min-h-11 py-2.5">
              <Link href="/connect">
                <KeyRoundIcon aria-hidden />
                {t("family.connect.open")}
              </Link>
            </Button>
            {/* A student signs in with the class code their teacher gave them (D41), not with a phone number. */}
            <Button asChild variant="outline" className="h-auto min-h-11 py-2.5">
              {/* A whole document load: the camera is allowed on this page's own response (Permissions-Policy), not after a client-side navigation. */}
              <DocumentLink href="/student-code" data-testid="student-code-link">
                <BackpackIcon aria-hidden />
                {t("auth.studentCode.link")}
              </DocumentLink>
            </Button>
            {/* Older students whose school set a username and password, and anyone who set a password of their own. */}
            <Button type="button" variant="outline" className="h-auto min-h-11 py-2.5" onClick={onUsePassword}>
              <LockKeyholeIcon aria-hidden />
              {t("auth.passwordSignIn.link")}
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}

/**
 * Sign-in with an e-mail address, phone number or username and a password (`POST /api/auth/password`). Every refusal is the
 * API's one sentence (an unknown account, a wrong password, a locked account and a school that does not allow passwords look
 * the same); a 429 waits for `Retry-After`. The password lives only in this component's state and is cleared after a refusal.
 */
function PasswordStep({ onUseCode, onSecondFactor }: { onUseCode: () => void; onSecondFactor: (expiresIn: number) => void }) {
  const t = useTranslations();
  const locale = useLocale();
  const search = useSearchParams();
  const id = useId();
  const phoneCountry = usePhoneCountry();
  const passwordRef = useRef<HTMLInputElement>(null);
  const [identifier, setIdentifier] = useState("");
  const [password, setPassword] = useState("");
  const [missing, setMissing] = useState<{ identifier: boolean; password: boolean }>({ identifier: false, password: false });
  const [failure, setFailure] = useState<string | null>(null);
  const [blockedUntil, setBlockedUntil] = useState<number | null>(null);
  const [pending, setPending] = useState(false);
  const blockedFor = useSecondsLeft(blockedUntil);

  async function onSubmit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const empty = { identifier: identifier.trim() === "", password: password === "" };
    setMissing(empty);
    if (empty.identifier || empty.password) return;
    setFailure(null);
    setPending(true);
    try {
      const response = await fetch("/api/auth/password", {
        method: "POST",
        headers: { "content-type": "application/json", "accept-language": locale },
        // A phone number typed without its country code is read in the chosen (or the platform default) country (D42).
        body: JSON.stringify({ identifier: identifier.trim(), password, country: phoneCountry.country?.code }),
      });
      if (!response.ok) {
        const problem = await readProblem(response);
        setFailure(problem?.detail ?? problem?.title ?? t("auth.signInFailed"));
        if (response.status === 429) {
          const wait = retryAfterSeconds(response.headers.get("retry-after"));
          if (wait !== null) setBlockedUntil(Date.now() + wait * 1000);
        }
        setPassword("");
        setPending(false);
        passwordRef.current?.focus();
        return;
      }
      // U-51: an account with a second factor is asked for it before it is signed in.
      const secondFactor = await secondFactorOf(response);
      if (secondFactor !== null) {
        setPassword("");
        onSecondFactor(secondFactor);
        return;
      }
      // Signed in. A person whose school chose the password is asked for their own by the signed-in layout, on the page
      // they land on.
      const { data: me } = await getBrowserApi().GET("/api/v1/me");
      const destination = me ? resolvePostSignInPath({ me, locale, next: search.get("next") }) : `/${locale}/no-access`;
      window.location.assign(destination);
    } catch {
      setFailure(t("auth.signInFailed"));
      setPending(false);
    }
  }

  const identifierId = `${id}-identifier`;
  const identifierError = `${id}-identifier-error`;
  const passwordId = `${id}-password`;
  const passwordError = `${id}-password-error`;

  return (
    <Card className="w-full max-w-md">
      <AuthCardTitle icon={LockKeyholeIcon} title={t("auth.passwordSignIn.title")} description={t("auth.passwordSignIn.subtitle")} />
      <CardContent>
        <form onSubmit={onSubmit} noValidate className="flex flex-col gap-5">
          <div className="flex flex-col gap-2">
            <Label htmlFor={identifierId}>{t("auth.passwordSignIn.identifier")}</Label>
            <Input
              id={identifierId}
              name="username"
              autoComplete="username"
              autoCapitalize="none"
              autoCorrect="off"
              spellCheck={false}
              autoFocus
              maxLength={254}
              value={identifier}
              onChange={(e) => setIdentifier(e.target.value)}
              aria-invalid={missing.identifier ? true : undefined}
              aria-describedby={missing.identifier ? identifierError : undefined}
              disabled={pending}
            />
            {missing.identifier ? (
              <p id={identifierError} role="alert" className="text-sm font-medium text-destructive">
                {t("validation.required")}
              </p>
            ) : null}
          </div>
          <div className="flex flex-col gap-2">
            <Label htmlFor={passwordId}>{t("auth.password")}</Label>
            <PasswordInput
              ref={passwordRef}
              id={passwordId}
              name="password"
              autoComplete="current-password"
              maxLength={128}
              value={password}
              onChange={(e) => setPassword(e.target.value)}
              aria-invalid={missing.password ? true : undefined}
              aria-describedby={missing.password ? passwordError : undefined}
              disabled={pending}
            />
            {missing.password ? (
              <p id={passwordError} role="alert" className="text-sm font-medium text-destructive">
                {t("validation.required")}
              </p>
            ) : null}
          </div>

          <Button type="submit" size="lg" disabled={pending || blockedFor > 0}>
            {pending
              ? t("auth.signingIn")
              : blockedFor > 0
                ? t("auth.tryAgainAfter", { time: formatCountdown(blockedFor) })
                : t("auth.signIn")}
          </Button>

          <div aria-live="polite" className="empty:hidden">
            {failure ? (
              <Notice tone="danger" role="alert">
                {failure}
              </Notice>
            ) : null}
          </div>

          <p className="text-sm text-muted-foreground">{t("auth.passwordSignIn.forgot")}</p>
          <Button type="button" variant="ghost" className="self-start" disabled={pending} onClick={onUseCode}>
            <SmartphoneIcon aria-hidden />
            {t("auth.passwordSignIn.useCode")}
          </Button>
        </form>
      </CardContent>
    </Card>
  );
}

export function CodeStep({
  step,
  onResent,
  onChangeNumber,
  onSecondFactor,
}: {
  step: Extract<Step, { name: "code" }>;
  onResent: (expiresIn: number) => void;
  onChangeNumber: () => void;
  onSecondFactor: (expiresIn: number) => void;
}) {
  const t = useTranslations();
  const translate = t as unknown as Translate;
  const locale = useLocale();
  const search = useSearchParams();
  const id = useId();
  const inputRef = useRef<HTMLInputElement>(null);
  const [code, setCode] = useState("");
  const [fieldError, setFieldError] = useState<FieldError | null>(null);
  const [failure, setFailure] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [blockedUntil, setBlockedUntil] = useState<number | null>(null);
  const [pending, setPending] = useState(false);
  const [resending, setResending] = useState(false);

  const expiresIn = useSecondsLeft(step.expiresAt);
  const resendIn = useSecondsLeft(step.resendAt);
  const blockedFor = useSecondsLeft(blockedUntil);
  const byEmail = step.destination.method === "email";
  const sentTo = destinationText(step.destination);

  async function verify(value: string) {
    const { otpCodeSchema, toFieldErrors } = await import("@school/validation");
    const parsed = otpCodeSchema.safeParse(value);
    if (!parsed.success) {
      setFieldError(toFieldErrors(parsed.error)[""] ?? { key: "validation.otp", values: { length: OTP_LENGTH } });
      return;
    }
    setFieldError(null);
    setFailure(null);
    setNotice(null);
    setPending(true);
    try {
      const response = await fetch("/api/auth/otp/verify", {
        method: "POST",
        headers: { "content-type": "application/json", "accept-language": locale },
        body: JSON.stringify(otpVerifyBody(step.destination, parsed.data)),
      });
      if (!response.ok) {
        const problem = await readProblem(response);
        setFailure(problem?.detail ?? problem?.title ?? t("auth.signInFailed"));
        if (response.status === 429) {
          const wait = retryAfterSeconds(response.headers.get("retry-after"));
          if (wait !== null) setBlockedUntil(Date.now() + wait * 1000);
        }
        setCode("");
        setPending(false);
        inputRef.current?.focus();
        return;
      }
      // U-51: an account with a second factor is asked for it before it is signed in.
      const secondFactor = await secondFactorOf(response);
      if (secondFactor !== null) {
        onSecondFactor(secondFactor);
        return;
      }
      // Signed in: the cookies are set. Ask who we are to decide where to go.
      const { data: me } = await getBrowserApi().GET("/api/v1/me");
      const destination = me
        ? resolvePostSignInPath({ me, locale, next: search.get("next") })
        : `/${locale}/no-access`;
      // A full navigation, so the server renders the next page with the new cookies.
      window.location.assign(destination);
    } catch {
      setFailure(t("auth.signInFailed"));
      setPending(false);
    }
  }

  async function resend() {
    setResending(true);
    setFailure(null);
    setNotice(null);
    const outcome = await requestCode(step.destination, locale, t("auth.requestFailed"));
    setResending(false);
    if (outcome.ok) {
      setCode("");
      setNotice(t("auth.codeResent", { destination: sentTo }));
      onResent(outcome.expiresIn);
      inputRef.current?.focus();
      return;
    }
    setFailure(outcome.message);
    if (outcome.retryAfter !== null) setBlockedUntil(deadlineIn(outcome.retryAfter));
  }

  const codeId = `${id}-code`;
  const errorId = `${id}-code-error`;
  const hintId = `${id}-code-hint`;
  const expired = expiresIn === 0;

  return (
    <Card className="w-full max-w-md">
      <AuthCardTitle
        icon={byEmail ? MailIcon : MessageSquareTextIcon}
        title={t("auth.codeTitle")}
        description={t("auth.enterCode", { length: OTP_LENGTH, destination: sentTo })}
      />
      <CardContent>
        <form
          onSubmit={(event) => {
            event.preventDefault();
            void verify(code);
          }}
          noValidate
          className="flex flex-col gap-5"
        >
          <div className="flex flex-col gap-2">
            <Label htmlFor={codeId}>{t("auth.codeLabel")}</Label>
            <CodeSlots
              ref={inputRef}
              groups={[OTP_LENGTH]}
              invalid={!!fieldError}
              id={codeId}
              name="code"
              type="text"
              inputMode="numeric"
              pattern="[0-9]*"
              autoComplete="one-time-code"
              maxLength={OTP_LENGTH}
              autoFocus
              value={code}
              onChange={(e) => {
                const digits = e.target.value.replace(/\D/g, "").slice(0, OTP_LENGTH);
                setCode(digits);
                if (digits.length === OTP_LENGTH && !pending) void verify(digits);
              }}
              aria-describedby={fieldError ? `${hintId} ${errorId}` : hintId}
              disabled={pending}
            />
            <p id={hintId} className="text-sm text-muted-foreground">
              {expired ? t("auth.codeExpired") : t("auth.codeExpiresIn", { time: formatCountdown(expiresIn) })}
            </p>
            {fieldError ? (
              <p id={errorId} role="alert" className="text-sm font-medium text-destructive">
                {translate(fieldError.key, fieldError.values)}
              </p>
            ) : null}
          </div>

          <Button type="submit" size="lg" disabled={pending || blockedFor > 0 || code.length < OTP_LENGTH}>
            {pending
              ? t("auth.signingIn")
              : blockedFor > 0
                ? t("auth.tryAgainAfter", { time: formatCountdown(blockedFor) })
                : t("auth.verifyCode")}
          </Button>

          <div aria-live="polite" className="flex flex-col gap-2 empty:hidden">
            {failure ? (
              <Notice tone="danger" role="alert">
                {failure}
              </Notice>
            ) : null}
            {notice ? (
              <Notice tone="success" role="status">{notice}</Notice>
            ) : null}
          </div>

          <div className="flex flex-wrap items-center justify-between gap-2">
            <Button
              type="button"
              variant="ghost" className="w-fit"
              disabled={resendIn > 0 || resending || pending}
              onClick={() => void resend()}
            >
              {resendIn > 0 ? t("auth.resendIn", { seconds: resendIn }) : t("auth.resendCode")}
            </Button>
            <Button type="button" variant="ghost" className="w-fit" disabled={pending} onClick={onChangeNumber}>
              {byEmail ? t("auth.changeEmail") : t("auth.changeNumber")}
            </Button>
          </div>
        </form>
      </CardContent>
    </Card>
  );
}
