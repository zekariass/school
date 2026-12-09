package com.nemaz.school.fees.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.nemaz.school.common.pdf.DocumentFonts;
import com.nemaz.school.common.pdf.PdfCanvas;
import com.nemaz.school.common.pdf.PdfCanvas.Align;
import com.nemaz.school.common.pdf.PdfCanvas.Fitted;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Lays one receipt out on A5 pages with the engine of printed documents ({@code common.pdf}: PDFBox, the embedded Ethiopic font).
 * Every value arrives already formatted in {@link Receipt}; nothing is computed here. A voided receipt carries a large mark across
 * every page and a boxed sentence above its lines. Labels are {@code fee.receipt.pdf.*} in the receipt's language.
 */
@Component
public class ReceiptRenderer {

	private static final float WIDTH = PDRectangle.A5.getWidth();

	private static final float HEIGHT = PDRectangle.A5.getHeight();

	private static final float MARGIN = 28;

	private static final float CONTENT = WIDTH - 2 * MARGIN;

	/** The bottom of every page: signature and seal places, the verification code and the page number. */
	private static final float FOOTER = 132;

	private static final float BOTTOM = HEIGHT - MARGIN - FOOTER;

	private static final float QR_SIZE = 82;

	private static final float AMOUNT_WIDTH = 96;

	/** A line of the receipt: what it paid and the formatted amount. */
	public record Line(String description, String amount) {
	}

	/**
	 * Everything printed, as text. {@code credit} is null when none was kept; {@code voidNotice} is null for a valid receipt.
	 * {@code toString} gives nothing away: it holds a child's name and amounts.
	 */
	public record Receipt(String language, String schoolName, String address, String phone, String poBox, String number, String date,
			String studentName, String method, String currencyCode, List<Line> lines, String allocated, String credit, String total,
			String voidNotice, String verifyUrl) {

		@Override
		public String toString() {
			return "Receipt[redacted]";
		}

	}

	private final DocumentFonts fonts;

	private final MessageSource messages;

	ReceiptRenderer(DocumentFonts fonts, MessageSource messages) {
		this.fonts = fonts;
		this.messages = messages;
	}

	/** The label {@code fee.receipt.pdf.<key>} in the language. */
	public String text(String language, String key, Object... args) {
		return DocumentFonts.normalize(this.messages.getMessage("fee.receipt.pdf." + key, (args.length == 0) ? null : args,
				Locale.forLanguageTag(language)));
	}

	public byte[] render(Receipt receipt) {
		try (PDDocument document = new PDDocument()) {
			new Job(document, receipt).run();
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private final class Job {

		private final PDDocument document;

		private final Receipt r;

		private final PDFont regular;

		private final PDFont bold;

		private final List<PDPage> pages = new ArrayList<>();

		private PDPageContentStream stream;

		private PdfCanvas canvas;

		private float y;

		Job(PDDocument document, Receipt receipt) throws IOException {
			this.document = document;
			this.r = receipt;
			this.regular = PDType0Font.load(document, new ByteArrayInputStream(ReceiptRenderer.this.fonts.regular()), true);
			this.bold = PDType0Font.load(document, new ByteArrayInputStream(ReceiptRenderer.this.fonts.bold()), true);
		}

		private String label(String key, Object... args) {
			return text(this.r.language(), key, args);
		}

		void run() throws IOException {
			this.document.getDocumentInformation().setTitle(label("title") + " " + this.r.number());
			newPage();
			facts();
			voidNotice();
			table();
			this.stream.close();
			footers();
		}

		private void newPage() throws IOException {
			if (this.stream != null) {
				this.stream.close();
			}
			PDPage page = new PDPage(PDRectangle.A5);
			this.document.addPage(page);
			this.pages.add(page);
			this.stream = new PDPageContentStream(this.document, page);
			this.canvas = new PdfCanvas(this.stream, HEIGHT, false, this.regular, this.bold);
			if (this.r.voidNotice() != null) {
				this.canvas.watermark(label("void_mark"), CONTENT);
			}
			header();
		}

		private void header() throws IOException {
			this.y = MARGIN;
			centred(this.bold, 13, this.r.schoolName());
			centred(this.regular, 8.5f, this.r.address());
			List<String> contact = new ArrayList<>();
			if (this.r.phone() != null) {
				contact.add(label("phone") + " " + this.r.phone());
			}
			if (this.r.poBox() != null) {
				contact.add(label("po_box") + " " + this.r.poBox());
			}
			centred(this.regular, 8.5f, contact.isEmpty() ? null : String.join("   ", contact));
			this.y += 4;
			this.canvas.line(MARGIN, this.y, WIDTH - MARGIN, this.y, 0.9f);
			this.y += 18;
			this.canvas.value(MARGIN, this.y, this.bold, 14, Align.LEFT, label("title"));
			this.canvas.value(WIDTH - MARGIN, this.y, this.bold, 11, Align.RIGHT, this.r.number());
			this.y += 10;
		}

		private void centred(PDFont font, float size, String text) throws IOException {
			for (String line : PdfCanvas.wrap(font, size, text, CONTENT)) {
				this.canvas.value(WIDTH / 2f, this.y + size, font, size, Align.CENTER, line);
				this.y += size * PdfCanvas.LEADING;
			}
		}

		private void facts() throws IOException {
			fact(label("number"), this.r.number());
			fact(label("date"), this.r.date());
			fact(label("student"), this.r.studentName());
			fact(label("method"), this.r.method());
			this.y += 6;
		}

		private void fact(String name, String value) throws IOException {
			float labelWidth = 104;
			Fitted label = PdfCanvas.fit(this.regular, 9, 7, name, labelWidth - 6);
			Fitted fitted = PdfCanvas.fit(this.bold, 10, 8, value, CONTENT - labelWidth);
			float height = Math.max(16, Math.max(label.height(), fitted.height()) + 2);
			this.canvas.cell(label, this.regular, MARGIN - 3, this.y, labelWidth, height, Align.LEFT, false);
			this.canvas.cell(fitted, this.bold, MARGIN + labelWidth - 3, this.y, CONTENT - labelWidth + 6, height, Align.LEFT, false);
			this.canvas.dotted(MARGIN + labelWidth, this.y + height - 1, WIDTH - MARGIN);
			this.y += height;
		}

		private void voidNotice() throws IOException {
			if (this.r.voidNotice() == null) {
				return;
			}
			Fitted mark = PdfCanvas.fit(this.bold, 18, 12, label("void_mark"), CONTENT - 16);
			List<String> sentence = PdfCanvas.wrap(this.bold, 9.5f, this.r.voidNotice(), CONTENT - 16);
			float height = mark.height() + sentence.size() * 13 + 12;
			this.canvas.box(MARGIN, this.y, CONTENT, height, 2.4f);
			this.canvas.cell(mark, this.bold, MARGIN, this.y + 5, CONTENT, mark.height(), Align.CENTER, false);
			float at = this.y + 5 + mark.height() + 10;
			for (String line : sentence) {
				this.canvas.value(WIDTH / 2f, at, this.bold, 9.5f, Align.CENTER, line);
				at += 13;
			}
			this.y += height + 8;
		}

		private void table() throws IOException {
			tableHeader();
			for (Line line : this.r.lines()) {
				row(this.regular, 9.5f, line.description(), line.amount(), 0.4f);
			}
			ensure(70);
			row(this.regular, 9.5f, label("allocated"), this.r.allocated(), 0.4f);
			if (this.r.credit() != null) {
				row(this.regular, 9.5f, label("credit"), this.r.credit(), 0.4f);
			}
			row(this.bold, 11.5f, label("total"), this.r.total() + " " + this.r.currencyCode(), 1.2f);
		}

		private void tableHeader() throws IOException {
			this.canvas.line(MARGIN, this.y, WIDTH - MARGIN, this.y, 0.9f);
			row(this.bold, 9, label("description"), label("amount", this.r.currencyCode()), 0.9f);
		}

		private void ensure(float height) throws IOException {
			if (this.y + height > BOTTOM) {
				newPage();
				this.y += 8;
				tableHeader();
			}
		}

		private void row(PDFont font, float size, String description, String amount, float rule) throws IOException {
			Fitted left = PdfCanvas.fit(font, size, 8, description, CONTENT - AMOUNT_WIDTH);
			Fitted right = PdfCanvas.fit(font, size, 7, amount, AMOUNT_WIDTH - 4);
			float height = Math.max(17, Math.max(left.height(), right.height()) + 4);
			ensure(height);
			this.canvas.cell(left, font, MARGIN - 3, this.y, CONTENT - AMOUNT_WIDTH, height, Align.LEFT, false);
			this.canvas.cell(right, font, WIDTH - MARGIN - AMOUNT_WIDTH + 3, this.y, AMOUNT_WIDTH, height, Align.RIGHT, false);
			this.y += height;
			this.canvas.line(MARGIN, this.y, WIDTH - MARGIN, this.y, rule);
		}

		private void footers() throws IOException {
			for (int i = 0; i < this.pages.size(); i++) {
				try (PDPageContentStream footer = new PDPageContentStream(this.document, this.pages.get(i),
						PDPageContentStream.AppendMode.APPEND, true, true)) {
					PdfCanvas canvas = new PdfCanvas(footer, HEIGHT, false, this.regular, this.bold);
					float top = HEIGHT - MARGIN - FOOTER + 10;
					float qrLeft = WIDTH - MARGIN - QR_SIZE;
					// empty places for the cashier of a printed copy
					float lineEnd = qrLeft - 18;
					canvas.value(MARGIN, top + 18, this.regular, 8.5f, Align.LEFT, label("received_by"));
					canvas.dotted(MARGIN, top + 38, lineEnd);
					canvas.value(MARGIN, top + 56, this.regular, 8.5f, Align.LEFT, label("signature"));
					canvas.dotted(MARGIN, top + 76, lineEnd);
					canvas.qr(this.r.verifyUrl(), qrLeft, top, QR_SIZE);
					float at = top + QR_SIZE + 10;
					for (String line : PdfCanvas.wrap(this.regular, 7, label("scan"), QR_SIZE + 24)) {
						canvas.value(WIDTH - MARGIN, at, this.regular, 7, Align.RIGHT, line);
						at += 9;
					}
					canvas.value(MARGIN, HEIGHT - MARGIN, this.regular, 7.5f, Align.LEFT,
							label("page", Integer.toString(i + 1), Integer.toString(this.pages.size())));
				}
			}
		}

	}

}
