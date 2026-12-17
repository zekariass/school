package com.nemaz.school.messaging.application;

import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import com.nemaz.school.governance.DataSubject;
import com.nemaz.school.governance.ErasureContext;
import com.nemaz.school.governance.ErasureResult;
import com.nemaz.school.governance.ExportRows;
import com.nemaz.school.governance.ExportSection;
import com.nemaz.school.governance.PersonalDataHook;
import com.nemaz.school.governance.RetainedReason;

import org.springframework.stereotype.Component;

/**
 * The messaging module's one data-subject hook (M21b): the tutor inquiries ({@link TutorInquiryDataSubject}, M27a) and the school
 * conversations ({@link SchoolMessagesDataSubject}) side by side. Both parts keep the rules of {@link PersonalDataHook}: the
 * person's own words only, never another person's message; erasure tombstones, deletes or keeps (moderation evidence, safeguarded
 * conversations, legal holds) and says why.
 */
@Component
class MessagingDataSubject implements PersonalDataHook {

	private final TutorInquiryDataSubject inquiries;

	private final SchoolMessagesDataSubject school;

	MessagingDataSubject(TutorInquiryDataSubject inquiries, SchoolMessagesDataSubject school) {
		this.inquiries = inquiries;
		this.school = school;
	}

	@Override
	public String module() {
		return "messaging";
	}

	/** Before the tutors and identity hooks: the inquiries refer to both accounts. */
	@Override
	public int order() {
		return TutorInquiryDataSubject.ORDER;
	}

	@Override
	public ExportSection export(DataSubject subject) {
		Map<String, Object> data = new LinkedHashMap<>(this.inquiries.export(subject).data());
		data.putAll(this.school.export(subject));
		return ExportRows.section(module(), data);
	}

	@Override
	public ErasureResult erase(ErasureContext context) {
		ErasureResult first = this.inquiries.erase(context);
		ErasureResult second = this.school.erase(context);
		Set<RetainedReason> reasons = EnumSet.noneOf(RetainedReason.class);
		reasons.addAll(first.retained());
		reasons.addAll(second.retained());
		boolean erased = erasedSomething(first) || erasedSomething(second);
		if (reasons.isEmpty()) {
			return erased ? ErasureResult.erased() : ErasureResult.nothingHeld();
		}
		return erased ? ErasureResult.partlyRetained(reasons) : ErasureResult.retained(reasons);
	}

	private static boolean erasedSomething(ErasureResult result) {
		return result.outcome() == ErasureResult.Outcome.ERASED || result.outcome() == ErasureResult.Outcome.PARTLY_RETAINED;
	}

}
