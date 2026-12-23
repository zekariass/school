package com.nemaz.school.common.security;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an endpoint as a sensitive action that needs a fresh proof of the second factor (U-51 "step-up"): role grants and
 * revocations, account locks, consent changes made by staff, data exports and opening a support view. The identity module checks it
 * before the handler runs: a caller whose account has a second factor and whose session has not proved it within
 * {@code school.auth.mfa.step-up-window} is answered 403 {@code mfa.step_up_required}; the client asks for a code
 * ({@code POST /api/v1/me/mfa/verify}) and sends the same request again. A caller without a second factor passes (there is nothing
 * to re-prove; with enforcement on, a privileged account without one cannot reach the endpoint at all). Annotate the controller
 * method; nothing else is needed.
 */
@Target(ElementType.METHOD)
@Retention(RetentionPolicy.RUNTIME)
@Documented
public @interface RequiresStepUp {

	/** The problem code of the refusal. */
	String CODE = "mfa.step_up_required";

}
