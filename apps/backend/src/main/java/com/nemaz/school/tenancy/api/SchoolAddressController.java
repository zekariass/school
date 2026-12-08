package com.nemaz.school.tenancy.api;

import java.util.UUID;

import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.common.security.Permissions;
import com.nemaz.school.common.security.SchoolGate;
import com.nemaz.school.tenancy.application.SchoolAddressService;
import com.nemaz.school.tenancy.application.SchoolAddressService.SchoolAddressView;
import com.nemaz.school.tenancy.application.SchoolAddressService.UpdateSchoolAddressRequest;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** A school's address and printed contact lines ({@code school.settings.manage}; 404 for a school the caller cannot see). */
@RestController
@RequestMapping("/api/v1/schools/{schoolId}/address")
@Tag(name = "schools")
public class SchoolAddressController {

	private final SchoolAddressService addresses;

	private final SchoolGate gate;

	SchoolAddressController(SchoolAddressService addresses, SchoolGate gate) {
		this.addresses = addresses;
		this.gate = gate;
	}

	@GetMapping
	@Operation(operationId = "getSchoolAddress", summary = """
			The school's address by the levels of its country, and the telephone, P.O. box and fax printed on its documents \
			(school.settings.manage). The areas to choose from are GET /reference/countries/{code}/administrative-areas""")
	public SchoolAddressView get(@PathVariable UUID schoolId) {
		this.gate.require(CurrentUser.require(), schoolId, Permissions.SCHOOL_SETTINGS_MANAGE);
		return this.addresses.get(schoolId);
	}

	@PutMapping
	@Operation(operationId = "updateSchoolAddress", summary = """
			Replaces the school's address and contact lines (school.settings.manage). A level with areas takes one of them \
			(400 school.address.area_required), a level without takes text. Documents already prepared keep what they printed""")
	public SchoolAddressView update(@PathVariable UUID schoolId, @RequestBody UpdateSchoolAddressRequest request) {
		CurrentUser user = CurrentUser.require();
		this.gate.require(user, schoolId, Permissions.SCHOOL_SETTINGS_MANAGE);
		return this.addresses.update(schoolId, request, user.userId());
	}

}
