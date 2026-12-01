package com.nemaz.school.system.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import com.nemaz.school.common.web.ClientRequests;
import com.nemaz.school.system.SchoolProperties;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/**
 * The web server's forwarded client address (U-40): read only for a request that proves it is the web server, and never in any
 * other case, so a client that calls the API directly cannot choose its own address.
 */
class WebForwardedIpFilterTest {

	private static final String SECRET = "k7Qp2Zr9Vx4Lm8Ns3Tb6Yc1Wd5Hf0Ja-web-secret";

	private static final String CONNECTION = "172.18.0.9";

	@AfterEach
	void clear() {
		RequestContextHolder.resetRequestAttributes();
	}

	private static WebForwardedIpFilter filter(String secret) {
		return new WebForwardedIpFilter(new SchoolProperties(null, null, null, null, null, null,
				new SchoolProperties.Web(new SchoolProperties.ForwardedIp(secret))));
	}

	private static MockHttpServletRequest request(String secret, String... ip) {
		MockHttpServletRequest request = new MockHttpServletRequest();
		request.setRemoteAddr(CONNECTION);
		if (secret != null) {
			request.addHeader(WebForwardedIpFilter.SECRET_HEADER, secret);
		}
		for (String value : ip) {
			request.addHeader(WebForwardedIpFilter.IP_HEADER, value);
		}
		return request;
	}

	/** Runs the filter and returns what {@code ClientRequests.ip()} says inside the request. */
	private static String ipSeenBy(WebForwardedIpFilter filter, MockHttpServletRequest request) throws ServletException, IOException {
		String[] seen = new String[1];
		MockFilterChain chain = new MockFilterChain() {
			@Override
			public void doFilter(jakarta.servlet.ServletRequest req, jakarta.servlet.ServletResponse res) {
				RequestContextHolder.setRequestAttributes(new ServletRequestAttributes((jakarta.servlet.http.HttpServletRequest) req));
				seen[0] = ClientRequests.ip();
			}
		};
		filter.doFilter(request, new MockHttpServletResponse(), chain);
		return seen[0];
	}

	@Test
	void theRightSecretMakesTheForwardedAddressTheClientAddress() throws Exception {
		assertThat(ipSeenBy(filter(SECRET), request(SECRET, "203.0.113.7"))).isEqualTo("203.0.113.7");
	}

	@Test
	void ipv6IsAcceptedAndNormalised() throws Exception {
		assertThat(ipSeenBy(filter(SECRET), request(SECRET, "2001:0DB8:0:0:0:0:0:1"))).isEqualTo("2001:db8::1");
		assertThat(ipSeenBy(filter(SECRET), request(SECRET, "::ffff:203.0.113.7"))).isEqualTo("203.0.113.7");
	}

	@Test
	void aWrongOrAbsentSecretIsIgnoredSoTheConnectionAddressIsUsed() throws Exception {
		WebForwardedIpFilter filter = filter(SECRET);
		assertThat(ipSeenBy(filter, request("not-the-secret", "203.0.113.7"))).isEqualTo(CONNECTION);
		assertThat(ipSeenBy(filter, request(null, "203.0.113.7"))).isEqualTo(CONNECTION);
		assertThat(ipSeenBy(filter, request("", "203.0.113.7"))).isEqualTo(CONNECTION);
		// a prefix, a longer value and a different case are all wrong
		assertThat(ipSeenBy(filter, request(SECRET.substring(0, SECRET.length() - 1), "203.0.113.7"))).isEqualTo(CONNECTION);
		assertThat(ipSeenBy(filter, request(SECRET + "x", "203.0.113.7"))).isEqualTo(CONNECTION);
		assertThat(ipSeenBy(filter, request(SECRET.toUpperCase(), "203.0.113.7"))).isEqualTo(CONNECTION);
	}

	@Test
	void theAddressHeaderAloneNeverCounts() throws Exception {
		assertThat(ipSeenBy(filter(SECRET), request(null, "203.0.113.7"))).isEqualTo(CONNECTION);
		// X-Forwarded-For is never read either, with or without the secret
		MockHttpServletRequest request = request(SECRET);
		request.addHeader("X-Forwarded-For", "198.51.100.1");
		assertThat(ipSeenBy(filter(SECRET), request)).isEqualTo(CONNECTION);
	}

	@Test
	void whenNoSecretIsConfiguredTheSchemeIsOffWhateverTheRequestSays() throws Exception {
		for (String configured : new String[] { null, "", "   " }) {
			WebForwardedIpFilter off = filter(configured);
			assertThat(ipSeenBy(off, request(SECRET, "203.0.113.7"))).isEqualTo(CONNECTION);
			assertThat(ipSeenBy(off, request("", "203.0.113.7"))).isEqualTo(CONNECTION);
			assertThat(ipSeenBy(off, request(null, "203.0.113.7"))).isEqualTo(CONNECTION);
		}
	}

	@Test
	void anInvalidOrRepeatedAddressIsIgnoredEvenWithTheRightSecret() throws Exception {
		WebForwardedIpFilter filter = filter(SECRET);
		for (String bad : new String[] { "not-an-ip", "203.0.113.7, 198.51.100.1", "203.0.113.7:443", "999.1.1.1", "", " ",
				"203.0.113.7\r\nX-Evil: 1", "example.org", "2001:db8::1%eth0", "[2001:db8::1]" }) {
			assertThat(ipSeenBy(filter, request(SECRET, bad))).as(bad).isEqualTo(CONNECTION);
		}
		// two address headers: nobody knows which one the proxy meant, so neither is used
		assertThat(ipSeenBy(filter, request(SECRET, "203.0.113.7", "198.51.100.1"))).isEqualTo(CONNECTION);
		// two secret headers likewise
		MockHttpServletRequest twice = request(SECRET, "203.0.113.7");
		twice.addHeader(WebForwardedIpFilter.SECRET_HEADER, SECRET);
		assertThat(ipSeenBy(filter, twice)).isEqualTo(CONNECTION);
	}

	@Test
	void anAttributeThatArrivedWithTheRequestIsNeverTrusted() throws Exception {
		MockHttpServletRequest request = request(null);
		request.setAttribute(ClientRequests.TRUSTED_CLIENT_IP, "198.51.100.1");
		assertThat(ipSeenBy(filter(SECRET), request)).isEqualTo(CONNECTION);
	}

	@Test
	void twoWebClientsBehindTheSameConnectionAreTwoAddresses() throws Exception {
		WebForwardedIpFilter filter = filter(SECRET);
		assertThat(ipSeenBy(filter, request(SECRET, "203.0.113.7"))).isEqualTo("203.0.113.7");
		assertThat(ipSeenBy(filter, request(SECRET, "203.0.113.8"))).isEqualTo("203.0.113.8");
		assertThat(ipSeenBy(filter, request(null))).isEqualTo(CONNECTION);
	}

	@Test
	void theDirectConnectionIsUnaffectedWithoutAnyHeader() throws Exception {
		assertThat(ipSeenBy(filter(SECRET), request(null))).isEqualTo(CONNECTION);
	}

	@Test
	void theSecretIsComparedInConstantTime() throws Exception {
		byte[] configured = WebForwardedIpFilter.digestOf(SECRET);
		assertThat(WebForwardedIpFilter.secretMatches(SECRET, configured)).isTrue();
		assertThat(WebForwardedIpFilter.secretMatches(SECRET + "x", configured)).isFalse();
		assertThat(WebForwardedIpFilter.secretMatches("", configured)).isFalse();
		// the comparison is MessageDigest.isEqual over fixed-length digests, never String.equals on the secret itself
		try (InputStream in = WebForwardedIpFilter.class.getResourceAsStream("WebForwardedIpFilter.class")) {
			String constants = new String(in.readAllBytes(), StandardCharsets.ISO_8859_1);
			assertThat(constants).contains("isEqual").contains("SHA-256");
		}
	}

}
