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

/** The Google Cloud Translation Basic (v2) adapter against a local stub of the API. */
@ExtendWith(OutputCaptureExtension.class)
class GoogleTranslationProviderTest {

	private static final String KEY = "AIzaStubKeyForTheTestsOnly0123456789";

	private final JsonMapper json = JsonMapper.builder().build();

	private StubTranslationServer stub;

	@BeforeEach
	void start() throws Exception {
		this.stub = new StubTranslationServer(GoogleTranslationProvider.PATH);
	}

	@AfterEach
	void stop() {
		this.stub.close();
	}

	private GoogleTranslationProvider provider() {
		TranslationProperties props = new TranslationProperties("google", Duration.ofSeconds(2), Duration.ofSeconds(2),
				Duration.ofDays(90), new TranslationProperties.Google(this.stub.base(""), KEY),
				new TranslationProperties.OpenAi(this.stub.base(""), "", "", "0", 4000));
		return new GoogleTranslationProvider(props, this.json);
	}

	@Test
	void sendsTheKeyInTheHeaderPlainTextAndTheLanguagesAndKeepsThePlaceholders(CapturedOutput output) throws Exception {
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200,
				"{\"data\":{\"translations\":[{\"translatedText\":\"[[0]] \\u12db\\u122c \\u12a0\\u1290\\u1260\\u1260 [[1]]\"}]}}"));
		TextMasking.Masked masked = TextMasking.mask("Abel read aloud today, call 0911 123 456",
				TextMasking.nameTokens(List.of("Abel")));
		var answer = provider().translateDetecting(new TranslationRequest(masked.text(), "en", "am"));

		assertThat(this.stub.received).hasSize(1);
		var request = this.stub.received.getFirst();
		assertThat(request.path()).isEqualTo("/language/translate/v2");
		// the key travels in the header, never in the URL
		assertThat(request.query()).isNull();
		assertThat(request.header("X-goog-api-key")).isEqualTo(KEY);
		assertThat(request.body().get("q").asString()).isEqualTo("[[1]] read aloud today, call [[0]]");
		assertThat(request.body().get("target").asString()).isEqualTo("am");
		assertThat(request.body().get("source").asString()).isEqualTo("en");
		assertThat(request.body().get("format").asString()).isEqualTo("text");
		assertThat(request.body().toString()).doesNotContain("Abel").doesNotContain("0911");
		// the placeholders come back and the originals are put in locally
		assertThat(masked.restore(answer.text())).startsWith("0911 123 456 ").endsWith(" Abel");
		assertThat(answer.detectedSourceLanguage()).isNull();
		assertThat(output.getAll()).doesNotContain("read aloud").doesNotContain(KEY);
	}

	@Test
	void withoutASourceTheDetectedLanguageIsReturned() throws Exception {
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200,
				"{\"data\":{\"translations\":[{\"translatedText\":\"Hello\",\"detectedSourceLanguage\":\"om\"}]}}"));
		var answer = provider().translateDetecting(new TranslationRequest("Akkam", null, "en"));
		assertThat(this.stub.received.getFirst().body().has("source")).isFalse();
		assertThat(answer.text()).isEqualTo("Hello");
		assertThat(answer.detectedSourceLanguage()).isEqualTo("om");
	}

	@Test
	void errorsAreTranslationExceptionsWithAFixedCodeAndNoBodyInTheLogs(CapturedOutput output) {
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(403,
				"{\"error\":{\"code\":403,\"message\":\"SECRET-ANSWER-TEXT key invalid\"}}"));
		assertThatThrownBy(() -> provider().translate(new TranslationRequest("CANARY-SENT-TEXT", "en", "am")))
			.isInstanceOf(TranslationException.class)
			.hasMessage("google_http_403");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(200, "{\"data\":{}}"));
		assertThatThrownBy(() -> provider().translate(new TranslationRequest("CANARY-SENT-TEXT", "en", "am")))
			.isInstanceOf(TranslationException.class)
			.hasMessage("google_answer_invalid");
		this.stub.handler.set((body) -> new StubTranslationServer.Answer(500, "not json"));
		assertThatThrownBy(() -> provider().translate(new TranslationRequest("CANARY-SENT-TEXT", "en", "am")))
			.isInstanceOf(TranslationException.class)
			.hasMessage("google_http_500");
		assertThat(output.getAll()).contains("Google translation answered HTTP 403")
			.doesNotContain("CANARY-SENT-TEXT")
			.doesNotContain("SECRET-ANSWER-TEXT")
			.doesNotContain(KEY);
	}

	@Test
	void anUnreachableProviderIsAFixedFailure() {
		GoogleTranslationProvider provider = provider();
		this.stub.close();
		assertThatThrownBy(() -> provider.translate(new TranslationRequest("Hello", "en", "am")))
			.isInstanceOf(TranslationException.class)
			.hasMessage("google_unreachable");
	}

	@Test
	void aMissingKeyRefusesToStartAndTheKeyNeverShows() {
		TranslationProperties props = new TranslationProperties("google", Duration.ofSeconds(2), Duration.ofSeconds(2),
				Duration.ofDays(90), new TranslationProperties.Google(this.stub.base(""), " "),
				new TranslationProperties.OpenAi(this.stub.base(""), "", "", "0", 4000));
		assertThatThrownBy(() -> new GoogleTranslationProvider(props, this.json)).isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SCHOOL_TRANSLATION_GOOGLE_API_KEY");
		assertThat(new TranslationProperties.Google(this.stub.base(""), KEY).toString()).doesNotContain(KEY);
		assertThat(provider().toString()).doesNotContain(KEY);
	}

}
