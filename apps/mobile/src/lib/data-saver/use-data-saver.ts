import { useCallback, useState } from 'react';

import { usePreferences } from '@/lib/preferences/preferences-provider';

import { listBatchSize, listWindowSize, offersFullQuality } from './rules';

/** The data saver choice (settings screen switch). */
export function useDataSaver(): boolean {
  return usePreferences().dataSaver;
}

/** `windowSize` and `maxToRenderPerBatch` for a FlatList that shows pictures; `normal` are the list's own values without the data saver. */
export function useListWindow(normal: { windowSize?: number; maxToRenderPerBatch?: number } = {}) {
  const dataSaver = useDataSaver();
  return {
    windowSize: listWindowSize(dataSaver, normal.windowSize),
    maxToRenderPerBatch: listBatchSize(dataSaver, normal.maxToRenderPerBatch),
  };
}

/**
 * State of one viewer (photo viewer, story, portfolio gallery): with the data saver on it opens the SMALL rendition and
 * `load()` (the "Load full quality" button) switches this viewer, and only this one, to MEDIUM. It starts again on the next opening.
 */
export function useFullQuality() {
  const dataSaver = useDataSaver();
  const [fullQuality, setFullQuality] = useState(false);
  const load = useCallback(() => setFullQuality(true), []);
  return { dataSaver, fullQuality, offer: offersFullQuality({ dataSaver, fullQuality }), load };
}
