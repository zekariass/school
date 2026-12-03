package com.nemaz.school.payments;

import java.util.Map;
import java.util.UUID;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.support.FakePayableSource;
import com.nemaz.school.support.Persona;
import org.junit.jupiter.api.Test;

import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * The providers of a school's payable are those of the school's own country, as {@code tenancy.CountryResolver} resolves it
 * (M22b): an owner that names another country cannot route the payment to that country's providers.
 */
@IntegrationTest
class PaymentCountryTest extends PaymentTestSupport {

	@Test
	void aSchoolPayableUsesTheSchoolsCountry() throws Exception {
		Persona payer = payer("country-payer");
		UUID school = schoolWithPayments("country-school");
		UUID payable = this.payables.payable(payer.userId(), school, COUNTRY, 12_000, CURRENCY);
		initiate(payer, payable, 201);
		assertThat(count("select count(*) from payments where payable_id = ? and country_code = ?", payable, COUNTRY)).isEqualTo(1);
	}

	@Test
	void anOwnerNamingAnotherCountryThanItsSchoolsOpensNothing() throws Exception {
		Persona payer = payer("country-mismatch-payer");
		UUID school = schoolWithPayments("country-mismatch-school");
		UUID payable = this.payables.payable(payer.userId(), school, "KE", 12_000, "KES");
		int status = perform(post("/api/v1/payments").with(payer.bearer())
			.contentType(MediaType.APPLICATION_JSON)
			.content(this.json.writeValueAsString(Map.of("payableType", FakePayableSource.TYPE, "payableId", payable))))
			.getResponse()
			.getStatus();
		assertThat(status).isEqualTo(500);
		assertThat(count("select count(*) from payments where payable_id = ?", payable)).isZero();
	}

}
