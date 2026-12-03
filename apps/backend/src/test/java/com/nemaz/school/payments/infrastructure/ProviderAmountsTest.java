package com.nemaz.school.payments.infrastructure;

import java.math.BigDecimal;

import com.nemaz.school.payments.domain.ProviderUnavailableException;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.node.JsonNodeFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Minor and major units, exactly, with the currency's digits from the database (here: a test double of it). */
class ProviderAmountsTest {

	private final ProviderAmounts amounts = TestCurrencies.amounts();

	private final JsonNodeFactory nodes = JsonNodeFactory.instance;

	@Test
	void minorToMajorUsesTheCurrencysDigits() {
		assertThat(this.amounts.toMajor(12_345, "ETB")).isEqualTo("123.45");
		assertThat(this.amounts.toMajor(5, "ETB")).isEqualTo("0.05");
		assertThat(this.amounts.toMajor(12_345, "JPY")).isEqualTo("12345");
		assertThatThrownBy(() -> this.amounts.toMajor(1, "XXX")).isInstanceOf(ProviderUnavailableException.class);
		assertThatThrownBy(() -> this.amounts.toMajor(1, "etb")).isInstanceOf(ProviderUnavailableException.class);
	}

	@Test
	void majorToMinorIsExactOrNothing() {
		assertThat(this.amounts.toMinor(this.nodes.numberNode(100), "ETB")).isEqualTo(10_000L);
		assertThat(this.amounts.toMinor(this.nodes.numberNode(new BigDecimal("100.0")), "ETB")).isEqualTo(10_000L);
		assertThat(this.amounts.toMinor(this.nodes.stringNode("400.00"), "ETB")).isEqualTo(40_000L);
		assertThat(this.amounts.toMinor(this.nodes.stringNode("12.000"), "etb")).isEqualTo(1_200L);
		assertThat(this.amounts.toMinor(this.nodes.stringNode("0.005"), "ETB")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.stringNode("1e3"), "ETB")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.stringNode("-1"), "ETB")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.stringNode(" "), "ETB")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.booleanNode(true), "ETB")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.nullNode(), "ETB")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.numberNode(1.5), "JPY")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.numberNode(100), "XXX")).isNull();
		assertThat(this.amounts.toMinor(this.nodes.numberNode(100), null)).isNull();
	}

}
