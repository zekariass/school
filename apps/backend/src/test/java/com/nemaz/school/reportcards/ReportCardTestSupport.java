package com.nemaz.school.reportcards;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nemaz.school.grading.PublishedSchoolSupport;
import com.nemaz.school.media.MediaService;
import com.nemaz.school.reportcards.infrastructure.QrReader;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import com.nemaz.school.tenancy.SettingScope;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The grading test school with report cards switched on. Class 1A has Abel (a1) and Bethlehem (a2); term 1 gives Abel Maths 70 and
 * English 80 (total 150, average 75, rank 2 of 2) and Bethlehem 90 and 84 (rank 1).
 */
abstract class ReportCardTestSupport extends PublishedSchoolSupport {

	@Autowired
	protected MediaService media;

	private static final Pattern TOKEN = Pattern.compile("^http://localhost:3100/[a-z]{2}/verify/([A-Za-z0-9_-]{22})$");

	protected record Rc(G g, Persona signer) {
	}

	protected Rc school(String label) throws Exception {
		G g = g(label);
		this.configuration.setFeatureOverride("reportcards", SettingScope.school(g.schoolId()), true, null,
				this.personas.platformAdmin().userId());
		return new Rc(g, this.personas.schoolAdmin(g.schoolId(), label + "-director"));
	}

	protected Rc schoolWithTerm1(String label) throws Exception {
		Rc rc = school(label);
		term1(rc.g());
		return rc;
	}

	protected void term1(G g) throws Exception {
		publishTerm(g, g.period1(), Map.of(g.a1(), 70, g.a2(), 90), Map.of(g.a1(), 80, g.a2(), 84));
	}

	protected void term2(G g) throws Exception {
		publishTerm(g, g.period2(), Map.of(g.a1(), 61, g.a2(), 95), Map.of(g.a1(), 62, g.a2(), 99));
	}

	protected String reportCards(G g) {
		return classUrl(g, g.class1A()) + "/report-cards";
	}

	protected String documents(G g) {
		return schoolUrl(g) + "/documents";
	}

	protected JsonNode issueCards(G g, Persona by, boolean replace) throws Exception {
		return call(HttpMethod.POST, reportCards(g), by, map("academicPeriodId", g.period1(), "replace", replace), 200);
	}

	protected static JsonNode itemOf(JsonNode result, UUID student) {
		for (JsonNode item : result.get("items")) {
			if (student.toString().equals(item.get("studentId").asString())) {
				return item;
			}
		}
		throw new AssertionError("no item for " + student);
	}

	protected UUID cardOf(JsonNode result, UUID student) {
		return UUID.fromString(itemOf(result, student).get("documentId").asString());
	}

	protected JsonNode document(G g, UUID id) throws Exception {
		return get(documents(g) + "/" + id, g.admin());
	}

	protected UUID prepareTranscript(G g, UUID student, Persona by, Object... extra) throws Exception {
		Map<String, Object> body = map("purpose", "STUDENT_COPY");
		for (int i = 0; i < extra.length; i += 2) {
			body.put((String) extra[i], extra[i + 1]);
		}
		return id(call(HttpMethod.POST, schoolUrl(g) + "/students/" + student + "/transcripts", by, body, 201));
	}

	protected JsonNode sign(G g, UUID document, Persona by, int status) throws Exception {
		return call(HttpMethod.POST, documents(g) + "/" + document + "/sign", by, null, status);
	}

	/** The stored PDF of an issued document, read from object storage. */
	protected byte[] pdf(UUID documentId) throws IOException {
		UUID mediaId = this.jdbc.queryForObject("select media_id from school_documents where id = ?", UUID.class, documentId);
		try (var content = this.media.content(mediaId).orElseThrow().stream()) {
			return content.readAllBytes();
		}
	}

	protected static String textOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			return stripper.getText(document);
		}
	}

	/**
	 * The resolutions the first page is rasterised at to read its QR code. The code is drawn 72 points wide and the verification link has
	 * a fixed length, so it is a version-4 code of 33 modules: at a multiple of 33 dots per inch every module is a whole number of pixels
	 * (198 dpi: 6, 165: 5, 264: 8). At the old 150 dpi a module was 4.5 pixels, and about one random token in a thousand then fell on a
	 * sampling grid that ZXing read with a checksum error (the flake of this test). Whole-pixel modules read every token; the other two are
	 * only a second look should the page ever be drawn at another size.
	 */
	private static final int[] QR_DPIS = { 198, 165, 264 };

	/** The verification token in the QR code of the first page. */
	protected static String tokenOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFRenderer renderer = new PDFRenderer(document);
			String link = null;
			IllegalStateException unreadable = null;
			for (int dpi : QR_DPIS) {
				try {
					link = QrReader.decode(renderer.renderImageWithDPI(0, dpi, ImageType.RGB));
				}
				catch (IllegalStateException ex) {
					// a code was found but not read at this resolution: look at the page again at the next one
					unreadable = ex;
					continue;
				}
				if (link != null) {
					break;
				}
			}
			if (link == null && unreadable != null) {
				throw unreadable;
			}
			assertThat(link).as("QR link").isNotNull();
			Matcher matcher = TOKEN.matcher(link);
			assertThat(matcher.matches()).as(link).isTrue();
			return matcher.group(1);
		}
	}

	/** The public check, without any sign-in, from a client address of its own. */
	protected JsonNode verify(String token) throws Exception {
		var response = this.mvc
			.perform(MockMvcRequestBuilders.post("/api/v1/documents/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(this.json.writeValueAsString(map("token", token)))
				.with(ClientAddress.fromRandom()))
			.andReturn()
			.getResponse();
		assertThat(response.getStatus()).as(response.getContentAsString()).isEqualTo(200);
		return this.json.readTree(response.getContentAsString());
	}

	protected int mediaStatus(UUID mediaId, Persona as) throws Exception {
		return statusOf(HttpMethod.GET, "/api/v1/media/" + mediaId + "/url", as, null);
	}

	protected static List<String> fields(JsonNode node) {
		return List.copyOf(node.propertyNames());
	}

}
