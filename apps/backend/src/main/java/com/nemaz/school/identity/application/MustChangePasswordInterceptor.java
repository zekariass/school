package com.nemaz.school.identity.application;

import java.util.Set;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * Enforces {@code password_credentials.must_change} (U-13): while an administrator-chosen password is unchanged, a signed-in request
 * is refused with 403 {@code auth.password_change_required} unless it can only help the owner out of that state: reading
 * {@code /me} (which carries {@code mustChangePassword}), changing the password and signing out everywhere. The flag comes from
 * the cached {@link UserSnapshotCache} that every authenticated request already reads, and is evicted when the password changes.
 * Off unless {@code school.auth.password.enforce-must-change} is true (the clients need a change-password screen first).
 */
@Configuration(proxyBeanMethods = false)
class MustChangePasswordInterceptor implements WebMvcConfigurer, HandlerInterceptor {

	private static final String ME = "/api/v1/me";

	private static final String ME_PASSWORD = "/api/v1/me/password";

	private static final String LOGOUT_ALL = "/api/v1/auth/logout-all";

	private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

	private final UserSnapshotCache snapshots;

	private volatile boolean enforce;

	MustChangePasswordInterceptor(UserSnapshotCache snapshots, IdentityProperties props) {
		this.snapshots = snapshots;
		this.enforce = props.password().enforceMustChange();
	}

	/** Lets a test in this package switch the rule on and off in the shared application context. */
	void enforce(boolean on) {
		this.enforce = on;
	}

	@Override
	public void addInterceptors(InterceptorRegistry registry) {
		registry.addInterceptor(this).addPathPatterns("/api/**");
	}

	@Override
	public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
		if (!this.enforce) {
			return true;
		}
		CurrentUser user = CurrentUser.current().orElse(null);
		if (user == null || allowed(request)) {
			return true;
		}
		UserSnapshotCache.UserSnapshot snapshot = this.snapshots.get(user.userId());
		if (snapshot != null && snapshot.mustChangePassword()) {
			throw ApiException.forbidden("auth.password_change_required");
		}
		return true;
	}

	private static boolean allowed(HttpServletRequest request) {
		String path = request.getRequestURI().substring(request.getContextPath().length());
		String method = request.getMethod();
		return (ME.equals(path) && READS.contains(method)) || (ME_PASSWORD.equals(path) && "PUT".equals(method))
				|| (LOGOUT_ALL.equals(path) && "POST".equals(method));
	}

}
