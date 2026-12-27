package com.nemaz.school.translation.infrastructure;

import java.net.URI;
import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

/**
 * The HTTP client of a translation provider: bounded (connect and read timeouts), no redirects (the key header is never
 * carried to another host), JSON. Nothing here logs: the adapters log only the provider, the HTTP status and a failure class,
 * never a body (the request and the answer both carry families' text).
 */
final class ProviderClients {

	private ProviderClients() {
	}

	static RestClient.Builder builder(URI baseUrl, Duration connectTimeout, Duration timeout) {
		if (baseUrl == null || baseUrl.getHost() == null
				|| !("https".equals(baseUrl.getScheme()) || "http".equals(baseUrl.getScheme()))) {
			throw new IllegalStateException("The base URL of the translation provider must be an absolute http(s) URL");
		}
		HttpClient http = HttpClient.newBuilder()
			.connectTimeout(connectTimeout)
			.followRedirects(HttpClient.Redirect.NEVER)
			.build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(http);
		factory.setReadTimeout(timeout);
		return RestClient.builder()
			.requestFactory(factory)
			.baseUrl(baseUrl.toString().replaceAll("/+$", ""))
			.defaultHeader(HttpHeaders.ACCEPT, MediaType.APPLICATION_JSON_VALUE);
	}

}
