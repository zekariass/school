package com.nemaz.school.classroom.application;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import com.nemaz.school.classroom.ClassroomOwnerPolicy;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/** The registered {@link ClassroomOwnerPolicy} beans, by owner type (two beans for one type refuse to start). */
@Component
class ClassroomOwners {

	static final Pattern OWNER_TYPE = Pattern.compile("^[A-Z][A-Z0-9_]{1,39}$");

	private final Map<String, ClassroomOwnerPolicy> byType = new HashMap<>();

	ClassroomOwners(ObjectProvider<ClassroomOwnerPolicy> policies) {
		for (ClassroomOwnerPolicy policy : policies.orderedStream().toList()) {
			if (!OWNER_TYPE.matcher(policy.ownerType()).matches()) {
				throw new IllegalStateException("Classroom owner type " + policy.ownerType() + " must be upper case");
			}
			if (this.byType.put(policy.ownerType(), policy) != null) {
				throw new IllegalStateException("Two classroom owner policies for " + policy.ownerType());
			}
		}
	}

	Optional<ClassroomOwnerPolicy> policy(String ownerType) {
		return Optional.ofNullable((ownerType != null) ? this.byType.get(ownerType) : null);
	}

}
