import { useMutation, useQueryClient } from '@tanstack/react-query';
import { useEffect, useState } from 'react';
import { AppState, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { gk } from '@/lib/groups/keys';
import { VENUE_LIMITS, venueProblem, venueToSend } from '@/lib/groups/places';
import { putVenue } from '@/lib/groups/requests';
import { dropsVenueIn, saveVenueThrough, venueSaveOptions } from '@/lib/groups/venue';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { InlineProblem } from '../home/parts';
import { Button, Card, Text, TextField } from '../ui';

import { VenueReveal } from './venue-reveal';

/**
 * Where the tutor teaches one weekly time of a class at a home (`PUT .../venue`): plain text of 5 to 300 characters. What is typed lives
 * in this component's state until it is sent and is dropped at once after a success (and when the app leaves the foreground); the send goes
 * through a mutation of `venueSaveOptions` that is **reset after every outcome** (`saveVenueThrough`), so neither the typed place nor an
 * error that echoes it stays in the mutation cache. The API seals it; it can be read again only through "Show the place" (the tutor's own,
 * audited, never cached, protected from screenshots). A weekly time cannot be published without it. Nothing here is stored, logged, put in a
 * route or announced.
 */
export function VenueCard({ sectionId, given, editable }: { sectionId: string; given: boolean; editable: boolean }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const client = useQueryClient();
  const [text, setText] = useState('');
  const [tried, setTried] = useState(false);
  // A new venue replaces the old one: an open reveal is remounted (hidden, protection given back) so it never shows the old text.
  const [revealKey, setRevealKey] = useState(0);
  const [outcome, setOutcome] = useState<{ kind: 'saved' } | { kind: 'failed'; error: unknown } | null>(null);
  const save = useMutation(venueSaveOptions((venue: string) => putVenue(sectionId, venue)));
  const problem = tried ? venueProblem(text) : null;

  // What is typed does not wait in a form while the app is put away (the task switcher shows the screen).
  useEffect(() => {
    const subscription = AppState.addEventListener('change', (state) => {
      if (dropsVenueIn(state)) {
        setText('');
        setTried(false);
      }
    });
    return () => subscription.remove();
  }, []);

  const send = async () => {
    setTried(true);
    const venue = venueToSend(text);
    if (!venue || save.isPending) return;
    const result = await saveVenueThrough({ run: save.mutateAsync, reset: save.reset }, venue);
    if (result.ok) {
      // The typed place is dropped at once; the form keeps only that it was saved.
      setText('');
      setTried(false);
      setOutcome({ kind: 'saved' });
      setRevealKey((key) => key + 1);
      await client.invalidateQueries({ queryKey: gk.root });
    } else {
      setOutcome({ kind: 'failed', error: result.error });
    }
  };

  return (
    <View style={{ gap: spacing[4] }}>
      {given ? <VenueReveal key={revealKey} target={{ kind: 'tutor', sectionId }} /> : null}
      {editable ? (
        <Card>
          <Text variant="heading">{t(given ? 'mobile.groups.home.venue.formTitleChange' : 'mobile.groups.home.venue.formTitle')}</Text>
          <Text>{t(given ? 'mobile.groups.home.venue.formBodyChange' : 'mobile.groups.home.venue.formBody')}</Text>
          <TextField
            label={t('mobile.groups.home.venue.field')}
            hint={t('mobile.groups.home.venue.fieldHint', { min: VENUE_LIMITS.min, max: VENUE_LIMITS.max })}
            value={text}
            onChangeText={(value) => {
              setText(value);
              setOutcome(null);
            }}
            multiline
            autoComplete="off"
            autoCorrect={false}
            spellCheck={false}
            importantForAutofill="no"
            textContentType="none"
            maxLength={VENUE_LIMITS.max + 50}
            error={problem ? t(`mobile.groups.home.venue.problem.${problem}`, { min: VENUE_LIMITS.min, max: VENUE_LIMITS.max }) : undefined}
            style={{ minHeight: 96, textAlignVertical: 'top', paddingTop: spacing[2] }}
          />
          {outcome?.kind === 'failed' ? <InlineProblem error={outcome.error} fallback={t('mobile.groups.home.venue.saveFailed')} /> : null}
          {outcome?.kind === 'saved' ? (
            <Text accessibilityRole="alert" accessibilityLiveRegion="polite" tone="primary">
              {t('mobile.groups.home.venue.saved')}
            </Text>
          ) : null}
          <Button
            label={save.isPending ? t('mobile.groups.home.venue.sending') : t(given ? 'mobile.groups.home.venue.change' : 'mobile.groups.home.venue.send')}
            disabled={save.isPending}
            loading={save.isPending}
            onPress={() => void send()}
          />
        </Card>
      ) : null}
    </View>
  );
}
