import { Image } from 'expo-image';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import type { usePhotoUploads } from '@/components/media/use-photo-uploads';
import type { Attachment } from '@/lib/media/attachments';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { Button, Text } from '../ui';

/**
 * The class's picture: one photo, taken or chosen, shrunk to JPEG on the phone (no location data) and uploaded straight to storage
 * (purpose GROUP_CLASS, images only). **It must show nobody but the tutor: never a child or any identifiable learner** (the note stands
 * above the buttons and the reviewers check it). A failed upload keeps a retry; the converted copy is deleted once uploaded or when the
 * sheet closes. `value` is the media id kept in the form (a picture already on the class shows as a THUMB); `onChange` hands back the id,
 * or '' when the picture is taken out. The sheet owns the uploads (`usePhotoUploads`) so it can keep the one it saved.
 */
export function ClassImageField({
  value,
  canAdd,
  attachments,
  photos,
  onChange,
}: {
  value: string;
  /** The person's id is known (it is the upload's context): without it no photo is added. */
  canAdd: boolean;
  attachments: readonly Attachment[];
  photos: ReturnType<typeof usePhotoUploads>;
  onChange: (mediaId: string) => void;
}) {
  const t = useTranslations();
  const { colors, radiusRoles, spacing } = useAppTheme();
  const [message, setMessage] = useState<string | null>(null);
  const current = attachments[0];
  const busy = current?.status === 'preparing' || current?.status === 'uploading';
  const status = !current
    ? ''
    : current.status === 'preparing'
      ? t('media.upload.preparing')
      : current.status === 'uploading'
        ? t('media.upload.uploading', { percent: current.percent })
        : current.status === 'failed'
          ? (current.failure ?? t('media.errors.network'))
          : t('mobile.groups.tutor.form.imageReady');

  // A new picture replaces the one just uploaded (the list holds one).
  const pick = (source: 'camera' | 'library') => {
    if (current) photos.remove(current);
    void photos.add(source).then(setMessage);
  };

  return (
    <View style={{ gap: spacing[2] }}>
      <Text variant="label">{t('mobile.groups.tutor.form.image')}</Text>
      <Text variant="caption">{t('mobile.groups.tutor.form.imageNote')}</Text>
      {current ? (
        <View style={{ gap: spacing[2], padding: spacing[3], borderRadius: radiusRoles.card, borderWidth: 1, borderColor: current.status === 'failed' ? colors.destructive : colors.border, backgroundColor: colors.card }}>
          {current.uri ? <Image source={{ uri: current.uri }} cachePolicy="none" contentFit="cover" accessibilityLabel={t('mobile.groups.tutor.form.imagePreview')} style={{ width: '100%', height: 140, borderRadius: radiusRoles.control, backgroundColor: colors.muted }} /> : null}
          <View
            accessibilityRole="progressbar"
            accessibilityLabel={t('media.upload.progressLabel')}
            accessibilityValue={current.status === 'uploading' ? { min: 0, max: 100, now: current.percent } : {}}
            style={{ height: 8, borderRadius: 4, backgroundColor: colors.muted, overflow: 'hidden' }}>
            <View style={{ height: 8, width: current.status === 'uploading' ? `${current.percent}%` : '100%', backgroundColor: current.status === 'failed' ? colors.destructive : colors.primary, opacity: current.status === 'preparing' ? 0.4 : 1 }} />
          </View>
          <Text variant="caption" tone={current.status === 'failed' ? 'destructive' : 'muted'} accessibilityLiveRegion="polite">
            {status}
          </Text>
          {current.status === 'failed' ? <Button variant="secondary" fullWidth={false} label={t('common.retry')} onPress={() => photos.retry(current.key)} /> : null}
          <Button
            variant="destructive"
            fullWidth={false}
            label={t('mobile.groups.tutor.form.imageRemove')}
            onPress={() => {
              photos.remove(current);
              onChange('');
            }}
          />
        </View>
      ) : value ? (
        <View style={{ gap: spacing[2] }}>
          <FeedImage mediaId={value} available={['THUMB', 'SMALL']} variant="THUMB" label={t('mobile.groups.tutor.form.imageCurrent')} style={{ width: '100%', height: 140, borderRadius: radiusRoles.control }} />
          <Button variant="destructive" fullWidth={false} label={t('mobile.groups.tutor.form.imageRemove')} onPress={() => onChange('')} />
        </View>
      ) : null}
      {!current || current.status === 'ready' ? (
        <View style={{ gap: spacing[2] }}>
          <Button variant="ghost" label={t('media.picker.takePhoto')} disabled={busy || !canAdd} onPress={() => pick('camera')} />
          <Button variant="ghost" label={t(value || current ? 'mobile.groups.tutor.form.imageChange' : 'media.picker.chooseFromLibrary')} disabled={busy || !canAdd} onPress={() => pick('library')} />
        </View>
      ) : null}
      {message ? (
        <Text variant="caption" tone="destructive" accessibilityRole="alert">
          {message}
        </Text>
      ) : null}
    </View>
  );
}
