package com.nemaz.school.identity.application;

import java.time.Clock;
import java.time.Instant;
import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.RequiresStepUp;
import com.nemaz.school.identity.infrastructure.MfaStore;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Enforces the second factor on every signed-in request (U-51), before the handler runs:
 * <ol>
 * <li>An account with an ACTIVE second factor needs a session that proved it (the sign-in challenge, the enrolment or
 * {@code POST /me/mfa/verify}); otherwise 403 {@code mfa.verification_required}. This also covers the sign-ins that do not ask
 * for it themselves (an invitation, a refresh of a session that began before the factor existed).</li>
 * <li>With {@code school.auth.mfa.enforce} on, a privileged account ({@link MfaPolicy}) without a second factor may only enrol:
 * 403 {@code mfa.enrolment_required}. The grants are those of the request, so a role granted mid-session applies at once.</li>
 * <li>An endpoint marked {@link RequiresStepUp} needs, for an account with a second factor, a proof within
 * {@code school.auth.mfa.step-up-window}: 403 {@code mfa.step_up_required}.</li>
 * </ol>
 * The requests allowed to a session that still has to enrol or verify ({@link #RESTRICTED_ALLOWED}) only help it out of that state:
 * reading {@code /me} and the platform's public metadata, the second-factor endpoints that enrol or verify, and signing out
 * everywhere. The check runs before the endpoint's own authorization, so an enrolled person without the permission is first asked for
 * a code and then refused; it depends only on the caller's own session and reveals nothing else.
 */
@Configuration(proxyBeanMethods = false)
class MfaEnforcement implements WebMvcConfigurer, HandlerInterceptor {

	static final String ENROLMENT_REQUIRED = "mfa.enrolment_required";

	static final String VERIFICATION_REQUIRED = "mfa.verification_required";

	/** METHOD path: what a session that must still enrol or verify may do. */
	static final Set<String> RESTRICTED_ALLOWED = Set.of("GET /api/v1/me", "GET /api/v1/meta", "GET /api/v1/me/mfa",
			"POST /api/v1/me/mfa/totp", "POST /api/v1/me/mfa/totp/confirm", "POST /api/v1/me/mfa/verify",
			"POST /api/v1/auth/logout-all", "GET /api/v1/safety/emergency-info");

	private final UserSnapshotCache snapshots;

	private final MfaStore store;

	private final MfaProperties props;

	private final MfaService mfa;

	private final Clock clock;

	MfaEnforcement(UserSnapshotCache snapshots, MfaStore store, MfaProperties props, MfaService mfa, Clock clock) {
		this.snapshots = snapshots;
		this.store = store;
		this.props = props;
		this.mfa = mfa;
		this.clock = clock;
	}

	/** Lets a test in this package switch the privileged-account rule on and off in the shared application context. */
	void enforce(boolean on) {
		this.mfa.enforce(on);
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).addPathPatterns("/api/**").order(Ordered.HIGHEST_PRECEDENCE + 10);
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user == null) {
			return true;
		}
		UserSnapshotCache.UserSnapshot snapshot = this.snapshots.get(user.userId());
		boolean enrolled = snapshot != null && snapshot.secondFactor();
		boolean mustEnrol = !enrolled && this.mfa.required(user);
		if (!enrolled && !mustEnrol) {
			return true;
		}
		boolean stepUp = (handler instanceof HandlerMethod method) && method.hasMethodAnnotation(RequiresStepUp.class);
		if (!stepUp && allowed(request)) {
			return true;
		}
		if (mustEnrol) {
			throw ApiException.forbidden(ENROLMENT_REQUIRED);
		}
		Instant verifiedAt = this.store.verifiedAt(user.sessionId(), user.userId()).orElse(null);
		if (verifiedAt == null) {
			throw ApiException.forbidden(VERIFICATION_REQUIRED);
		}
		if (stepUp && !verifiedAt.plus(this.props.stepUpWindow()).isAfter(this.clock.instant())) {
			throw ApiException.forbidden(RequiresStepUp.CODE);
		}
		return true;
	}

	private static boolean allowed(HttpServletRequest request) {
		String path = request.getRequestURI().substring(request.getContextPath().length());
		return RESTRICTED_ALLOWED.contains(request.getMethod() + " " + path);
	}

}
