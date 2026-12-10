import { useTranslations } from 'use-intl';

import { TutoringPage } from '@/components/tutoring/tutoring-page';
import { EmptyState } from '@/components/ui';

/**
 * "Group classes": the shell of the screen. Group classes arrive with a later milestone (M47), so this says so and calls nothing: no
 * query is made here, and the search of the first tab answers nobody for the group kind until then.
 */
export default function GroupClasses() {
  const t = useTranslations();
  return (
    <TutoringPage active="groups">
      {() => <EmptyState icon={{ ios: 'person.3.fill', android: 'groups' }} title={t('mobile.tutoring.groups.title')} body={t('mobile.tutoring.groups.body')} />}
    </TutoringPage>
  );
}
