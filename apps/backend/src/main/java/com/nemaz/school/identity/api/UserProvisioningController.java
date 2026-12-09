package com.nemaz.school.identity.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.web.Idempotent;
import com.nemaz.school.identity.application.UserProvisioningService;
import com.nemaz.school.identity.application.UserProvisioningService.Provision;
import com.nemaz.school.identity.application.UserProvisioningService.UserMatch;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal user provisioning for administrators. Users are global identities; what a user may
 * do is decided by role assignments, which are scope-checked on their own. Holding
 * {@code platform.roles.manage} at any scope is enough to create a user; finding one (by phone, e-mail or id) is limited to
 * the people inside the caller's own scope, except for platform administrators.
 */
@RestController
@RequestMapping("/api/v1/platform/users")
@Tag(name = "platform-users")
public class UserProvisioningController {

	private static final String CAN_MANAGE_ROLES = "@authz.anywhere('"
			+ Permissions.PLATFORM_ROLES_MANAGE + "')";

	private final UserProvisioningService service;

	UserProvisioningController(UserProvisioningService service) {
		this.service = service;
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	@Idempotent
	@PreAuthorize(CAN_MANAGE_ROLES)
	@Operation(operationId = "createUser",
			summary = """
			Create an ACTIVE user whose phone or email is marked verified (the administrator vouches for it). For an \
			administrator below the platform an existing phone or email answers like a new account (the existing id, the typed \
			name, the typed contact masked) and a contact whose account is not active is 409 user.contact_unavailable""")
	public CreatedUserResponse create(@Valid @RequestBody CreateUserRequest r) {
		return CreatedUserResponse.from(this.service.create(CurrentUser.require(), new Provision(r.phone(), r.email(), r.country(),
				r.givenName(), r.familyName(), r.displayName(), r.preferredLanguage())));
	}

	@PostMapping("/lookup")
	@PreAuthorize(CAN_MANAGE_ROLES)
	@Operation(operationId = "lookupUser", summary = """
			Find a user by an exact phone or email (no listing or search); 404 when there is none or, for an administrator \
			below the platform, when the person holds no role or membership inside the administrator's scope. The phone or \
			email travels in the body, never in the URL; never cached (Cache-Control: no-store)""")
	public ResponseEntity<UserMatchResponse> lookup(@Valid @RequestBody UserLookupRequest r) {
		UserMatchResponse match = UserMatchResponse.from(this.service.lookup(CurrentUser.require(), r.phone(), r.email(),
				r.country()));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(match);
	}

	@GetMapping("/{id}")
	@PreAuthorize(CAN_MANAGE_ROLES)
	@Operation(operationId = "getUser", summary = """
			A user's display name and masked destination, by id; 404 for a user outside the caller's scope (platform \
			administrators see everybody)""")
	public UserMatchResponse get(@PathVariable UUID id) {
		return UserMatchResponse.from(this.service.get(CurrentUser.require(), id));
	}

	public record CreateUserRequest(@Size(max = 32, message = "validation.tooLong") String phone,
			@Size(max = 254, message = "validation.tooLong") String email,
			@Pattern(regexp = "^[A-Za-z]{2}$", message = "validation.invalid") String country,
			@NotBlank(message = "validation.required") @Size(max = 100, message = "validation.tooLong") String givenName,
			@Size(max = 100, message = "validation.tooLong") String familyName,
			@Size(max = 100, message = "validation.tooLong") String displayName,
			@Pattern(regexp = "^[a-z]{2,3}$", message = "validation.invalid") String preferredLanguage) {
	}

	/** One of {@code phone} or {@code email}; personal data, so {@link #toString()} never shows the values. */
	public record UserLookupRequest(@Size(max = 32, message = "validation.tooLong") String phone,
			@Size(max = 254, message = "validation.tooLong") String email,
			@Pattern(regexp = "^[A-Za-z]{2}$", message = "validation.invalid") String country) {

		@Override
		public String toString() {
			return "UserLookupRequest[phone=" + (this.phone != null ? "redacted" : "null") + ", email="
					+ (this.email != null ? "redacted" : "null") + ", country=" + this.country + "]";
		}

	}

	public record CreatedUserResponse(@NotNull UUID id, @NotNull String displayName, String maskedPhone,
			String maskedEmail) {

		static CreatedUserResponse from(UserProvisioningService.Created c) {
			return new CreatedUserResponse(c.id(), c.displayName(), c.maskedPhone(), c.maskedEmail());
		}

	}

	public record UserMatchResponse(@NotNull UUID id, @NotNull String displayName, @NotNull String maskedDestination,
			@NotNull String status) {

		static UserMatchResponse from(UserMatch m) {
			return new UserMatchResponse(m.id(), m.displayName(), m.maskedDestination(), m.status());
		}

	}

}
