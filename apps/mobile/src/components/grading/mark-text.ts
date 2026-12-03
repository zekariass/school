import { useTranslations } from 'use-intl';

import { markKind } from '@/lib/grading/marks';
import type { GradingResult } from '@/lib/grading/types';

/** A stored result in words, exactly as the API sent it: "34 out of 40", "Absent", "Excused" or "No mark". */
export function useMarkText(maxScore: number | undefined) {
  const t = useTranslations();
  return (result: GradingResult | undefined): string => {
    switch (markKind(result)) {
      case 'absent':
        return t('family.grading.result.absent');
      case 'excused':
        return t('family.grading.result.excused');
      case 'none':
        return t('family.grading.result.noMark');
      case 'marked':
        return maxScore === undefined ? String(result!.score) : t('family.grading.result.score', { score: String(result!.score), max: String(maxScore) });
    }
  };
}
