package com.nemaz.school.messaging.application;

import java.util.List;
import java.util.UUID;

import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.messaging.application.MessagingModels.MessageItemView;
import com.nemaz.school.messaging.application.MessagingModels.MessageTranslationView;
import com.nemaz.school.messaging.application.MessagingPolicy.Access;
import com.nemaz.school.messaging.infrastructure.MessagingSettings;
import com.nemaz.school.translation.ContentTranslator;
import com.nemaz.school.translation.ContentTranslator.SourceType;
import com.nemaz.school.translation.ContentTranslator.Translation;
import com.nemaz.school.translation.ContentTranslator.TranslationJob;
import com.nemaz.school.translation.TranslationArea;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * "See translation" of a message (rule book R11.4, decision D5, proposed D76), through the {@code translation} module's
 * {@link ContentTranslator} (provider, cache, languages of the school's country, limits). <b>What may leave the platform:</b>
 * <ul>
 * <li>nothing unless the school switched {@code messaging.translation.enabled} on (default off) and a provider is available;</li>
 * <li>never the messages of a DIRECT conversation between an adult and a student, whatever the setting;</li>
 * <li>only the text of a message the caller may see now (SENT or EDITED), never ids, names of senders, media or the caller;
 * the names of the conversation's students, e-mail addresses and phone-like numbers are masked and put back locally; the
 * result is always labelled machine translated.</li>
 * </ul>
 */
@Service
public class MessageTranslations {

	private final JdbcClient jdbc;

	private final MessagingPolicy policy;

	private final MessageQueries queries;

	private final MessagingSettings settings;

	private final ContentTranslator translator;

	MessageTranslations(JdbcClient jdbc, MessagingPolicy policy, MessageQueries queries, MessagingSettings settings,
			ContentTranslator translator) {
		this.jdbc = jdbc;
		this.policy = policy;
		this.queries = queries;
		this.settings = settings;
		this.translator = translator;
	}

	@Transactional
	public MessageTranslationView translate(CurrentUser user, UUID conversationId, UUID messageId, String requested) {
		Access access = this.policy.access(user, conversationId);
		UUID schoolId = access.conversation().schoolId();
		if (schoolId == null || !this.settings.translation(schoolId)) {
			throw ApiException.forbidden("messaging.translation_disabled");
		}
		if (access.conversation().safeguarded()) {
			throw ApiException.forbidden("messaging.translation_not_allowed");
		}
		MessageItemView message = this.queries.view(user, access, messageId);
		if (message.body() == null || message.body().isBlank()
				|| !("SENT".equals(message.status()) || "EDITED".equals(message.status()))) {
			throw ApiException.badRequest("translation.empty");
		}
		Translation t = this.translator.translate(user, TranslationJob.of(TranslationArea.MESSAGING, schoolId, SourceType.MESSAGE,
				messageId, message.bodyLanguageCode(), "body", message.body(), studentsOf(conversationId), requested));
		return new MessageTranslationView(t.text(), t.sourceLanguage(), t.targetLanguage(), t.machineTranslated(), t.cached(),
				t.provider());
	}

	/** The students of the conversation (members acting as students and the child it is about). */
	private List<UUID> studentsOf(UUID conversationId) {
		return this.jdbc.sql("""
				select m.user_id from conversation_members m where m.conversation_id = :c and m.acting_as = 'STUDENT'
				union select c.context_student_id from conversations c where c.id = :c and c.context_student_id is not null""")
			.param("c", conversationId)
			.query(UUID.class)
			.list();
	}

}
