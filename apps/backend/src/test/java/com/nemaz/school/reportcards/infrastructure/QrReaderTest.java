package com.nemaz.school.reportcards.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.security.SecureRandom;

import com.nemaz.school.common.pdf.PdfCanvas;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.junit.jupiter.api.Test;

/**
 * The flake of {@code TranscriptApiTest} (docs/as-built/MK-small-gaps.md): the verification link carries a random token, the page is
 * rasterised with anti-aliasing and the code is 33 modules in 72 points, so at 150 dpi a module was 4.5 pixels and about one token in a
 * thousand was found by the detector but read with a checksum error. At 198 dpi (a multiple of 33: six whole pixels per module) every
 * token reads. The page is drawn exactly as the renderer draws its footer (the code at the bottom right with its words under it).
 */
class QrReaderTest {

	private static final String ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";

	private static final SecureRandom RANDOM = new SecureRandom();

	private static String link() {
		StringBuilder token = new StringBuilder();
		for (int i = 0; i < 22; i++) {
			token.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
		}
		return "http://localhost:3100/en/verify/" + token;
	}

	private static byte[] page(String link) throws Exception {
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage(PDRectangle.A4);
			document.addPage(page);
			PDType1Font font = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
			try (PDPageContentStream stream = new PDPageContentStream(document, page)) {
				PdfCanvas canvas = new PdfCanvas(stream, PDRectangle.A4.getHeight(), false, font, font);
				float base = PDRectangle.A4.getHeight() - 36;
				canvas.qr(link, PDRectangle.A4.getWidth() - 36 - 72, base - 72 - 10, 72);
				canvas.value(PDRectangle.A4.getWidth() - 36, base, font, 7, PdfCanvas.Align.RIGHT, "Scan to check this document");
			}
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		}
	}

	private static BufferedImage render(byte[] pdf, int dpi) throws Exception {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			return new PDFRenderer(document).renderImageWithDPI(0, dpi, ImageType.RGB);
		}
	}

	@Test
	void everyRandomTokenReadsWhenAModuleIsAWholeNumberOfPixels() throws Exception {
		for (int i = 0; i < 300; i++) {
			String link = link();
			assertThat(QrReader.decode(render(page(link), 198))).as(link).isEqualTo(link);
		}
	}

	@Test
	void aPageWithoutACodeReadsAsNoneAndWhatIsReadIsTheLinkItself() throws Exception {
		try (PDDocument document = new PDDocument()) {
			document.addPage(new PDPage(PDRectangle.A4));
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			assertThat(QrReader.decode(render(out.toByteArray(), 150))).isNull();
		}
		String link = link();
		assertThat(QrReader.decode(render(page(link), 198))).isEqualTo(link).isNotEqualTo(link + "x");
	}

}
