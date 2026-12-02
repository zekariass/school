import { randomUUID } from 'expo-crypto';
import type * as ImagePicker from 'expo-image-picker';
import { useCallback, useEffect, useRef, type Dispatch } from 'react';
import { useTranslations } from 'use-intl';

import type { HandInAction } from '@/lib/assignments/handin';
import type { PhotoDraft } from '@/lib/assignments/outbox';
import { policyFor, typeLabels, validateFile, type FileProblem } from '@/lib/media/policies';
import { deletePrepared, pickPhoto, prepareImage, type PickSource } from '@/lib/media/upload';
import { useMediaPolicies } from '@/lib/media/use-media';

/**
 * Picks and converts the pictures of a hand-in, on the device only: the photo is shrunk to JPEG (no location data) and kept in the
 * app's cache folder. It is NOT uploaded here: the hand-in outbox uploads it when there is a connection, so a picture can be taken
 * and handed in with the phone offline. The converted copies are deleted when the hand-in is sent or given up (the outbox does it)
 * and, for pictures still in the form, when the screen closes.
 *
 * `add` answers with a message to show when there is no photo to add (permission, no camera, wrong kind), else null.
 */
export function useHandInPhotos({ dispatch }: { dispatch: Dispatch<HandInAction> }) {
  const t = useTranslations();
  const policies = useMediaPolicies();
  const policy = policies.data ? policyFor(policies.data, 'SUBMISSION') : undefined;
  /** Converted copies that this screen still owns (not handed to the outbox). */
  const owned = useRef(new Map<string, PhotoDraft>());
  const picked = useRef(new Set<string>());

  const describeFile = useCallback(
    (file: FileProblem): string => {
      switch (file.code) {
        case 'empty':
          return t('media.errors.empty');
        case 'type':
          return t('media.errors.type', { types: file.types.join(', ') });
        case 'size':
          return t('media.errors.size', { size: file.maxMb });
      }
    },
    [t],
  );

  const add = useCallback(
    async (source: PickSource): Promise<string | null> => {
      const result = await pickPhoto(source);
      switch (result.status) {
        case 'cancelled':
          return null;
        case 'denied':
          return source === 'camera' ? t('media.picker.cameraDenied') : t('media.picker.libraryDenied');
        case 'unavailable':
          return t('media.picker.cameraUnavailable');
        case 'unsupported':
          return policy ? t('media.errors.type', { types: typeLabels(Object.keys(policy.maxBytesByMimeType)).join(', ') }) : t('media.errors.processing');
        case 'picked': {
          const asset: ImagePicker.ImagePickerAsset = result.asset;
          picked.current.add(asset.uri);
          try {
            const image = await prepareImage(asset);
            if (policy) {
              const invalid = validateFile({ type: image.mimeType, size: image.sizeBytes }, policy);
              if (invalid) {
                deletePrepared(image.uri);
                return describeFile(invalid);
              }
            }
            const photo: PhotoDraft = { key: randomUUID(), uri: image.uri, fileName: image.fileName, sizeBytes: image.sizeBytes };
            owned.current.set(photo.key, photo);
            dispatch({ type: 'addPhoto', photo });
            return null;
          } catch {
            return t('media.errors.processing');
          }
        }
      }
    },
    [describeFile, dispatch, policy, t],
  );

  /** A picture was taken out of the form: its copy on the phone goes. */
  const remove = useCallback(
    (key: string) => {
      const photo = owned.current.get(key);
      if (photo) deletePrepared(photo.uri);
      owned.current.delete(key);
      dispatch({ type: 'removePhoto', key });
    },
    [dispatch],
  );

  /** The pictures went to the outbox, which deletes them once sent or given up: this screen must not. */
  const handOff = useCallback((photos: readonly PhotoDraft[]) => {
    for (const photo of photos) owned.current.delete(photo.key);
  }, []);

  /** Pictures came back from a failed hand-in to be changed: this screen owns them again. */
  const adopt = useCallback((photos: readonly PhotoDraft[]) => {
    for (const photo of photos) owned.current.set(photo.key, photo);
  }, []);

  // Closing the screen: the copies still in the form go, and the picker's own copy in the cache folder (never the library original).
  useEffect(() => {
    const files = owned.current;
    const assets = picked.current;
    return () => {
      for (const photo of files.values()) deletePrepared(photo.uri);
      for (const uri of assets) if (uri.includes('/ImagePicker/')) deletePrepared(uri);
    };
  }, []);

  return { add, remove, handOff, adopt };
}
