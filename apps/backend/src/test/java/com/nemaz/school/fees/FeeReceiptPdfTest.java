package com.nemaz.school.fees;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.imageio.ImageIO;

import com.nemaz.school.IntegrationTest;
import com.nemaz.school.reportcards.infrastructure.QrReader;
import com.nemaz.school.support.ClientAddress;
import com.nemaz.school.support.Persona;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The PDF of a receipt and its public check (M31b): the figures of the stored receipt, in the language asked for, for exactly the
 * receipt's readers; a voided one clearly marked; the QR code answering the minimum, with the token stored only as a keyed hash.
 */
@IntegrationTest
class FeeReceiptPdfTest extends FeePaymentsTestSupport {

	private static final Pattern LINK = Pattern.compile("^http://localhost:3100/(en|am)/verify/([A-Za-z0-9_-]{22})$");

	private record Receipt(Px p, UUID student, UUID invoice, UUID manual, UUID id, String number) {
	}

	private Receipt cashReceipt(String label, long invoiceTotal, long paid) throws Exception {
		Px p = payments(label);
		UUID student = student(p.fx(), "Abel");
		UUID invoice = invoice(p, student, invoiceTotal);
		UUID manual = id(record(p, p.bursar(), student, invoice, paid, true, 201));
		UUID receipt = UUID.fromString(verify(p, p.manager(), manual, 200).get("receiptId").asString());
		String number = this.jdbc.queryForObject("select receipt_no from receipts where id = ?", String.class, receipt);
		return new Receipt(p, student, invoice, manual, receipt, number);
	}

	private MockHttpServletResponse fetch(String path, Persona as) throws Exception {
		var request = MockMvcRequestBuilders.get(path);
		if (as != null) {
			request = request.with(as.bearer());
		}
		return this.mvc.perform(request).andReturn().getResponse();
	}

	private byte[] staffPdf(Receipt r, String language) throws Exception {
		MockHttpServletResponse response = fetch(r.p().api() + "/receipts/" + r.id() + "/pdf?language=" + language, r.p().bursar());
		assertThat(response.getStatus()).isEqualTo(200);
		return response.getContentAsByteArray();
	}

	private static String textOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			return stripper.getText(document);
		}
	}

	private static BufferedImage imageOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			return new PDFRenderer(document).renderImageWithDPI(0, 150, ImageType.RGB);
		}
	}

	private static String tokenOf(byte[] pdf) throws IOException {
		String link = QrReader.decode(imageOf(pdf));
		assertThat(link).as("QR link").isNotNull();
		Matcher matcher = LINK.matcher(link);
		assertThat(matcher.matches()).as(link).isTrue();
		return matcher.group(2);
	}

	/** Set -Dreceipt.pdf.dir=... to look at the pages. */
	private static void keep(byte[] pdf, String name) throws IOException {
		String directory = System.getProperty("receipt.pdf.dir");
		if (directory != null) {
			ImageIO.write(imageOf(pdf), "png", Path.of(directory, name + ".png").toFile());
			Files.write(Path.of(directory, name + ".pdf"), pdf);
		}
	}

	private MockHttpServletResponse check(String token) throws Exception {
		return this.mvc
			.perform(MockMvcRequestBuilders.post("/api/v1/documents/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"token\":\"" + token + "\"}")
				.with(ClientAddress.from(ClientAddress.random())))
			.andReturn()
			.getResponse();
	}

	@Test
	void thePdfHoldsTheStoredReceiptAndItsCodeAnswersTheMinimum() throws Exception {
		Receipt r = cashReceipt("receipt-pdf", 100_000, 123_450);
		String school = this.jdbc.queryForObject("select name from schools where id = ?", String.class, r.p().schoolId());
		String student = this.jdbc.queryForObject("select display_name from users where id = ?", String.class, r.student());
		String invoiceNumber = this.jdbc.queryForObject("select invoice_number from invoices where id = ?", String.class, r.invoice());
		assertThat(this.jdbc.queryForObject("select verification_hash from receipts where id = ?", String.class, r.id())).isNull();

		MockHttpServletResponse response = fetch(r.p().api() + "/receipts/" + r.id() + "/pdf?language=en", r.p().bursar());
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(response.getContentType()).isEqualTo("application/pdf");
		assertThat(response.getHeader("Cache-Control")).contains("no-store");
		assertThat(response.getHeader("Content-Disposition")).contains("attachment").contains("receipt-" + r.number() + ".pdf");
		byte[] pdf = response.getContentAsByteArray();
		keep(pdf, "receipt-en");
		String text = textOf(pdf);
		assertThat(text).contains(school, r.number(), student, "Cash", "Invoice " + invoiceNumber, "1,000.00", "234.50",
				"1,234.50 " + r.p().currency(), "Scan to check this receipt")
			.doesNotContain("VOIDED");

		String token = tokenOf(pdf);
		String hash = this.jdbc.queryForObject("select verification_hash from receipts where id = ?", String.class, r.id());
		assertThat(hash).hasSize(64);
		assertThat(this.jdbc.queryForObject("select r::text from receipts r where id = ?", String.class, r.id())).doesNotContain(token);

		// printed again, also in another language: the same code and the same stored hash
		byte[] amharic = staffPdf(r, "am");
		keep(amharic, "receipt-am");
		assertThat(tokenOf(amharic)).isEqualTo(token);
		assertThat(textOf(amharic)).contains("ደረሰኝ", "ጥሬ ገንዘብ", r.number(), "1,234.50");
		assertThat(this.jdbc.queryForObject("select verification_hash from receipts where id = ?", String.class, r.id())).isEqualTo(hash);

		MockHttpServletResponse answered = check(token);
		assertThat(answered.getStatus()).isEqualTo(200);
		assertThat(answered.getHeader("Cache-Control")).contains("no-store");
		JsonNode answer = this.json.readTree(answered.getContentAsString());
		assertThat(this.json.convertValue(answer, Map.class).keySet()).containsExactlyInAnyOrder("status", "documentType", "schoolName",
				"issuedOn", "receiptNumber", "amountMinor", "currencyCode");
		assertThat(answer.get("status").asString()).isEqualTo("VALID");
		assertThat(answer.get("documentType").asString()).isEqualTo("RECEIPT");
		assertThat(answer.get("schoolName").asString()).isEqualTo(school);
		assertThat(answer.get("receiptNumber").asString()).isEqualTo(r.number());
		assertThat(answer.get("amountMinor").asLong()).isEqualTo(123_450L);
		assertThat(answer.get("currencyCode").asString()).isEqualTo(r.p().currency());
		assertThat(answered.getContentAsString()).doesNotContain("Abel").doesNotContain(r.student().toString())
			.doesNotContain(r.id().toString()).doesNotContain("CASH").doesNotContain(invoiceNumber);

		// no audit row carries the token, the hash or a figure
		List<String> audit = this.jdbc.queryForList("select coalesce(metadata::text, '') from audit_logs where action = 'fees.receipt.print' "
				+ "and target_id = ?", String.class, r.id());
		assertThat(audit).hasSize(2).allSatisfy((metadata) -> assertThat(metadata).doesNotContain(token).doesNotContain(hash)
			.doesNotContain("123450"));

		// the paper stays checkable when the school stops using fees; the PDF is then no longer served
		setFeature(r.p().schoolId(), false);
		assertThat(this.json.readTree(check(token).getContentAsString()).get("status").asString()).isEqualTo("VALID");
		assertThat(fetch(r.p().api() + "/receipts/" + r.id() + "/pdf", r.p().bursar()).getStatus()).isEqualTo(403);
	}

	@Test
	void aVoidedReceiptIsMarkedAcrossThePageAndAnswersVoided() throws Exception {
		Receipt r = cashReceipt("receipt-void", 50_000, 50_000);
		String token = tokenOf(staffPdf(r, "en"));
		voidIt(r.p(), r.p().manager(), r.manual(), "BOUNCED", 200);

		byte[] pdf = staffPdf(r, "en");
		keep(pdf, "receipt-voided");
		// the sentence wraps over two lines
		assertThat(textOf(pdf).replaceAll("\\s+", " ")).contains("VOIDED", "It is not proof of payment.", r.number(), "500.00")
			// one document for everybody: never why, never who
			.doesNotContainIgnoringCase("bounced");
		assertThat(tokenOf(pdf)).isEqualTo(token);
		JsonNode answer = this.json.readTree(check(token).getContentAsString());
		assertThat(answer.get("status").asString()).isEqualTo("VOIDED");
		assertThat(answer.get("amountMinor").asLong()).isEqualTo(50_000L);
		assertThat(answer.has("voidedOn")).isFalse();

		// voided before it was ever printed: the first print can still store the code
		UUID second = id(record(r.p(), r.p().bursar(), r.student(), r.invoice(), 1_000, true, 201));
		UUID never = UUID.fromString(verify(r.p(), r.p().manager(), second, 200).get("receiptId").asString());
		voidIt(r.p(), r.p().manager(), second, "ERROR", 200);
		MockHttpServletResponse first = fetch(r.p().api() + "/receipts/" + never + "/pdf", r.p().bursar());
		assertThat(first.getStatus()).isEqualTo(200);
		assertThat(this.json.readTree(check(tokenOf(first.getContentAsByteArray())).getContentAsString()).get("status").asString())
			.isEqualTo("VOIDED");
	}

	@Test
	void onlyTheReceiptsOwnReadersGetThePdf() throws Exception {
		Receipt r = cashReceipt("receipt-readers", 20_000, 20_000);
		Persona mother = guardian(r.student(), "receipt-readers-mother");
		Persona stranger = guardian(student(r.p().fx(), "Beza"), "receipt-readers-stranger");
		String mine = "/api/v1/me/fees/receipts/" + r.id() + "/pdf";

		MockHttpServletResponse own = fetch(mine, mother);
		assertThat(own.getStatus()).isEqualTo(200);
		assertThat(textOf(own.getContentAsByteArray())).contains(r.number(), "200.00");
		assertThat(fetch(mine, stranger).getStatus()).isEqualTo(404);
		assertThat(fetch(mine, r.p().bursar()).getStatus()).isEqualTo(404);
		assertThat(fetch(mine, null).getStatus()).isEqualTo(401);
		assertThat(fetch("/api/v1/me/fees/receipts/" + UUID.randomUUID() + "/pdf", mother).getStatus()).isEqualTo(404);
		assertThat(fetch(r.p().api() + "/receipts/" + r.id() + "/pdf", mother).getStatus()).isEqualTo(404);
		// another school's manager does not find it, also not through their own school's address
		Px other = payments("receipt-readers-other");
		assertThat(fetch(r.p().api() + "/receipts/" + r.id() + "/pdf", other.manager()).getStatus()).isEqualTo(404);
		assertThat(fetch(other.api() + "/receipts/" + r.id() + "/pdf", other.manager()).getStatus()).isEqualTo(404);

		// a custody restriction takes the PDF away at once
		this.jdbc.update("update student_guardians set custody_restricted = true where student_id = ? and guardian_id = ?", r.student(),
				mother.userId());
		assertThat(fetch(mine, mother).getStatus()).isEqualTo(404);
	}

}
