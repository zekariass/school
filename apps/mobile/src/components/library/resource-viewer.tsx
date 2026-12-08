import { useAudioPlayer, useAudioPlayerStatus } from 'expo-audio';
import { Image } from 'expo-image';
import * as WebBrowser from 'expo-web-browser';
import { useState } from 'react';
import { View } from 'react-native';
import { useTranslations } from 'use-intl';

import { useDataSaver, useFullQuality } from '@/lib/data-saver/use-data-saver';
import { canOpenOriginal, safeLink, viewerKind } from '@/lib/library/model';
import { fetchOriginalLink } from '@/lib/library/requests';
import type { LibraryResource } from '@/lib/library/types';
import { aspectOf, clampAspect } from '@/lib/feed/media-layout';
import { useMediaUrl } from '@/lib/media/use-media';
import { useAppTheme } from '@/lib/theme/theme-provider';

import { FeedImage } from '../feed/feed-image';
import { LoadFullQuality } from '../media/load-full-quality';
import { ProblemBanner } from '../problem-banner';
import { Button, Text } from '../ui';

/**
 * Opens a resource: a picture, the API's first-page preview of a PDF (on a press with the data saver on), audio played from a
 * one-time link, a link in the in-app browser, and the file itself only where the API allows a download. No link is kept.
 */
export function ResourceViewer({ resource }: { resource: LibraryResource }) {
  const t = useTranslations();
  const { spacing } = useAppTheme();
  const kind = viewerKind(resource);
  const media = resource.media;
  const link = safeLink(resource.externalUrl);
  const quality = useFullQuality();
  const [audio, setAudio] = useState<string | null>(null);
  const [problem, setProblem] = useState<unknown>(null);
  const [busy, setBusy] = useState(false);

  async function withOriginal(then: (url: string) => void) {
    if (!media || busy) return;
    setBusy(true);
    setProblem(null);
    try {
      then(await fetchOriginalLink(media.id));
    } catch (error) {
      setProblem(error);
    } finally {
      setBusy(false);
    }
  }
  const open = (url: string) => void WebBrowser.openBrowserAsync(url).catch(() => undefined);

  return (
    <View style={{ gap: spacing[3] }}>
      {kind === 'image' && media ? (
        <>
          {quality.offer ? <LoadFullQuality onPress={quality.load} /> : null}
          <FeedImage
            mediaId={media.id}
            available={media.variants}
            variant="MEDIUM"
            fullQuality={quality.fullQuality}
            contentFit="contain"
            label={resource.title}
            style={{ width: '100%', aspectRatio: clampAspect(aspectOf(media)) }}
          />
        </>
      ) : null}
      {kind === 'pdf' && media ? <PdfPreview mediaId={media.id} title={resource.title} /> : null}
      {kind === 'audio' ? (
        canOpenOriginal(resource) ? (
          audio ? <AudioControls url={audio} /> : <Button variant="secondary" label={t('mobile.library.viewer.play')} loading={busy} onPress={() => void withOriginal(setAudio)} />
        ) : (
          <Text variant="caption">{t('mobile.library.viewer.audioNotAllowed')}</Text>
        )
      ) : null}
      {kind === 'link' ? (
        link ? (
          <>
            <Text variant="caption">{t('mobile.library.viewer.leaving', { host: link.host })}</Text>
            <Button label={t('mobile.library.viewer.openLink')} onPress={() => open(link.href)} />
          </>
        ) : (
          <Text variant="caption">{t('mobile.library.viewer.badLink')}</Text>
        )
      ) : null}
      {kind !== 'audio' && canOpenOriginal(resource) ? <Button variant="secondary" label={t('mobile.library.viewer.openFile')} loading={busy} onPress={() => void withOriginal(open)} /> : null}
      {problem ? <ProblemBanner error={problem} fallbackTitle={t('mobile.library.failedTitle')} fallbackBody={t('mobile.library.failedBody')} /> : null}
    </View>
  );
}

function PdfPreview({ mediaId, title }: { mediaId: string; title: string }) {
  const t = useTranslations();
  const saver = useDataSaver();
  const [asked, setAsked] = useState(false);
  const show = !saver || asked;
  const url = useMediaUrl(show ? mediaId : null, 'PDF_PREVIEW');
  if (!show) return <Button variant="ghost" label={t('mobile.library.viewer.loadPreview')} onPress={() => setAsked(true)} />;
  return (
    <View style={{ gap: 4 }}>
      {url.data ? (
        <Image
          source={{ uri: url.data.url, cacheKey: `library-${mediaId}` }}
          cachePolicy="memory"
          contentFit="contain"
          accessibilityLabel={t('mobile.library.viewer.preview', { title })}
          style={{ width: '100%', aspectRatio: 3 / 4 }}
        />
      ) : null}
      <Text variant="caption">{t('mobile.library.viewer.firstPage')}</Text>
    </View>
  );
}

/** Mounted only after "Play": the player is released with the screen. */
function AudioControls({ url }: { url: string }) {
  const t = useTranslations();
  const player = useAudioPlayer(url);
  const status = useAudioPlayerStatus(player);
  function toggle() {
    if (status.playing) return player.pause();
    if (status.didJustFinish) void player.seekTo(0);
    player.play();
  }
  return <Button variant="secondary" label={status.playing ? t('mobile.library.viewer.pause') : t('mobile.library.viewer.play')} onPress={toggle} />;
}
