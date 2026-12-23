import { SymbolView, type SymbolViewProps } from 'expo-symbols';
import { useState } from 'react';
import { Platform, Pressable, View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useAnnounce } from '@/lib/a11y/use-announce';
import { MAX_ESSAY, MAX_SHORT_TEXT, matchLeft, numericDraft, shownOrder, toggleOption, type AnswerDraft } from '@/lib/quizzes/answers';
import { moveItem } from '@/lib/quizzes/move';
import type { PaperQuestion } from '@/lib/quizzes/types';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { Button, Sheet, Text, TextField } from '../ui';

interface Props {
  question: PaperQuestion;
  draft: AnswerDraft;
  disabled: boolean;
  onChange: (draft: AnswerDraft) => void;
}

/** What a student types is their own work: the keyboard is told not to suggest or learn it. */
const NO_ASSIST = { autoCorrect: false, spellCheck: false, autoComplete: 'off', autoCapitalize: 'none', importantForAutofill: 'no' } as const;

function Choice({ label, selected, multiple, disabled, onPress }: { label: string; selected: boolean; multiple?: boolean; disabled: boolean; onPress: () => void }) {
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const name: { ios: string; android: string } = multiple
    ? selected
      ? { ios: 'checkmark.square.fill', android: 'check_box' }
      : { ios: 'square', android: 'check_box_outline_blank' }
    : selected
      ? { ios: 'largecircle.fill.circle', android: 'radio_button_checked' }
      : { ios: 'circle', android: 'radio_button_unchecked' };
  return (
    <Pressable
      accessibilityRole={multiple ? 'checkbox' : 'radio'}
      accessibilityState={{ checked: selected, disabled }}
      accessibilityLabel={label}
      disabled={disabled}
      onPress={onPress}
      style={{
        flexDirection: 'row',
        alignItems: 'center',
        gap: spacing[3],
        minHeight: minTouchTarget,
        paddingHorizontal: spacing[3],
        paddingVertical: spacing[2],
        borderRadius: radiusRoles.control,
        borderWidth: selected ? 2 : 1.5,
        borderColor: selected ? colors.primary : colors.input,
        backgroundColor: selected ? colors.primarySoft : colors.raised,
        opacity: disabled ? 0.55 : 1,
      }}>
      <SymbolView name={{ ios: name.ios, android: name.android, web: name.android } as SymbolViewProps['name']} size={22} tintColor={selected ? colors.brand : colors.mutedForeground} />
      <Text style={{ flex: 1, color: selected ? colors.brand : colors.foreground }}>{label}</Text>
    </Pressable>
  );
}

/** The control of one question. Nothing here knows which answer is right: the paper carries none. */
export function QuestionInput({ question, draft, disabled, onChange }: Props) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const { answer } = draft;
  const [invalid, setInvalid] = useState(false);
  const clearable = (question.type === 'SINGLE_CHOICE' && !!answer.optionId) || (question.type === 'TRUE_FALSE' && answer.value !== undefined);
  const clear = clearable ? <Button variant="ghost" fullWidth={false} disabled={disabled} label={t('family.quizzes.answer.clear')} onPress={() => onChange({ answer: {} })} /> : null;

  switch (question.type) {
    case 'SINGLE_CHOICE':
      return (
        <View accessibilityRole="radiogroup" style={{ gap: spacing[2] }}>
          {question.options.map((option) => (
            <Choice key={option.id} label={option.text} selected={answer.optionId === option.id} disabled={disabled} onPress={() => onChange({ answer: { optionId: option.id } })} />
          ))}
          {clear}
        </View>
      );
    case 'MULTI_CHOICE':
      return (
        <View style={{ gap: spacing[2] }}>
          <Text variant="caption">{t('family.quizzes.answer.several')}</Text>
          {question.options.map((option) => {
            const selected = answer.optionIds?.includes(option.id) === true;
            return (
              <Choice key={option.id} multiple label={option.text} selected={selected} disabled={disabled} onPress={() => onChange({ answer: toggleOption(answer, option.id, !selected) })} />
            );
          })}
        </View>
      );
    case 'TRUE_FALSE':
      return (
        <View accessibilityRole="radiogroup" style={{ gap: spacing[2] }}>
          {[true, false].map((value) => (
            <Choice
              key={String(value)}
              label={t(value ? 'family.quizzes.answer.true' : 'family.quizzes.answer.false')}
              selected={answer.value === value}
              disabled={disabled}
              onPress={() => onChange({ answer: { value } })}
            />
          ))}
          {clear}
        </View>
      );
    case 'SHORT_TEXT':
      return (
        <TextField
          {...NO_ASSIST}
          label={t('family.quizzes.answer.yours')}
          value={answer.text ?? ''}
          maxLength={MAX_SHORT_TEXT}
          editable={!disabled}
          onChangeText={(text) => onChange({ answer: text ? { text } : {} })}
        />
      );
    case 'ESSAY':
      return (
        <TextField
          {...NO_ASSIST}
          autoCapitalize="sentences"
          label={t('family.quizzes.answer.yours')}
          value={answer.text ?? ''}
          maxLength={MAX_ESSAY}
          editable={!disabled}
          multiline
          style={{ minHeight: 160, textAlignVertical: 'top' }}
          onChangeText={(text) => onChange({ answer: text ? { text } : {} })}
        />
      );
    case 'NUMERIC':
      return (
        <TextField
          {...NO_ASSIST}
          label={t('family.quizzes.answer.yours')}
          value={draft.numberText ?? ''}
          editable={!disabled}
          error={invalid ? t('family.quizzes.answer.numberInvalid') : undefined}
          keyboardType={Platform.OS === 'ios' ? 'numbers-and-punctuation' : 'numeric'}
          onChangeText={(text) => {
            const next = numericDraft(text);
            setInvalid(next.invalid);
            onChange(next.draft);
          }}
        />
      );
    case 'MATCHING':
      return <MatchingInput question={question} draft={draft} disabled={disabled} onChange={onChange} />;
    case 'ORDERING':
      return <OrderingInput question={question} draft={draft} disabled={disabled} onChange={onChange} />;
  }
}

/** Each left item opens a sheet with the right targets (phones have no room for two columns). */
function MatchingInput({ question, draft, disabled, onChange }: Props) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const [open, setOpen] = useState<string | null>(null);
  const left = question.options.find((option) => option.id === open);
  const matchedId = (leftId: string) => draft.answer.pairs?.find((pair) => pair.leftId === leftId)?.rightId;

  function pick(rightId: string) {
    if (open) onChange({ answer: matchLeft(draft.answer, open, rightId) });
    setOpen(null);
  }

  return (
    <View style={{ gap: spacing[3] }}>
      {question.options.map((option) => {
        const chosen = question.targets.find((target) => target.id === matchedId(option.id))?.text ?? t('family.quizzes.answer.notMatched');
        return (
          <View key={option.id} style={{ gap: spacing[1] }}>
            <Text variant="label">{option.text}</Text>
            <Button variant="ghost" disabled={disabled} label={chosen} accessibilityLabel={`${option.text}: ${chosen}`} onPress={() => setOpen(option.id)} />
          </View>
        );
      })}
      <Sheet visible={!!left && !disabled} onClose={() => setOpen(null)} title={left?.text ?? ''}>
        <View accessibilityRole="radiogroup" style={{ gap: spacing[2] }}>
          {question.targets.map((target) => (
            <Choice key={target.id} label={target.text} selected={!!open && matchedId(open) === target.id} disabled={disabled} onPress={() => pick(target.id)} />
          ))}
          <Button variant="ghost" label={t('family.quizzes.answer.notMatched')} onPress={() => pick('')} />
        </View>
      </Sheet>
    </View>
  );
}

/** Items put in order with "up" and "down" buttons; nothing is saved until the student moves one or keeps the order shown. */
function OrderingInput({ question, draft, disabled, onChange }: Props) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing, minTouchTarget } = useAppTheme();
  const [moved, setMoved] = useState<string | null>(null);
  useAnnounce(moved);
  const order = shownOrder(
    draft.answer,
    question.options.map((option) => option.id),
  );
  const text = (id: string) => question.options.find((option) => option.id === id)?.text ?? '';
  const chosen = (draft.answer.order?.length ?? 0) > 0;

  function move(index: number, delta: -1 | 1) {
    setMoved(t('family.quizzes.answer.moved', { item: text(order[index]!), position: index + delta + 1 }));
    onChange({ answer: { order: moveItem(order, index, delta) } });
  }

  const arrow = (label: string, icon: { ios: string; android: string }, off: boolean, onPress: () => void) => (
    <Pressable
      accessibilityRole="button"
      accessibilityLabel={label}
      accessibilityState={{ disabled: off }}
      disabled={off}
      onPress={onPress}
      style={{ width: minTouchTarget, height: minTouchTarget, alignItems: 'center', justifyContent: 'center', borderRadius: radiusRoles.control, borderWidth: 1.5, borderColor: colors.input, backgroundColor: colors.raised, opacity: off ? 0.4 : 1 }}>
      <SymbolView name={{ ios: icon.ios, android: icon.android, web: icon.android } as SymbolViewProps['name']} size={20} tintColor={colors.foreground} />
    </Pressable>
  );

  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="caption">{t('family.quizzes.answer.orderHelp')}</Text>
      {order.map((id, index) => (
        <View key={id} style={{ flexDirection: 'row', alignItems: 'center', gap: spacing[2], padding: spacing[2], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: colors.border }}>
          <Text variant="label" tone="muted" dense>
            {String(index + 1)}
          </Text>
          <Text style={{ flex: 1 }}>{text(id)}</Text>
          {arrow(t('family.quizzes.answer.up', { item: text(id) }), { ios: 'arrow.up', android: 'arrow_upward' }, disabled || index === 0, () => move(index, -1))}
          {arrow(t('family.quizzes.answer.down', { item: text(id) }), { ios: 'arrow.down', android: 'arrow_downward' }, disabled || index === order.length - 1, () => move(index, 1))}
        </View>
      ))}
      <Text variant="caption">{chosen ? t('family.quizzes.answer.ordered') : t('family.quizzes.answer.notOrdered')}</Text>
      {chosen ? (
        <Button variant="ghost" fullWidth={false} disabled={disabled} label={t('family.quizzes.answer.clear')} onPress={() => onChange({ answer: {} })} />
      ) : (
        <Button variant="ghost" fullWidth={false} disabled={disabled} label={t('family.quizzes.answer.keepOrder')} onPress={() => onChange({ answer: { order } })} />
      )}
    </View>
  );
}
