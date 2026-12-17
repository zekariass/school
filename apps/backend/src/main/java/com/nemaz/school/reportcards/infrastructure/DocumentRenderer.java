package com.nemaz.school.reportcards.infrastructure;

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
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Area;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.SubjectRow;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Summary;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.YearBlock;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.util.Matrix;

import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Lays a {@link DocumentSnapshot} out on A4 pages (Apache PDFBox, embedded subset fonts). The same layout serves the issued
 * document, the preview (watermarked, without a verification code) and the data-only print onto pre-printed stationery (the form
 * left out, the whole page shiftable). Labels come from the message bundles in the document's language; every value comes from
 * the snapshot.
 */
@Component
public class DocumentRenderer {

	private static final float MARGIN = 36;

	private static final float WIDTH = PDRectangle.A4.getWidth();

	private static final float HEIGHT = PDRectangle.A4.getHeight();

	private static final float CONTENT = WIDTH - 2 * MARGIN;

	/** The bottom of the page belongs to the verification code, the date of issue and the page number. */
	private static final float FOOTER = 96;

	private static final float BOTTOM = HEIGHT - MARGIN - FOOTER;

	private static final float QR_SIZE = 72;

	private static final float ROW = 17;

	private static final float MM = 72f / 25.4f;

	public enum Mode {

		OFFICIAL, PREVIEW, DATA_ONLY

	}

	/**
	 * What is decided at rendering time: the verification link (official only), the date of issue and the second person's name (as
	 * printed), and, for data-only prints, the shift of the whole page in millimetres.
	 */
	public record Options(Mode mode, String verifyUrl, String issuedOn, String signerName, float offsetXMm, float offsetYMm) {

		@Override
		public String toString() {
			return "Options[mode=" + this.mode + "]";
		}

	}

	private final DocumentFonts fonts;

	private final MessageSource messages;

	DocumentRenderer(DocumentFonts fonts, MessageSource messages) {
		this.fonts = fonts;
		this.messages = messages;
	}

	/** The label of {@code reportcard.pdf.<key>} in the document's language. */
	public String text(String language, String key, Object... args) {
		return DocumentFonts.normalize(this.messages.getMessage("reportcard.pdf." + key, (args.length == 0) ? null : args,
				Locale.forLanguageTag(language)));
	}

	public byte[] render(DocumentSnapshot snapshot, Options options) {
		try (PDDocument document = new PDDocument()) {
			Job job = new Job(document, snapshot, options);
			job.run();
			ByteArrayOutputStream out = new ByteArrayOutputStream();
			document.save(out);
			return out.toByteArray();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	/** One column of the results table. */
	private record Column(float x, float width) {

		float right() {
			return this.x + this.width;
		}

	}

	/** One row of the results table: what is in each cell, and whether the first two cells are form labels. */
	private record TableRow(List<Fitted> cells, boolean formLabels, boolean boldLabel, float height) {
	}

	private final class Job {

		private final PDDocument document;

		private final DocumentSnapshot s;

		private final Options options;

		private final PDFont regular;

		private final PDFont bold;

		private final boolean transcript;

		private final List<PDPage> pages = new ArrayList<>();

		private PDPageContentStream stream;

		private PdfCanvas canvas;

		private float y;

		Job(PDDocument document, DocumentSnapshot snapshot, Options options) throws IOException {
			this.document = document;
			this.s = snapshot;
			this.options = options;
			this.regular = PDType0Font.load(document, new ByteArrayInputStream(DocumentRenderer.this.fonts.regular()), true);
			this.bold = PDType0Font.load(document, new ByteArrayInputStream(DocumentRenderer.this.fonts.bold()), true);
			this.transcript = "TRANSCRIPT".equals(snapshot.documentType());
		}

		private String label(String key, Object... args) {
			return text(this.s.language(), key, args);
		}

		void run() throws IOException {
			this.document.getDocumentInformation().setTitle(label(this.transcript ? "title.transcript" : "title.report_card"));
			int perPage = Math.max(1, this.s.yearsPerPage());
			for (int from = 0; from < this.s.years().size(); from += perPage) {
				List<YearBlock> years = this.s.years().subList(from, Math.min(from + perPage, this.s.years().size()));
				table(years);
			}
			certification();
			close();
			footers();
		}

		// --- pages ------------------------------------------------------------------------------------------

		private void newPage() throws IOException {
			close();
			PDPage page = new PDPage(PDRectangle.A4);
			this.document.addPage(page);
			this.pages.add(page);
			this.stream = new PDPageContentStream(this.document, page);
			if (this.options.mode() == Mode.DATA_ONLY) {
				this.stream.transform(Matrix.getTranslateInstance(this.options.offsetXMm() * MM, -this.options.offsetYMm() * MM));
			}
			this.canvas = new PdfCanvas(this.stream, HEIGHT, this.options.mode() == Mode.DATA_ONLY, this.regular, this.bold);
			if (this.options.mode() == Mode.PREVIEW) {
				this.canvas.watermark(label("preview"), WIDTH - 2 * MARGIN);
			}
			header();
			identification();
		}

		private void close() throws IOException {
			if (this.stream != null) {
				this.stream.close();
				this.stream = null;
			}
		}

		private void header() throws IOException {
			float centre = WIDTH / 2f;
			float line = MARGIN + 10;
			for (String authority : this.s.authority()) {
				Fitted fitted = PdfCanvas.fit(this.bold, 11, 8, authority, CONTENT - 200);
				for (String part : fitted.lines()) {
					this.canvas.label(centre, line, this.bold, fitted.size(), Align.CENTER, part);
					line += 15;
				}
			}
			this.canvas.label(centre, line + 2, this.bold, 15, Align.CENTER, label(this.transcript ? "title.transcript" : "title.report_card"));
			float right = WIDTH - MARGIN;
			if (this.s.serialNo() != null) {
				// the stationery carries its own number: a data-only print leaves ours out
				this.canvas.label(right, MARGIN + 8, this.regular, 9, Align.RIGHT, label("serial") + " " + this.s.serialNo());
			}
			if (this.s.photoBox()) {
				this.canvas.box(right - 68, MARGIN + 14, 68, 84, 0.8f);
				this.canvas.label(right - 34, MARGIN + 58, this.regular, 8, Align.CENTER, label("photo"));
			}
			this.y = Math.max(line + 16, this.s.photoBox() ? MARGIN + 104 : MARGIN + 44);
		}

		private record Field(String label, String value) {
		}

		private void identification() throws IOException {
			DocumentSnapshot.SchoolBlock school = this.s.school();
			DocumentSnapshot.StudentBlock student = this.s.student();
			List<Field> left = new ArrayList<>();
			left.add(new Field(label("school"), school.name()));
			for (Area area : school.areas()) {
				left.add(new Field(label("area." + area.labelKey()), area.name()));
			}
			left.add(new Field(label("phone"), school.phone()));
			left.add(new Field(label("po_box"), school.poBox()));
			left.add(new Field(label("fax"), school.fax()));
			List<Field> right = new ArrayList<>();
			right.add(new Field(label("student"), student.name()));
			right.add(new Field(label("sex"), (student.sex() == null) ? null : label("sex." + student.sex())));
			right.add(new Field(label("age"), student.age()));
			if (this.transcript) {
				right.add(new Field(label("admission_year"), student.admissionYear()));
				right.add(new Field(label("leaving_year"), student.leavingYear()));
			}
			else {
				right.add(new Field(label("student_number"), student.studentNumber()));
			}
			float half = CONTENT / 2f - 6;
			float start = this.y;
			float leftEnd = fields(left, MARGIN, start, half, 82);
			float rightEnd = fields(right, MARGIN + CONTENT / 2f + 6, start, half, 100);
			this.y = Math.max(leftEnd, rightEnd) + 6;
		}

		private float fields(List<Field> fields, float x, float top, float width, float labelWidth) throws IOException {
			float at = top;
			for (Field field : fields) {
				Fitted name = PdfCanvas.fit(this.regular, 9, 7, field.label(), labelWidth - 4);
				Fitted value = PdfCanvas.fit(this.bold, 9.5f, 7.5f, field.value(), width - labelWidth - 4);
				float height = Math.max(15, Math.max(name.height(), value.height()) + 2);
				this.canvas.cell(name, this.regular, x - 3, at, labelWidth, height, Align.LEFT, true);
				this.canvas.cell(value, this.bold, x + labelWidth - 3, at, width - labelWidth, height, Align.LEFT, false);
				this.canvas.dotted(x + labelWidth, at + height - 1, x + width);
				at += height;
			}
			return at;
		}

		// --- the results table ------------------------------------------------------------------------------

		private List<Column> columns(List<YearBlock> years) {
			float number = 22;
			int marks = 0;
			for (YearBlock year : years) {
				marks += year.periodNames().size() + (year.averageColumn() ? 1 : 0);
			}
			float subject;
			float mark;
			if (this.transcript) {
				subject = (marks > 8) ? 108 : 128;
				mark = Math.min(52, (CONTENT - number - subject - 56) / Math.max(1, marks));
			}
			else {
				subject = this.s.showTeacherComments() ? 150 : 200;
				mark = this.s.showTeacherComments() ? 72 : Math.min(96, (CONTENT - number - subject - 80) / Math.max(1, marks));
			}
			List<Column> columns = new ArrayList<>();
			float x = MARGIN;
			columns.add(new Column(x, number));
			x += number;
			columns.add(new Column(x, subject));
			x += subject;
			for (int i = 0; i < marks; i++) {
				columns.add(new Column(x, mark));
				x += mark;
			}
			columns.add(new Column(x, MARGIN + CONTENT - x));
			return columns;
		}

		private void tableHeader(List<YearBlock> years, List<Column> columns) throws IOException {
			float top = this.y;
			float first = 17;
			float second = 14;
			float third = 22;
			float bottom = top + first + second + third;
			Column number = columns.getFirst();
			Column subject = columns.get(1);
			Column remarks = columns.getLast();
			this.canvas.cell(PdfCanvas.fit(this.bold, 8.5f, 6.5f, label("no"), number.width() - 4), this.bold, number.x(), top, number.width(),
					bottom - top, Align.CENTER, true);
			this.canvas.cell(PdfCanvas.fit(this.bold, 9, 7, label("subject"), subject.width() - 6), this.bold, subject.x(), top, subject.width(),
					bottom - top, Align.CENTER, true);
			this.canvas.cell(PdfCanvas.fit(this.bold, 8.5f, 6.5f, label("remarks"), remarks.width() - 4), this.bold, remarks.x(), top,
					remarks.width(), bottom - top, Align.CENTER, true);
			int at = 2;
			for (YearBlock year : years) {
				int span = year.periodNames().size() + (year.averageColumn() ? 1 : 0);
				float x = columns.get(at).x();
				float width = columns.get(at + span - 1).right() - x;
				String heading = (year.gradeName() == null) ? year.className() : label("grade_section", year.gradeName(), year.className());
				this.canvas.cell(PdfCanvas.fit(this.bold, 9, 6, heading, width - 6), this.bold, x, top, width, first, Align.CENTER, false);
				this.canvas.cell(PdfCanvas.fit(this.regular, 8.5f, 6, year.yearLabel(), width - 6), this.regular, x, top + first, width, second,
						Align.CENTER, false);
				for (int p = 0; p < span; p++) {
					Column column = columns.get(at + p);
					boolean average = p == year.periodNames().size();
					if (average || this.transcript) {
						String name = average ? label("average_column") : year.periodNames().get(p);
						this.canvas.cell(PdfCanvas.fit(this.regular, 8, 6, name, column.width() - 4), this.regular, column.x(),
								top + first + second, column.width(), third, Align.CENTER, true);
					}
					else {
						// a report card says which period it is, above what the number means
						float half = third / 2f;
						this.canvas.cell(PdfCanvas.fit(this.bold, 8, 5.5f, year.periodNames().get(p), column.width() - 4), this.bold, column.x(),
								top + first + second, column.width(), half, Align.CENTER, false);
						this.canvas.cell(PdfCanvas.fit(this.regular, 7.5f, 5.5f, label("mark", Integer.toString(this.s.markScale())), column.width() - 4),
								this.regular, column.x(), top + first + second + half, column.width(), half, Align.CENTER, true);
					}
					this.canvas.line(column.x(), top + first + second, column.x(), bottom, 0.6f);
				}
				this.canvas.line(x, top + first, x + width, top + first, 0.4f);
				this.canvas.line(x, top + first + second, x + width, top + first + second, 0.6f);
				this.canvas.line(x, top, x, bottom, 0.9f);
				at += span;
			}
			horizontal(columns, top, 0.9f);
			horizontal(columns, bottom, 0.9f);
			for (Column column : List.of(number, subject, remarks)) {
				this.canvas.line(column.x(), top, column.x(), bottom, 0.6f);
			}
			this.canvas.line(remarks.right(), top, remarks.right(), bottom, 0.9f);
			this.y = bottom;
		}

		private void horizontal(List<Column> columns, float at, float weight) throws IOException {
			this.canvas.line(columns.getFirst().x(), at, columns.getLast().right(), at, weight);
		}

		private List<TableRow> rows(List<YearBlock> years, List<Column> columns) throws IOException {
			// the courses of the page: the union of the years' subjects, in the order they first appear
			List<SubjectRow> courses = new ArrayList<>();
			for (YearBlock year : years) {
				for (SubjectRow row : year.subjects()) {
					if (courses.stream().noneMatch((c) -> c.subjectId().equals(row.subjectId()))) {
						courses.add(row);
					}
				}
			}
			List<TableRow> rows = new ArrayList<>();
			int count = Math.max(this.s.minSubjectRows(), courses.size());
			for (int i = 0; i < count; i++) {
				SubjectRow course = (i < courses.size()) ? courses.get(i) : null;
				List<Fitted> cells = new ArrayList<>();
				cells.add(fit(Integer.toString(i + 1), columns.getFirst()));
				cells.add(fit((course == null) ? null : course.name(), columns.get(1)));
				String comment = null;
				for (YearBlock year : years) {
					SubjectRow own = (course == null) ? null
							: year.subjects().stream().filter((r) -> r.subjectId().equals(course.subjectId())).findFirst().orElse(null);
					for (int p = 0; p < year.periodNames().size(); p++) {
						cells.add(fit((own == null) ? null : own.marks().get(p), columns.get(cells.size())));
					}
					if (year.averageColumn()) {
						cells.add(fit((own == null) ? null : own.average(), columns.get(cells.size())));
					}
					if (own != null && own.comment() != null) {
						comment = own.comment();
					}
				}
				cells.add(this.s.showTeacherComments() ? PdfCanvas.fit(this.regular, 8, 7, comment, columns.getLast().width() - 6)
						: fit(null, columns.getLast()));
				rows.add(row(cells, false, false));
			}
			rows.add(summaryRow(years, columns, "total", (summary) -> summary.total()));
			rows.add(summaryRow(years, columns, "average", (summary) -> summary.average()));
			if (this.s.showRank()) {
				rows.add(summaryRow(years, columns, "rank", (summary) -> summary.rank()));
			}
			// one conduct grade per year, across the year's columns
			List<Fitted> conduct = new ArrayList<>();
			conduct.add(fit(null, columns.getFirst()));
			conduct.add(PdfCanvas.fit(this.bold, 9, 7, label("conduct"), columns.get(1).width() - 6));
			for (YearBlock year : years) {
				int span = year.periodNames().size() + (year.averageColumn() ? 1 : 0);
				int middle = year.averageColumn() ? span - 1 : 0;
				for (int p = 0; p < span; p++) {
					conduct.add(fit((p == middle) ? year.conduct() : null, columns.get(conduct.size())));
				}
			}
			conduct.add(fit(null, columns.getLast()));
			rows.add(row(conduct, true, true));
			return rows;
		}

		private interface SummaryValue {

			String of(Summary summary);

		}

		private TableRow summaryRow(List<YearBlock> years, List<Column> columns, String key, SummaryValue value) throws IOException {
			List<Fitted> cells = new ArrayList<>();
			cells.add(fit(null, columns.getFirst()));
			cells.add(PdfCanvas.fit(this.bold, 9, 7, label(key), columns.get(1).width() - 6));
			for (YearBlock year : years) {
				for (Summary summary : year.periodSummaries()) {
					cells.add(fit(value.of(summary), columns.get(cells.size())));
				}
				if (year.averageColumn()) {
					cells.add(fit((year.yearSummary() == null) ? null : value.of(year.yearSummary()), columns.get(cells.size())));
				}
			}
			cells.add(fit(null, columns.getLast()));
			return row(cells, true, true);
		}

		private Fitted fit(String text, Column column) throws IOException {
			return PdfCanvas.fit(this.regular, 9, 6.5f, text, column.width() - 6);
		}

		private TableRow row(List<Fitted> cells, boolean formLabels, boolean boldLabel) {
			float height = ROW;
			for (Fitted cell : cells) {
				height = Math.max(height, cell.height() + 3);
			}
			return new TableRow(cells, formLabels, boldLabel, height);
		}

		/** A page (or more) with the table of up to {@code yearsPerPage} years. */
		private void table(List<YearBlock> years) throws IOException {
			newPage();
			List<Column> columns = columns(years);
			tableHeader(years, columns);
			for (TableRow row : rows(years, columns)) {
				if (this.y + row.height() > BOTTOM) {
					newPage();
					tableHeader(years, columns);
				}
				float top = this.y;
				for (int i = 0; i < row.cells().size(); i++) {
					Column column = columns.get(i);
					boolean label = row.formLabels() && i == 1;
					boolean number = !row.formLabels() && i == 0;
					PDFont font = (label && row.boldLabel()) ? this.bold : this.regular;
					Align align = (i == 1 || i == row.cells().size() - 1) ? Align.LEFT : Align.CENTER;
					this.canvas.cell(row.cells().get(i), font, column.x(), top, column.width(), row.height(), align, label || number);
					this.canvas.line(column.x(), top, column.x(), top + row.height(), 0.6f);
				}
				this.canvas.line(columns.getLast().right(), top, columns.getLast().right(), top + row.height(), 0.9f);
				this.y = top + row.height();
				horizontal(columns, this.y, 0.5f);
			}
			this.y += 8;
		}

		// --- certification ------------------------------------------------------------------------------------

		/** The comment, the decision, the names with empty places for signatures, dates and the seal (signed by hand). */
		private void certification() throws IOException {
			List<String> comment = (this.s.homeroomComment() == null) ? List.of()
					: PdfCanvas.wrap(this.regular, 9, this.s.homeroomComment(), CONTENT - 8);
			if (!comment.isEmpty()) {
				ensure(16 + Math.min(comment.size(), 6) * 12);
				this.canvas.label(MARGIN, this.y + 10, this.bold, 9.5f, Align.LEFT, label("homeroom_comment"));
				this.y += 14;
				for (String line : comment) {
					ensure(12);
					this.canvas.value(MARGIN + 4, this.y + 9, this.regular, 9, Align.LEFT, line);
					this.y += 12;
				}
				this.y += 6;
			}
			boolean decides = this.transcript || !"NONE".equals(this.s.decision().code());
			String grade = this.s.decision().gradeName();
			List<String> decision = new ArrayList<>();
			if (decides) {
				String sentence = ("NONE".equals(this.s.decision().code()) || grade == null) ? label("decision.NONE")
						: label("decision." + this.s.decision().code(), grade);
				decision = PdfCanvas.wrap(this.regular, 10, sentence, CONTENT);
			}
			float seal = 76;
			float width = CONTENT - seal - 14;
			ensure(Math.max(seal + 6, 78 + decision.size() * 14));
			float top = this.y;
			signatureLine("prepared_by", this.s.preparedByName(), top + 14, width);
			float at = top + 38;
			for (String line : decision) {
				this.canvas.value(MARGIN, at, this.regular, 10, Align.LEFT, line);
				at += 14;
			}
			signatureLine("director", this.options.signerName(), at + 18, width);
			if (!this.transcript) {
				signatureLine("guardian", null, at + 40, width);
				at += 22;
			}
			float x = MARGIN + CONTENT - seal;
			this.canvas.dashedBox(x, top + 4, seal, seal);
			this.canvas.cell(PdfCanvas.fit(this.regular, 8, 6, label("seal"), seal - 6), this.regular, x, top + 4, seal, seal, Align.CENTER, true);
			this.y = Math.max(top + seal + 6, at + 24);
		}

		private void signatureLine(String key, String name, float baseline, float width) throws IOException {
			float nameEnd = MARGIN + width * 0.60f;
			float signatureEnd = MARGIN + width * 0.84f;
			String label = label(key);
			float labelWidth = Math.min(PdfCanvas.width(this.regular, 9, label), width * 0.28f);
			Fitted fittedLabel = PdfCanvas.fit(this.regular, 9, 6, label, width * 0.28f);
			float lineAt = baseline;
			for (String part : fittedLabel.lines()) {
				this.canvas.label(MARGIN, lineAt, this.regular, fittedLabel.size(), Align.LEFT, part);
				lineAt += fittedLabel.size() * PdfCanvas.LEADING;
			}
			float nameStart = MARGIN + labelWidth + 6;
			Fitted fittedName = PdfCanvas.fit(this.bold, 9.5f, 6.5f, name, nameEnd - nameStart - 4);
			if (!fittedName.lines().isEmpty()) {
				float up = baseline - (fittedName.lines().size() - 1) * fittedName.size() * PdfCanvas.LEADING;
				for (String part : fittedName.lines()) {
					this.canvas.value(nameStart + 2, up, this.bold, fittedName.size(), Align.LEFT, part);
					up += fittedName.size() * PdfCanvas.LEADING;
				}
			}
			this.canvas.dotted(nameStart, baseline + 2, nameEnd);
			Fitted signature = PdfCanvas.fit(this.regular, 8, 6, label("signature"), width * 0.12f);
			this.canvas.label(nameEnd + 4, baseline, this.regular, signature.size(), Align.LEFT, label("signature"));
			float signatureStart = nameEnd + 6 + PdfCanvas.width(this.regular, signature.size(), label("signature"));
			this.canvas.dotted(signatureStart, baseline + 2, Math.max(signatureStart + 20, signatureEnd));
			float dateAt = Math.max(signatureStart + 24, signatureEnd + 4);
			this.canvas.label(dateAt, baseline, this.regular, 8, Align.LEFT, label("date"));
			this.canvas.dotted(dateAt + PdfCanvas.width(this.regular, 8, label("date")) + 3, baseline + 2, MARGIN + width);
		}

		private void ensure(float height) throws IOException {
			if (this.y + height > BOTTOM) {
				newPage();
			}
		}

		/** The verification code outside the form's areas, the date of issue and the page numbers. */
		private void footers() throws IOException {
			for (int i = 0; i < this.pages.size(); i++) {
				try (PDPageContentStream footer = new PDPageContentStream(this.document, this.pages.get(i),
						PDPageContentStream.AppendMode.APPEND, true, true)) {
					if (this.options.mode() == Mode.DATA_ONLY) {
						footer.transform(Matrix.getTranslateInstance(this.options.offsetXMm() * MM, -this.options.offsetYMm() * MM));
					}
					PdfCanvas page = new PdfCanvas(footer, HEIGHT, this.options.mode() == Mode.DATA_ONLY, this.regular, this.bold);
					float base = HEIGHT - MARGIN;
					if (this.options.issuedOn() != null) {
						// the stationery prints the words itself: a data-only print puts the date alone
						page.value(MARGIN, base - 14, this.regular, 8.5f, Align.LEFT, (this.options.mode() == Mode.DATA_ONLY)
								? this.options.issuedOn() : label("issued_on", this.options.issuedOn()));
					}
					page.label(MARGIN, base, this.regular, 8, Align.LEFT,
							label("page", Integer.toString(i + 1), Integer.toString(this.pages.size())));
					if (this.options.verifyUrl() != null && this.options.mode() == Mode.OFFICIAL) {
						float x = WIDTH - MARGIN - QR_SIZE;
						page.qr(this.options.verifyUrl(), x, base - QR_SIZE - 10, QR_SIZE);
						page.value(WIDTH - MARGIN, base, this.regular, 7, Align.RIGHT, label("verify"));
					}
				}
			}
		}

	}

}
