package com.nemaz.school.identity.application;

import java.time.LocalDate;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.identity.domain.User;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** One test per rule of {@link PasswordPolicy}. */
class PasswordPolicyTest {

	private final PasswordPolicy policy = new PasswordPolicy();

	private static void refused(Runnable call, String code) {
		assertThatThrownBy(call::run).isInstanceOfSatisfying(ApiException.class, (ex) -> {
			assertThat(ex.code()).isEqualTo(code);
			assertThat(ex.status().value()).isEqualTo(400);
		});
	}

	@Test
	void theBundledListIsLoadedAndSmall() {
		assertThat(this.policy.size()).isBetween(4_000, 10_000);
	}

	@Test
	void atLeastTwelveAndAtMost128Characters() {
		refused(() -> this.policy.validate(null, null), "password.too_weak");
		refused(() -> this.policy.validate("plum orbit", null), "password.too_weak");
		refused(() -> this.policy.validate("plum orbit7", null), "password.too_weak");
		assertThatCode(() -> this.policy.validate("plum orbit 7", null)).doesNotThrowAnyException();
		assertThatCode(() -> this.policy.validate("x9Kq!".repeat(25) + "abc", null)).doesNotThrowAnyException();
		refused(() -> this.policy.validate("x9Kq!".repeat(25) + "abcd", null), "password.too_long");
		// the minimum is the argument of the message
		assertThatThrownBy(() -> this.policy.validate("short", null))
			.isInstanceOfSatisfying(ApiException.class, (ex) -> assertThat(ex.args()).containsExactly(12));
	}

	@Test
	void commonPasswordsAndTheirPaddedOrSwappedFormsAreRefused() {
		for (String common : new String[] { "password1234", "Password2024!", "P@ssw0rd2025!!", "iloveyou1234", "qwertyuiop12",
				"Sunshine12345", "football2024", "welcome12345", "letmein12345", "correcthorsebatterystaple", "!!monkey123456",
				"1qaz2wsx3edc", "Dragon!!2026", "princess1234" }) {
			refused(() -> this.policy.validate(common, null), "password.too_common");
		}
	}

	@Test
	void repeatsRunsAndKeyboardRowsAreRefused() {
		for (String weak : new String[] { "aaaaaaaaaaaa", "abcabcabcabc", "121212121212", "123456789012", "abcdefghijkl",
				"zyxwvutsrqpo", "qwertyuiopqw", "poiuytrewqpo", "asdfghjkl;'!", "aabbccddaabb" }) {
			refused(() -> this.policy.validate(weak, null), "password.too_common");
		}
	}

	@Test
	void ordinaryPassphrasesAndRandomPasswordsPass() {
		for (String good : new String[] { "plum orbit lantern 51", "violet harbour keyring 77", "Tg7#pL2qWx9!", "a long enough password",
				"another long password", "my cat eats green tea", "kebab-fiddle-oyster", "ቡና በጠዋት ይጣፍጣል ሁልጊዜ" }) {
			assertThatCode(() -> this.policy.validate(good, null)).as(good).doesNotThrowAnyException();
		}
	}

	@Test
	void personalInformationOfTheAccountIsRefused() {
		User adult = User.createByAdmin("Marta", "Gebremedhin", "Marta Gebremedhin", "marta.g@example.org", "+15550001234567",
				null);
		refused(() -> this.policy.validate("hello Marta friend!", adult), "password.contains_personal_info");
		refused(() -> this.policy.validate("my gebremedhin family", adult), "password.contains_personal_info");
		refused(() -> this.policy.validate("x-marta.g-strong-x", adult), "password.contains_personal_info");
		refused(() -> this.policy.validate("call me at 0001234567", adult), "password.contains_personal_info");
		refused(() -> this.policy.validate("pin 000-1234-567 ok", adult), "password.contains_personal_info");
		assertThatCode(() -> this.policy.validate("plum orbit lantern 51", adult)).doesNotThrowAnyException();

		User student = User.createManaged("Abel", null, "Tesfaye", "Abel Tesfaye", LocalDate.of(2012, 1, 1), null, "abel.t",
				null);
		refused(() -> this.policy.validate("tesfaye rocks 2026", student), "password.contains_personal_info");
		refused(() -> this.policy.validate("hello abel.t again", student), "password.contains_personal_info");
		// short names (under four characters) alone are not matched: "Abel" is four and is
		refused(() -> this.policy.validate("i am ABEL the great", student), "password.contains_personal_info");
		User shortName = User.createManaged("Al", null, "Bo", "Al Bo", null, null, null, null);
		assertThatCode(() -> this.policy.validate("always bold moves 7", shortName)).doesNotThrowAnyException();
	}

	@Test
	void theCheckIsUnaffectedByCaseAccentsAndPunctuation() {
		User user = User.createByAdmin("José", null, "José", null, null, null);
		refused(() -> this.policy.validate("JOSE likes winter 9", user), "password.contains_personal_info");
		refused(() -> this.policy.validate("j.o.s.e likes winter 9", user), "password.contains_personal_info");
	}

}
