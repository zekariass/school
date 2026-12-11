package com.nemaz.school.tutoring.application;

import java.util.Map;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.tenancy.SettingChangeGuard.Change;
import com.nemaz.school.tenancy.SettingScope;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Home tutorials cannot be switched on while the address cannot be sealed (M48 review). */
class HomeSettingsGuardTest {

	private static final String KEY = java.util.Base64.getEncoder().encodeToString("0123456789abcdefghijklmnopqrstuv".getBytes());

	private final JsonMapper json = JsonMapper.builder().build();

	private Change change(String key, Object after) {
		return new Change(key, SettingScope.platform(), this.json.valueToTree(false), this.json.valueToTree(after), null);
	}

	@Test
	void withoutAnActiveKeyTheSwitchCannotBeTurnedOnButCanBeTurnedOffAndOtherSettingsAreNotAsked() {
		HomeSettingsGuard noKey = new HomeSettingsGuard(new HomeAddressCipher(new HomeAddressProperties(null, Map.of())));
		assertThatThrownBy(() -> noKey.check(change("tutoring.home_enabled", true))).isInstanceOf(ApiException.class).extracting((e) -> ((ApiException) e).code())
			.isEqualTo("tutoring.home_key_required");
		assertThatCode(() -> noKey.check(change("tutoring.home_enabled", false))).doesNotThrowAnyException();
		assertThatCode(() -> noKey.check(change("tutoring.enabled", true))).doesNotThrowAnyException();
		HomeSettingsGuard withKey = new HomeSettingsGuard(new HomeAddressCipher(new HomeAddressProperties("k1", Map.of("k1", KEY))));
		assertThatCode(() -> withKey.check(change("tutoring.home_enabled", true))).doesNotThrowAnyException();
		assertThat(true).isTrue();
	}

}
