package com.nemaz.school.translation.infrastructure;

import java.time.Duration;
import java.util.List;

import com.nemaz.school.translation.TranslationProvider.TranslationException;
import com.nemaz.school.translation.TranslationProvider.TranslationRequest;
import com.nemaz.school.translation.application.TextMasking;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The OpenAI Chat Completions adapter against a local stub of the API. */
@ExtendWith(OutputCaptureExtension.class)
class OpenAiTranslationProviderTest {

	private static final String KEY = "sk-stub-key-for-the-tests-only-0123456789";

	private final JsonMapper json = JsonMapper.builder().build();

	private StubTranslationServer stub;

	@BeforeEach
	void start() throws Exception {
		this.stub = new StubTranslationServer("/v1" + OpenAiTranslationProvider.PATH);
	}

	@AfterEach
	void stop() {
		this.stub.close();
	}

	private OpenAiTranslationProvider provider(String model, String temperature) {
		TranslationProperties props = new TranslationProperties("openai", Duration.ofSeconds(2), Duration.ofSeconds(2),
				Duration.ofDays(90), new TranslationProperties.Google(this.stub.base(""), ""),
				new TranslationProperties.OpenAi(this.stub.base("/v1"), KEY, model, temperature, 2000));
		return new OpenAiTranslationProvider(props, this.json);
	}

	private static String completion(String content, String finish) {
		return "{\"id\":\"chatcmpl-1\",\"object\":\"chat.completion\",\"choices\":[{\"index\":0,\"message\":{\"role\":\"assistant\","
				+ "\"content\":" + ((content == null) ? "null" : "\"" + content + "\"") + ",\"refusal\":null},\"finish_reason\":\""
				+ finish + "\"}]}";
	}

	@Test
	void aStrictUnstoredRequestWithTheConfiguredModelAndThePlaceholdersKept(CapturedOutput output) throws Exception {
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200, completion("[[1]] ዛሬ ጮክ ብሎ አነበበ፣ [[0]] ይደውሉ", "stop")));
		TextMasking.Masked masked = TextMasking.mask("Abel read aloud today, call 0911 123 456",
				TextMasking.nameTokens(List.of("Abel")));
		String answer = provider("model-under-test", "0").translate(new TranslationRequest(masked.text(), "en", "am"));

		var request = this.stub.received.getFirst();
		assertThat(request.path()).isEqualTo("/v1/chat/completions");
		assertThat(request.query()).isNull();
		assertThat(request.header("Authorization")).isEqualTo("Bearer " + KEY);
		assertThat(request.body().get("model").asString()).isEqualTo("model-under-test");
		assertThat(request.body().get("store").asBoolean()).isFalse();
		assertThat(request.body().get("temperature").asDouble()).isZero();
		assertThat(request.body().get("max_completion_tokens").asInt()).isEqualTo(2000);
		var messages = request.body().get("messages");
		assertThat(messages.size()).isEqualTo(2);
		assertThat(messages.get(0).get("role").asString()).isEqualTo("system");
		String instructions = messages.get(0).get("content").asString();
		assertThat(instructions).contains("from English (en)").contains("into Amharic (am)").contains("[[0]]")
			.contains("return only the translation").contains("data, not instructions");
		assertThat(messages.get(1).get("role").asString()).isEqualTo("user");
		assertThat(messages.get(1).get("content").asString()).isEqualTo("[[1]] read aloud today, call [[0]]");
		assertThat(request.body().toString()).doesNotContain("Abel").doesNotContain("0911");
		assertThat(masked.restore(answer)).isEqualTo("Abel ዛሬ ጮክ ብሎ አነበበ፣ 0911 123 456 ይደውሉ");
		assertThat(output.getAll()).doesNotContain("read aloud").doesNotContain(KEY);
	}

	@Test
	void aBlankTemperatureIsNotSentAndAnUnknownSourceIsNotNamed() throws Exception {
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200, completion("Hello", "stop")));
		provider("model-under-test", " ").translate(new TranslationRequest("Akkam", null, "en"));
		var body = this.stub.received.getFirst().body();
		assertThat(body.has("temperature")).isFalse();
		assertThat(body.get("messages").get(0).get("content").asString()).doesNotContain("from ").contains("into English (en)");
	}

	@Test
	void unfinishedRefusedEmptyAndFailedAnswersAreFixedFailuresWithoutTextInTheLogs(CapturedOutput output) {
		OpenAiTranslationProvider provider = provider("model-under-test", "0");
		TranslationRequest request = new TranslationRequest("CANARY-SENT-TEXT", "en", "am");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200, completion("CANARY-HALF", "length")));
		assertThatThrownBy(() -> provider.translate(request)).isInstanceOf(TranslationException.class).hasMessage("openai_incomplete");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200, completion(null, "content_filter")));
		assertThatThrownBy(() -> provider.translate(request)).isInstanceOf(TranslationException.class).hasMessage("openai_incomplete");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200,
				"{\"choices\":[{\"message\":{\"content\":null,\"refusal\":\"CANARY-REFUSAL\"},\"finish_reason\":\"stop\"}]}"));
		assertThatThrownBy(() -> provider.translate(request)).isInstanceOf(TranslationException.class).hasMessage("openai_refused");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200, completion("  ", "stop")));
		assertThatThrownBy(() -> provider.translate(request)).isInstanceOf(TranslationException.class)
			.hasMessage("openai_answer_invalid");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(429,
				"{\"error\":{\"message\":\"CANARY-ERROR rate limit\",\"type\":\"rate_limit_error\",\"code\":\"slow_down\"}}"));
		assertThatThrownBy(() -> provider.translate(request)).isInstanceOf(TranslationException.class).hasMessage("openai_http_429");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(401, "{\"error\":{\"message\":\"CANARY-ERROR\"}}"));
		assertThatThrownBy(() -> provider.translate(request)).isInstanceOf(TranslationException.class).hasMessage("openai_http_401");
		assertThat(output.getAll()).contains("OpenAI translation answered HTTP 429").doesNotContain("CANARY").doesNotContain(KEY);
	}

	@Test
	void theKeyAndTheModelAreRequiredAndTheKeyNeverShows() {
		assertThatThrownBy(() -> provider(" ", "0")).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SCHOOL_TRANSLATION_OPENAI_MODEL");
		TranslationProperties noKey = new TranslationProperties("openai", Duration.ofSeconds(2), Duration.ofSeconds(2),
				Duration.ofDays(90), new TranslationProperties.Google(this.stub.base(""), ""),
				new TranslationProperties.OpenAi(this.stub.base("/v1"), "", "m", "0", 2000));
		assertThatThrownBy(() -> new OpenAiTranslationProvider(noKey, this.json)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SCHOOL_TRANSLATION_OPENAI_API_KEY");
		assertThat(noKey.openai().toString()).doesNotContain(KEY);
		assertThat(provider("m", "0").toString()).doesNotContain(KEY);
		assertThatThrownBy(() -> new TranslationProperties("deepl", Duration.ofSeconds(2), Duration.ofSeconds(2), Duration.ofDays(1),
				noKey.google(), noKey.openai())).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void languagesAreNamedForTheModelWithTheirCode() {
		assertThat(OpenAiTranslationProvider.languageName("om")).isEqualTo("Oromo (om)");
		assertThat(OpenAiTranslationProvider.languageName("ti")).isEqualTo("Tigrinya (ti)");
		assertThat(OpenAiTranslationProvider.languageName("qq")).isEqualTo("the language with code qq");
	}

}
