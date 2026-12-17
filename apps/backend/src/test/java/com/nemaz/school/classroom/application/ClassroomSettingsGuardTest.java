package com.nemaz.school.classroom.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** The interim naming rule of the group presets (classroom.preset_name_invalid): a name says what the preset is. */
class ClassroomSettingsGuardTest {

	private static final String P = ClassroomSettings.PRESET_PREFIX;

	@Test
	void groupLearnerNamesContainLearnerGroupObserverNamesContainObserverAndHostNamesNeither() {
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "group_learner_video", "my_Learner_v")).isTrue();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "group_learner_audio", "grp-LEARNER")).isTrue();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "group_learner_video", "host_v")).isFalse();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "group_observer", "grp-observer")).isTrue();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "group_observer", "grp_learner_v")).isFalse();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "host_video", "tutor_v")).isTrue();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "host_audio", "group_learner_a")).isFalse();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "host_video", "the_Observer")).isFalse();
		// the one-to-one learner and observer presets and every other key are not restricted
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "learner_video", "anything")).isTrue();
		assertThat(ClassroomSettingsGuard.presetNameFits(P + "observer", "host")).isTrue();
		assertThat(ClassroomSettingsGuard.presetNameFits("classroom.provider", "REALTIMEKIT")).isTrue();
	}

}
