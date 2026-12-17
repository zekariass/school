import { useEffect, useState } from 'react';

/** The clock, ticking every `everyMs` while `active` (a hold's countdown, a lesson about to open); a fixed reading otherwise. */
export function useNow(active: boolean, everyMs = 1000): number {
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    if (!active) return undefined;
    const handle = setInterval(() => setNow(Date.now()), everyMs);
    return () => clearInterval(handle);
  }, [active, everyMs]);
  return now;
}
