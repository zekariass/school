package com.nemaz.school.lessonplans.infrastructure;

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
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Lays a lesson plan out on A4 pages with the engine of printed documents ({@code common.pdf}: PDFBox, the embedded Ethiopic
 * font), in the order of its template: a header (school, kind of plan, title, who, what, when), the format's sample notice when
 * the format is a sample, then every section of the template under its heading, then the linked library resources. Every value
 * arrives already formatted in {@link Plan}; nothing is looked up or computed here but the activity total. Labels are
 * {@code lessonplan.pdf.*} in the requested language.
 */
@Component
public class LessonPlanRenderer {

	private static final float WIDTH = PDRectangle.A4.getWidth();

	private static final float HEIGHT = PDRectangle.A4.getHeight();

	private static final float MARGIN = 42;

	private static final float CONTENT = WIDTH - 2 * MARGIN;

	/** The bottom of every page belongs to the format line (up to three lines) and the page number. */
	private static final float BOTTOM = HEIGHT - MARGIN - 34;

	private static final float BODY = 10;

	private static final float LEADING = PdfCanvas.LEADING;

	private static final float LABEL_WIDTH = 96;

	/** One fact of the header, such as the class. */
	public record Fact(String label, String value) {
	}

	/** One row of an ACTIVITIES section. */
	public record Activity(String description, int minutes) {
	}

	/**
	 * One section of the template, in its order. Exactly one of {@code text} (TEXT and LONG_TEXT; blank when nothing was written)
	 * and {@code activities} (ACTIVITIES; empty when nothing was written) says what it holds.
	 */
	public record Section(String heading, String text, List<Activity> activities) {
	}

	/**
	 * Everything printed, as text. {@code sampleNotice} is null for a real format; {@code toString} gives nothing away: it holds the
	 * author's work.
	 */
	public record Plan(String language, String level, String schoolName, String heading, String title, String formatLine,
			String sampleNotice, List<Fact> facts, List<Section> sections, List<String> resources) {

		@Override
		public String toString() {
			return "Plan[redacted]";
		}

	}

	private final DocumentFonts fonts;

	private final MessageSource messages;

	LessonPlanRenderer(DocumentFonts fonts, MessageSource messages) {
		this.fonts = fonts;
		this.messages = messages;
	}

	/** The label {@code lessonplan.pdf.<key>} in the language. */
	public String text(String language, String key, Object... args) {
		return DocumentFonts.normalize(this.messages.getMessage("lessonplan.pdf." + key, (args.length == 0) ? null : args,
				Locale.forLanguageTag(language)));
	}

	public byte[] render(Plan plan) {
		try (PDDocument document = new PDDocument()) {
			new Job(document, plan).run();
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

		private final Plan p;

		private final PDFont regular;

		private final PDFont bold;

		private final List<PDPage> pages = new ArrayList<>();

		private PDPageContentStream stream;

		private PdfCanvas canvas;

		private float y;

		Job(PDDocument document, Plan plan) throws IOException {
			this.document = document;
			this.p = plan;
			this.regular = PDType0Font.load(document, new ByteArrayInputStream(LessonPlanRenderer.this.fonts.regular()), true);
			this.bold = PDType0Font.load(document, new ByteArrayInputStream(LessonPlanRenderer.this.fonts.bold()), true);
		}

		private String label(String key, Object... args) {
			return text(this.p.language(), key, args);
		}

		void run() throws IOException {
			this.document.getDocumentInformation().setTitle(this.p.heading());
			newPage();
			header();
			facts();
			for (Section section : this.p.sections()) {
				section(section);
			}
			resources();
			if (this.stream != null) {
				this.stream.close();
			}
			footers();
		}

		// --- pages ------------------------------------------------------------------------------------------

		private void newPage() throws IOException {
			if (this.stream != null) {
				this.stream.close();
			}
			PDPage page = new PDPage(PDRectangle.A4);
			this.document.addPage(page);
			this.pages.add(page);
			this.stream = new PDPageContentStream(this.document, page);
			this.canvas = new PdfCanvas(this.stream, HEIGHT, false, this.regular, this.bold);
			this.y = MARGIN;
			if (this.pages.size() > 1) {
				// a running head on the following pages: school and kind of plan, on one line
				this.canvas.value(MARGIN, this.y + 8, this.regular, 8, Align.LEFT, this.p.schoolName());
				this.canvas.value(WIDTH - MARGIN, this.y + 8, this.regular, 8, Align.RIGHT, this.p.heading());
				this.canvas.line(MARGIN, this.y + 14, WIDTH - MARGIN, this.y + 14, 0.5f);
				this.y += 26;
			}
		}

		/** Starts a new page unless {@code height} still fits. */
		private void room(float height) throws IOException {
			if (this.y + height > BOTTOM) {
				newPage();
			}
		}

		// --- header -----------------------------------------------------------------------------------------

		private void header() throws IOException {
			float centre = WIDTH / 2f;
			this.y += 8;
			for (String line : PdfCanvas.wrap(this.bold, 13, this.p.schoolName(), CONTENT)) {
				this.canvas.value(centre, this.y + 10, this.bold, 13, Align.CENTER, line);
				this.y += 13 * LEADING;
			}
			this.y += 4;
			this.canvas.value(centre, this.y + 10, this.bold, 11, Align.CENTER, this.p.heading());
			this.y += 11 * LEADING + 6;
			if (this.p.sampleNotice() != null) {
				// a boxed sentence: the format is a sample and must never pass for an official one
				List<String> lines = PdfCanvas.wrap(this.bold, 9, this.p.sampleNotice(), CONTENT - 16);
				float height = lines.size() * 9 * LEADING + 10;
				this.canvas.dashedBox(MARGIN, this.y, CONTENT, height);
				float at = this.y + 6 + 9 * PdfCanvas.ASCENT;
				for (String line : lines) {
					this.canvas.value(centre, at, this.bold, 9, Align.CENTER, line);
					at += 9 * LEADING;
				}
				this.y += height + 8;
			}
			for (String line : PdfCanvas.wrap(this.bold, 12, this.p.title(), CONTENT)) {
				this.canvas.value(MARGIN, this.y + 12 * PdfCanvas.ASCENT, this.bold, 12, Align.LEFT, line);
				this.y += 12 * LEADING;
			}
			this.y += 6;
		}

		private void facts() throws IOException {
			this.canvas.line(MARGIN, this.y, WIDTH - MARGIN, this.y, 0.8f);
			this.y += 5;
			for (Fact fact : this.p.facts()) {
				List<String> lines = PdfCanvas.wrap(this.regular, BODY, fact.value(), CONTENT - LABEL_WIDTH);
				room(Math.max(1, lines.size()) * BODY * LEADING + 2);
				this.canvas.value(MARGIN, this.y + BODY * PdfCanvas.ASCENT, this.bold, BODY, Align.LEFT, fact.label());
				float at = this.y + BODY * PdfCanvas.ASCENT;
				for (String line : lines) {
					this.canvas.value(MARGIN + LABEL_WIDTH, at, this.regular, BODY, Align.LEFT, line);
					at += BODY * LEADING;
				}
				this.y += Math.max(1, lines.size()) * BODY * LEADING + 2;
			}
			this.y += 3;
			this.canvas.line(MARGIN, this.y, WIDTH - MARGIN, this.y, 0.8f);
			this.y += 12;
		}

		// --- sections ---------------------------------------------------------------------------------------

		private void section(Section section) throws IOException {
			List<String> heading = PdfCanvas.wrap(this.bold, 10.5f, section.heading(), CONTENT);
			float headingHeight = Math.max(1, heading.size()) * 10.5f * LEADING;
			// a heading never ends a page alone: at least the first line (or row) of its body goes with it
			room(headingHeight + BODY * LEADING * 2);
			float at = this.y + 10.5f * PdfCanvas.ASCENT;
			for (String line : heading) {
				this.canvas.value(MARGIN, at, this.bold, 10.5f, Align.LEFT, line);
				at += 10.5f * LEADING;
			}
			this.y += headingHeight + 2;
			if (!section.activities().isEmpty()) {
				activities(section.activities());
			}
			else if (section.text() != null && !section.text().isBlank()) {
				paragraph(section.text());
			}
			else {
				paragraph("(" + label("empty") + ")");
			}
			this.y += 10;
		}

		private void paragraph(String text) throws IOException {
			for (String line : PdfCanvas.wrap(this.regular, BODY, text, CONTENT - 8)) {
				room(BODY * LEADING);
				this.canvas.value(MARGIN + 8, this.y + BODY * PdfCanvas.ASCENT, this.regular, BODY, Align.LEFT, line);
				this.y += BODY * LEADING;
			}
		}

		private void activities(List<Activity> rows) throws IOException {
			float numberWidth = 30;
			float minutesWidth = 56;
			float descriptionWidth = CONTENT - numberWidth - minutesWidth;
			tableHeader(numberWidth, minutesWidth);
			int total = 0;
			int number = 0;
			for (Activity row : rows) {
				number++;
				total += row.minutes();
				List<String> lines = PdfCanvas.wrap(this.regular, BODY, row.description(), descriptionWidth - 8);
				float height = Math.max(1, lines.size()) * BODY * LEADING + 4;
				if (this.y + height > BOTTOM) {
					newPage();
					tableHeader(numberWidth, minutesWidth);
				}
				this.canvas.box(MARGIN, this.y, CONTENT, height, 0.4f);
				this.canvas.line(MARGIN + numberWidth, this.y, MARGIN + numberWidth, this.y + height, 0.4f);
				this.canvas.line(WIDTH - MARGIN - minutesWidth, this.y, WIDTH - MARGIN - minutesWidth, this.y + height, 0.4f);
				float baseline = this.y + 2 + BODY * PdfCanvas.ASCENT;
				this.canvas.value(MARGIN + numberWidth / 2f, baseline, this.regular, BODY, Align.CENTER, Integer.toString(number));
				this.canvas.value(WIDTH - MARGIN - minutesWidth / 2f, baseline, this.regular, BODY, Align.CENTER,
						Integer.toString(row.minutes()));
				for (String line : lines) {
					this.canvas.value(MARGIN + numberWidth + 4, baseline, this.regular, BODY, Align.LEFT, line);
					baseline += BODY * LEADING;
				}
				this.y += height;
			}
			room(BODY * LEADING + 4);
			this.canvas.value(WIDTH - MARGIN, this.y + 4 + BODY * PdfCanvas.ASCENT, this.bold, BODY, Align.RIGHT,
					label("total", Integer.toString(total)));
			this.y += BODY * LEADING + 4;
		}

		private void tableHeader(float numberWidth, float minutesWidth) throws IOException {
			float height = BODY * LEADING + 4;
			this.canvas.box(MARGIN, this.y, CONTENT, height, 0.4f);
			this.canvas.line(MARGIN + numberWidth, this.y, MARGIN + numberWidth, this.y + height, 0.4f);
			this.canvas.line(WIDTH - MARGIN - minutesWidth, this.y, WIDTH - MARGIN - minutesWidth, this.y + height, 0.4f);
			float baseline = this.y + 2 + BODY * PdfCanvas.ASCENT;
			this.canvas.value(MARGIN + numberWidth / 2f, baseline, this.bold, 8.5f, Align.CENTER, label("activity_no"));
			this.canvas.value(MARGIN + numberWidth + 4, baseline, this.bold, 8.5f, Align.LEFT, label("activity"));
			this.canvas.value(WIDTH - MARGIN - minutesWidth / 2f, baseline, this.bold, 8.5f, Align.CENTER, label("minutes"));
			this.y += height;
		}

		private void resources() throws IOException {
			if (this.p.resources().isEmpty()) {
				return;
			}
			room(10.5f * LEADING + BODY * LEADING * 2);
			this.canvas.value(MARGIN, this.y + 10.5f * PdfCanvas.ASCENT, this.bold, 10.5f, Align.LEFT, label("resources"));
			this.y += 10.5f * LEADING + 2;
			for (String resource : this.p.resources()) {
				paragraph("- " + resource);
			}
		}

		private void footers() throws IOException {
			for (int i = 0; i < this.pages.size(); i++) {
				try (PDPageContentStream footer = new PDPageContentStream(this.document, this.pages.get(i),
						PDPageContentStream.AppendMode.APPEND, true, true)) {
					PdfCanvas canvas = new PdfCanvas(footer, HEIGHT, false, this.regular, this.bold);
					float baseline = HEIGHT - MARGIN + 4;
					canvas.line(MARGIN, baseline - 3 * 7 * LEADING + 6, WIDTH - MARGIN, baseline - 3 * 7 * LEADING + 6, 0.5f);
					// the format, and on a sample format the notice again, on every page
					String left = (this.p.sampleNotice() != null) ? this.p.formatLine() + " - " + this.p.sampleNotice()
							: this.p.formatLine();
					List<String> lines = PdfCanvas.wrap(this.regular, 7, left, CONTENT - 80);
					// the lines end at the baseline of the page number; a long format name wraps upward, never off the page
					float at = baseline - (Math.min(lines.size(), 3) - 1) * 7 * LEADING;
					for (String line : lines.subList(0, Math.min(lines.size(), 3))) {
						canvas.value(MARGIN, at, this.regular, 7, Align.LEFT, line);
						at += 7 * LEADING;
					}
					canvas.value(WIDTH - MARGIN, baseline, this.regular, 7.5f, Align.RIGHT,
							label("page", Integer.toString(i + 1), Integer.toString(this.pages.size())));
				}
			}
		}

	}

}
