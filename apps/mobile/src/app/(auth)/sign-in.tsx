import { useMutation, useQuery } from '@tanstack/react-query';
import { Link, router } from 'expo-router';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { emailSchema, phoneSchema, toFieldErrors } from '@school/validation';

import { AuthHero } from '@/components/auth/auth-hero';
import { SignInSafetyLine } from '@/components/moderation/sign-in-safety-line';
import { PhoneCountryPicker } from '@/components/phone-country-picker';
import { ProblemBanner } from '@/components/problem-banner';
import { Button, ListGroup, ListRow, Notice, Screen, SectionLabel, Text, TextField } from '@/components/ui';
import { requestEmailOtp, requestOtp } from '@/lib/auth/auth-requests';
import { endNoticeKey } from '@/lib/auth/auth-problems';
import type { OtpDestination } from '@/lib/auth/otp-destination';
import { nowMs } from '@/lib/auth/otp-timer';
import { countriesQuery } from '@/lib/country/queries';
import { usePhoneCountry } from '@/lib/country/use-phone-country';
import { useSession } from '@/lib/session/session-provider';
import { useAppTheme } from '@/lib/theme/theme-provider';

export default function SignInScreen() {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [byEmail, setByEmail] = useState(false);
  const [phone, setPhone] = useState('');
  const [email, setEmail] = useState('');
  const [fieldError, setFieldError] = useState<string>();
  // The country the number is read in: the platform default from /meta, or the person's pick when several are enabled (D42).
  const phoneCountry = usePhoneCountry();
  // Email codes are offered only while the server can send email (`GET /meta`); otherwise the API answers 422.
  const emailOffered = useQuery(countriesQuery).data?.emailDeliveryAvailable === true;

  const { endReason, dismissEndReason } = useSession();

  // The backend answers 202 whether or not the number or address has an account; the code step follows.
  const requestCode = useMutation({
    networkMode: 'always',
    retry: false,
    mutationFn: async (destination: OtpDestination) => ({
      destination,
      ...(destination.email !== undefined
        ? await requestEmailOtp(destination.email)
        : await requestOtp(destination.phone, phoneCountry.country?.code)),
    }),
    onSuccess: ({ destination, codeLength, expiresIn }) => {
      router.push({
        pathname: '/(auth)/verify',
        params: { ...destination, codeLength: String(codeLength), expiresIn: String(expiresIn), sentAt: String(nowMs()) },
      });
      // Coming back shows the form again, not a stale success.
      requestCode.reset();
    },
  });


  function submit() {
    const parsed = byEmail ? emailSchema.safeParse(email) : phoneSchema(phoneCountry.regionCode).safeParse(phone);
    if (!parsed.success) {
      const error = toFieldErrors(parsed.error)[''];
      const fallback = byEmail ? 'validation.email' : 'validation.phone';
      setFieldError(error ? t(error.key as typeof fallback, error.values) : t(fallback));
      return;
    }
    setFieldError(undefined);
    requestCode.mutate(byEmail ? { email: parsed.data } : { phone: parsed.data });
  }

  /** What was typed stays in its own field; an error or a failure belongs to the field that is left. */
  function typed(set: (value: string) => void, value: string) {
    set(value);
    if (fieldError) setFieldError(undefined);
    if (!requestCode.isIdle) requestCode.reset();
  }

  function switchMethod() {
    setByEmail(!byEmail);
    setFieldError(undefined);
    requestCode.reset();
  }

  return (
    <Screen scroll edges={['top', 'bottom']} contentStyle={{ gap: spacing[5] }}>
      <AuthHero title={t('auth.signInTitle')} subtitle={byEmail ? t('auth.signInSubtitleEmail') : t('auth.signInSubtitle')} brand />

      {endReason ? (
        <Notice
          tone="info"
          accessibilityRole="alert"
          accessibilityLiveRegion="polite"
          action={<Button variant="ghost" size="dense" fullWidth={false} label={t('common.done')} onPress={dismissEndReason} />}>
          {t(endNoticeKey(endReason))}
        </Notice>
      ) : null}

      <View style={{ gap: spacing[4] }}>
        {!byEmail && phoneCountry.showPicker ? (
          <PhoneCountryPicker
            countries={phoneCountry.countries}
            value={phoneCountry.country?.code}
            onChange={phoneCountry.select}
            disabled={requestCode.isPending}
          />
        ) : null}

        {byEmail ? (
          <TextField
            // Keyed, so the keyboard of the new field is the right one.
            key="email"
            label={t('auth.emailAddress')}
            hint={t('auth.emailHint')}
            error={fieldError}
            value={email}
            onChangeText={(value) => typed(setEmail, value)}
            keyboardType="email-address"
            textContentType="emailAddress"
            autoComplete="email"
            autoCapitalize="none"
            autoCorrect={false}
            maxLength={254}
            returnKeyType="send"
            onSubmitEditing={submit}
            editable={!requestCode.isPending}
          />
        ) : (
          <TextField
            key="phone"
            label={t('auth.phoneNumber')}
            hint={t('auth.phoneHint')}
            error={fieldError}
            value={phone}
            onChangeText={(value) => typed(setPhone, value)}
            keyboardType="phone-pad"
            textContentType="telephoneNumber"
            autoComplete="tel"
            returnKeyType="send"
            onSubmitEditing={submit}
            editable={!requestCode.isPending}
          />
        )}

        {emailOffered || byEmail ? (
          <Button
            variant="ghost"
            size="medium"
            fullWidth={false}
            label={byEmail ? t('auth.usePhone') : t('auth.useEmail')}
            onPress={switchMethod}
            disabled={requestCode.isPending}
          />
        ) : null}

        {requestCode.isError ? (
          <ProblemBanner
            error={requestCode.error}
            fallbackTitle={t('status.errorTitle')}
            fallbackBody={t('auth.requestFailed')}
          />
        ) : null}

        <Button label={t('auth.sendCode')} onPress={submit} loading={requestCode.isPending || (!byEmail && phoneCountry.loading)} />
      </View>

      <View style={{ gap: spacing[3] }}>
        <SectionLabel label={t('mobile.signIn.otherWays')} />
        <ListGroup>
          <ListRow
            icon={{ ios: 'qrcode.viewfinder', android: 'qr_code_scanner', web: 'qr_code_scanner' }}
            title={t('mobile.signIn.studentTile')}
            hint={t('mobile.signIn.studentTileHint')}
            accessibilityLabel={t('mobile.signIn.studentLink')}
            onPress={() => router.push('/(auth)/student-code')}
          />
          {/* A parent with a printed code has no account yet: the code is accepted before signing in. */}
          <ListRow
            icon={{ ios: 'person.2.fill', android: 'family_restroom', web: 'family_restroom' }}
            title={t('mobile.signIn.parentTile')}
            hint={t('mobile.signIn.parentTileHint')}
            accessibilityLabel={t('family.connect.open')}
            onPress={() => router.push('/parent-code')}
          />
          {/* Older students whose school set a username and password, and anyone who set a password of their own. */}
          <ListRow
            icon={{ ios: 'lock.fill', android: 'lock', web: 'lock' }}
            title={t('mobile.signIn.passwordTile')}
            hint={t('mobile.signIn.passwordTileHint')}
            accessibilityLabel={t('auth.passwordSignIn.link')}
            onPress={() => router.push('/(auth)/password-sign-in')}
          />
        </ListGroup>
      </View>

      <SignInSafetyLine />

      <View style={{ flexDirection: 'row', flexWrap: 'wrap', columnGap: spacing[5] }}>
        <Link href="/status" accessibilityRole="link" style={{ paddingVertical: spacing[2] }}>
          <Text tone="primary" variant="label">
            {t('marketing.statusLink')}
          </Text>
        </Link>
        <Link href="/settings" accessibilityRole="link" style={{ paddingVertical: spacing[2] }}>
          <Text tone="primary" variant="label">
            {t('mobile.signIn.settingsLink')}
          </Text>
        </Link>
        {__DEV__ ? (
          <Link href="/dev" accessibilityRole="link" style={{ paddingVertical: spacing[2] }}>
            <Text tone="muted" variant="caption">
              {t('mobile.signIn.devLink')}
            </Text>
          </Link>
        ) : null}
      </View>
    </Screen>
  );
}
