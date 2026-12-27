package com.nemaz.school.system.security;

import java.util.List;

import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.common.web.RequestIds;
import com.nemaz.school.system.SchoolProperties;
import jakarta.servlet.http.HttpServletRequest;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

/**
 * API security: stateless bearer tokens, deny-by-default, problem-details errors.
 * <ul>
 * <li>Access tokens are ES256 JWTs issued by the identity module, which also provides the
 * {@link JwtDecoder} (issuer, audience, expiry, signature) and the converter that turns a
 * token into the {@code CurrentUser} principal (session deny-list, account status, role
 * grants).</li>
 * <li>Sign-in, refresh and logout are public: they authenticate with a code, a password or
 * a refresh token instead. Bearer headers are ignored on them, so a stale access token
 * cannot block a refresh.</li>
 * <li>The WebSocket handshake at {@code /ws} is open at HTTP level: the real-time gateway
 * authenticates the STOMP CONNECT frame (bearer token or single-use ticket) and checks the
 * Origin header against {@code school.cors.allowed-origins}.</li>
 * <li>Method security ({@code @PreAuthorize}) checks permissions per endpoint, usually through
 * the {@code @authz} bean (scope-aware).</li>
 * <li>CSRF protection is off: no cookies are read, and the web app's BFF adds an Origin check
 * (M1c).</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableMethodSecurity
public class SecurityConfig {

	/** Unauthenticated endpoints of the identity module (POST only). */
	public static final String[] PUBLIC_AUTH_ENDPOINTS = { "/api/v1/auth/otp/request", "/api/v1/auth/otp/verify",
			"/api/v1/auth/password", "/api/v1/auth/login-code", "/api/v1/auth/refresh", "/api/v1/auth/logout",
			// u51: the second step of a sign-in (the challenge token of the first step is the credential)
			"/api/v1/auth/mfa/verify",
			// Accepting a guardian invitation as a (possibly new) adult (M5): preview, one-time code, accept.
			"/api/v1/invitations/preview", "/api/v1/invitations/otp", "/api/v1/invitations/accept" };

	/**
	 * Unauthenticated reads: the current text of a policy (M5), shown before anyone has an account, and the country's emergency
	 * information (a child on the sign-in screen must see it; it is rate limited per client address and never looks at the caller).
	 */
	public static final String[] PUBLIC_GET_ENDPOINTS = { "/api/v1/policies/{policyType}", "/api/v1/safety/emergency-info" };

	// t1 report cards (M41)
	/**
	 * Unauthenticated POSTs that are reads: the check of a printed report card or transcript. The token travels in the body, the
	 * caller is never looked at (bearer headers are ignored) and the lookup is rate limited per client address.
	 */
	public static final String[] PUBLIC_LOOKUP_ENDPOINTS = { "/api/v1/documents/verify" };

	// t3 payments (M22a)
	/**
	 * Payment provider webhooks (POST only): the provider's signature is the credential, checked first by the payments module
	 * (body size limit, rate limit, constant-time signature, replay-safe intake). Bearer headers are ignored on them.
	 */
	public static final String WEBHOOK_PATH_PREFIX = "/api/v1/payments/webhooks/";

	/**
	 * SMS delivery receipts (POST only, module sms): the provider's HMAC signature or shared token is the credential, checked
	 * first, in constant time, over the raw body; a body size limit and a rate limit per client address apply. Bearer headers are
	 * ignored on them.
	 */
	public static final String SMS_RECEIPT_PATH_PREFIX = "/api/v1/sms/receipts/";

	// M45 online classroom
	/**
	 * The video provider's webhook (POST only, module classroom): the provider's RSA signature over the raw body is the credential,
	 * checked first; a body size limit and a fail-closed rate limit per client address apply. Bearer headers are ignored on it.
	 */
	public static final String CLASSROOM_WEBHOOK_PATH = "/api/v1/classroom/webhooks/realtimekit";

	/**
	 * The e-mail provider's bounce and complaint webhook (POST only, system.email): the provider's HMAC-SHA256 signature over the raw
	 * body is the credential, checked first in constant time; a body size limit and a fail-closed rate limit per client address apply.
	 * Bearer headers are ignored on it.
	 */
	public static final String EMAIL_WEBHOOK_PATH = "/api/v1/email/webhooks/zeptomail";

	public static final String[] PUBLIC_WEBHOOK_ENDPOINTS = { WEBHOOK_PATH_PREFIX + "*", SMS_RECEIPT_PATH_PREFIX + "*",
			CLASSROOM_WEBHOOK_PATH, EMAIL_WEBHOOK_PATH };

	@Bean
	SecurityFilterChain apiSecurity(HttpSecurity http, ProblemSecurityHandlers handlers, SchoolProperties props,
			JwtDecoder jwtDecoder, Converter<Jwt, AbstractAuthenticationToken> principalConverter) throws Exception {
		http.csrf(AbstractHttpConfigurer::disable)
			.cors(Customizer.withDefaults())
			.sessionManagement((session) -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.httpBasic(AbstractHttpConfigurer::disable)
			.formLogin(AbstractHttpConfigurer::disable)
			.logout(AbstractHttpConfigurer::disable)
			.requestCache(AbstractHttpConfigurer::disable)
			.exceptionHandling((ex) -> ex.authenticationEntryPoint(handlers).accessDeniedHandler(handlers))
			.oauth2ResourceServer((resource) -> resource.bearerTokenResolver(bearerTokenResolver())
				.authenticationEntryPoint(handlers)
				.accessDeniedHandler(handlers)
				.jwt((jwt) -> jwt.decoder(jwtDecoder).jwtAuthenticationConverter(principalConverter)))
			.authorizeHttpRequests((auth) -> {
				auth.requestMatchers(HttpMethod.GET, "/api/v1/meta").permitAll();
				auth.requestMatchers(HttpMethod.POST, PUBLIC_AUTH_ENDPOINTS).permitAll();
				auth.requestMatchers(HttpMethod.POST, PUBLIC_LOOKUP_ENDPOINTS).permitAll();
				auth.requestMatchers(HttpMethod.GET, PUBLIC_GET_ENDPOINTS).permitAll();
				auth.requestMatchers(HttpMethod.POST, PUBLIC_WEBHOOK_ENDPOINTS).permitAll();
				// WebSocket handshake: the credential is checked at STOMP CONNECT (realtime module)
				auth.requestMatchers(HttpMethod.GET, "/ws", "/ws/**").permitAll();
				auth.requestMatchers("/actuator/health", "/actuator/health/**", "/actuator/info").permitAll();
				if (props.security().publicApiDocs()) {
					auth.requestMatchers("/v3/api-docs", "/v3/api-docs/**", "/swagger-ui.html", "/swagger-ui/**")
						.permitAll();
				}
				if (props.security().publicMetrics()) {
					auth.requestMatchers("/actuator/prometheus").permitAll();
				}
				auth.requestMatchers("/error").permitAll();
				auth.anyRequest().authenticated();
			});
		return http.build();
	}

	/** Reads {@code Authorization: Bearer}, except on the public sign-in, refresh, logout, public read and webhook endpoints. */
	static BearerTokenResolver bearerTokenResolver() {
		DefaultBearerTokenResolver header = new DefaultBearerTokenResolver();
		List<String> publicPaths = List.of(PUBLIC_AUTH_ENDPOINTS);
		return (HttpServletRequest request) -> {
			String path = request.getRequestURI().substring(request.getContextPath().length());
			if (publicPaths.contains(path) || ("POST".equals(request.getMethod()) && List.of(PUBLIC_LOOKUP_ENDPOINTS).contains(path))
					|| ("GET".equals(request.getMethod())
					&& (path.startsWith("/api/v1/policies/") || path.equals("/api/v1/safety/emergency-info")))
					|| ("POST".equals(request.getMethod())
					&& (path.startsWith(WEBHOOK_PATH_PREFIX) || path.startsWith(SMS_RECEIPT_PATH_PREFIX)
							|| path.equals(CLASSROOM_WEBHOOK_PATH) || path.equals(EMAIL_WEBHOOK_PATH)))) {
				return null;
			}
			return header.resolve(request);
		};
	}

	@Bean
	CorsConfigurationSource corsConfigurationSource(SchoolProperties props) {
		CorsConfiguration cors = new CorsConfiguration();
		cors.setAllowedOrigins(props.cors().allowedOrigins());
		cors.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
		cors.setAllowedHeaders(List.of("Authorization", "Content-Type", "Accept-Language", Idempotent.HEADER,
				RequestIds.HEADER));
		cors.setExposedHeaders(List.of(RequestIds.HEADER, Idempotent.REPLAYED_HEADER, HttpHeaders.RETRY_AFTER));
		cors.setMaxAge(3600L);
		UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
		source.registerCorsConfiguration("/**", cors);
		return source;
	}

}
