package com.nemaz.school.reportcards.infrastructure;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import java.math.BigDecimal;
import java.math.RoundingMode;
import javax.imageio.ImageIO;

import com.nemaz.school.common.pdf.DocumentFonts;
import com.nemaz.school.reportcards.infrastructure.DocumentRenderer.Mode;
import com.nemaz.school.reportcards.infrastructure.DocumentRenderer.Options;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Area;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Decision;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.SchoolBlock;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.StudentBlock;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.SubjectRow;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.Summary;
import com.nemaz.school.reportcards.infrastructure.DocumentSnapshot.YearBlock;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;

import org.springframework.context.support.ResourceBundleMessageSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The printed page, without the application: Ethiopic text is printed with its own glyphs and can be read back out of the PDF
 * (the golden check of the script), the QR code of the page decodes to the link, a data-only print holds no form, and a single
 * year prints one group of columns. Every name and mark here is invented. With {@code -Dreportcards.sample.dir=...} the pages are
 * also written there, to be looked at.
 */
class DocumentRendererTest {

	private static final String LINK = "https://school.example/en/verify/AAAAAAAAAAAAAAAAAAAAAA";

	private final DocumentRenderer renderer = new DocumentRenderer(new DocumentFonts(), messages());

	private static ResourceBundleMessageSource messages() {
		ResourceBundleMessageSource source = new ResourceBundleMessageSource();
		source.setBasename("messages");
		source.setDefaultEncoding(StandardCharsets.UTF_8.name());
		source.setFallbackToSystemLocale(false);
		return source;
	}

	private static final String[] SUBJECTS = { "አማርኛ", "English", "Mathematics", "Physics", "Chemistry", "Biology", "ጂኦግራፊ", "History",
			"የሥነ ዜጋና ሥነ ምግባር ትምህርት", "H.P. Education" };

	private static final List<UUID> IDS = java.util.stream.IntStream.range(0, SUBJECTS.length)
		.mapToObj((i) -> new UUID(7, i))
		.toList();

	private static YearBlock year(int n, String yearLabel, String grade, String section) {
		List<SubjectRow> rows = new ArrayList<>();
		for (int i = 0; i < SUBJECTS.length; i++) {
			int first = 55 + (i * 7 + n * 3) % 40;
			int second = 58 + (i * 5 + n) % 38;
			double average = (first + second) / 2.0;
			rows.add(new SubjectRow(IDS.get(i), SUBJECTS[i], List.of(Integer.toString(first), Integer.toString(second)),
					(average == Math.floor(average)) ? Integer.toString((int) average) : Double.toString(average), null));
		}
		return new YearBlock(new UUID(1, n), yearLabel, grade, section, List.of("Semester I", "Semester II"), true, rows,
				List.of(summed(rows, 0, "7"), summed(rows, 1, "5")), summed(rows, -1, "6"), "A");
	}

	/** The total and average of one column of the invented rows ({@code -1}: the year's average column), so a sample adds up. */
	private static Summary summed(List<SubjectRow> rows, int column, String rank) {
		BigDecimal total = rows.stream()
			.map((r) -> new BigDecimal((column < 0) ? r.average() : r.marks().get(column)))
			.reduce(BigDecimal.ZERO, BigDecimal::add);
		return new Summary(total.stripTrailingZeros().toPlainString(),
				total.divide(BigDecimal.valueOf(rows.size()), 2, RoundingMode.HALF_UP).toPlainString(), rank);
	}

	private static DocumentSnapshot transcript(String language, List<YearBlock> years) {
		return new DocumentSnapshot(1, "TRANSCRIPT", "SAMPLE", 1, language, "ETHIOPIAN",
				List.of("የናሙና ክልል — Sample Region", "am".equals(language) ? "የትምህርት ቢሮ" : "Bureau of Education"),
				new SchoolBlock("Sample Secondary School ናሙና ትምህርት ቤት", List.of(new Area("woreda", "Sample Woreda"), new Area("zone", "Sample Zone")),
						"+000 00 000 0000", "123", "000 000"),
				new StudentBlock("አበበች ከበደ ተስፋዬ (Sample Student)", "FEMALE", "17", "S-0001", "2016 E.C.", null), "TR-000001", "01/11/2018 E.C.",
				"Sample Preparer ናሙና አዘጋጅ", years, new Decision("PROMOTED", "Grade 10"), true, null, 100, 2, 12, true, false);
	}

	private static String textOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFTextStripper stripper = new PDFTextStripper();
			stripper.setSortByPosition(true);
			return stripper.getText(document);
		}
	}

	private static List<BufferedImage> pagesOf(byte[] pdf) throws IOException {
		try (PDDocument document = Loader.loadPDF(pdf)) {
			PDFRenderer images = new PDFRenderer(document);
			List<BufferedImage> pages = new ArrayList<>();
			for (int i = 0; i < document.getNumberOfPages(); i++) {
				pages.add(images.renderImageWithDPI(i, 150, ImageType.RGB));
			}
			return pages;
		}
	}

	private static void sample(String name, byte[] pdf) throws IOException {
		String directory = System.getProperty("reportcards.sample.dir");
		if (directory == null) {
			return;
		}
		Path target = Path.of(directory);
		Files.createDirectories(target);
		Files.write(target.resolve("m41-" + name + ".pdf"), pdf);
		List<BufferedImage> pages = pagesOf(pdf);
		for (int i = 0; i < pages.size(); i++) {
			ImageIO.write(pages.get(i), "png", target.resolve("m41-" + name + "-" + (i + 1) + ".png").toFile());
		}
	}

	private static Options official() {
		return new Options(Mode.OFFICIAL, LINK, "01/11/2018 E.C.", "Sample Director ናሙና ርዕሰ መምህር", 0, 0);
	}

	@Test
	void aTranscriptPrintsEthiopicAndLatinAndAScannableCode() throws Exception {
		byte[] pdf = this.renderer.render(transcript("en", List.of(year(1, "2017 E.C.", "Grade 9", "9A"), year(2, "2018 E.C.", "Grade 10", "10D"))),
				official());
		sample("transcript-two-years", pdf);
		String text = textOf(pdf);
		assertThat(text).contains("TRANSCRIPT", "Bureau of Education", "TR-000001", "አበበች ከበደ ተስፋዬ", "አማርኛ", "ጂኦግራፊ", "Mathematics", "Semester I",
				"AVE.", "2017 E.C.", "2018 E.C.", "Total", "Average", "Rank", "Conduct", "73.70", "has completed Grade 10 and is promoted",
				"Sample Director ናሙና ርዕሰ መምህር", "School seal", "Page 1 of 1");
		assertThat(pagesOf(pdf)).hasSize(1);
		assertThat(QrReader.decode(pagesOf(pdf).getFirst())).isEqualTo(LINK);
	}

	@Test
	void theAmharicLabelsArePrintedAndReadBack() throws Exception {
		byte[] pdf = this.renderer.render(transcript("am", List.of(year(1, "2018 ዓ.ም.", "10ኛ ክፍል", "ለ"))), official());
		sample("transcript-single-year-am", pdf);
		assertThat(textOf(pdf)).contains("ትራንስክሪፕት", "የትምህርት ቢሮ", "የተማሪው ስም", "የትምህርት ዓይነት", "ድምር", "አማካይ", "ደረጃ", "ሥነ ምግባር", "ፊርማ",
				"የትምህርት ቤቱ ማኅተም", "ሰነዱን ለማረጋገጥ ይቃኙ", "አበበች");
	}

	@Test
	void threeYearsTakeTwoPagesAndASingleYearOneGroup() throws Exception {
		List<YearBlock> years = List.of(year(1, "2016 E.C.", "Grade 8", "8A"), year(2, "2017 E.C.", "Grade 9", "9A"), year(3, "2018 E.C.", "Grade 10", "10D"));
		byte[] three = this.renderer.render(transcript("en", years), official());
		sample("transcript-three-years", three);
		assertThat(pagesOf(three)).hasSize(2);
		assertThat(textOf(three)).contains("Page 1 of 2", "Page 2 of 2");
		for (BufferedImage page : pagesOf(three)) {
			assertThat(QrReader.decode(page)).isEqualTo(LINK);
		}
		byte[] one = this.renderer.render(transcript("en", years.subList(2, 3)), official());
		sample("transcript-single-year", one);
		assertThat(textOf(one)).contains("2018 E.C.").doesNotContain("2017 E.C.", "Grade 9");
	}

	@Test
	void aDataOnlyPrintHoldsTheValuesAndNoFormAndAPreviewHoldsNoCode() throws Exception {
		DocumentSnapshot snapshot = transcript("en", List.of(year(1, "2017 E.C.", "Grade 9", "9A"), year(2, "2018 E.C.", "Grade 10", "10D")));
		byte[] dataOnly = this.renderer.render(snapshot, new Options(Mode.DATA_ONLY, null, "01/11/2018 E.C.", "Sample Director", 3, -2));
		sample("transcript-data-only", dataOnly);
		String text = textOf(dataOnly);
		assertThat(text).contains("አበበች", "Mathematics", "73.70", "Sample Director")
			.doesNotContain("TRANSCRIPT", "Subject", "Total", "Semester", "AVE.", "School seal", "Signature", "TR-000001", "Page 1", "Date of issue");

		byte[] preview = this.renderer.render(snapshot, new Options(Mode.PREVIEW, LINK, null, null, 0, 0));
		sample("transcript-preview", preview);
		assertThat(textOf(preview)).doesNotContain("Scan to check", "Date of issue");
		assertThat(QrReader.decode(pagesOf(preview).getFirst())).isNull();
	}

	@Test
	void aReportCardOfOneTermFitsOnePageAndNamesTheTerm() throws Exception {
		List<SubjectRow> rows = new ArrayList<>();
		for (int i = 0; i < SUBJECTS.length; i++) {
			rows.add(new SubjectRow(IDS.get(i), SUBJECTS[i], List.of(Integer.toString(60 + (i * 7) % 35)), null,
					(i % 3 == 0) ? "በጣም ጥሩ ሥራ ነው። Keep it up." : null));
		}
		YearBlock block = new YearBlock(new UUID(1, 1), "2018 E.C.", "Grade 10", "10D", List.of("Semester I"), false, rows,
				List.of(summed(rows, 0, "7 / 42")), null, "A");
		DocumentSnapshot card = new DocumentSnapshot(1, "REPORT_CARD", "SAMPLE", 1, "en", "ETHIOPIAN", List.of("Sample Region", "Bureau of Education"),
				new SchoolBlock("Sample Secondary School ናሙና ትምህርት ቤት", List.of(new Area("woreda", "Sample Woreda"), new Area("zone", "Sample Zone")),
						"+000 00 000 0000", "123", null),
				new StudentBlock("አበበች ከበደ ተስፋዬ (Sample Student)", "FEMALE", "17", "S-0001", "2016 E.C.", null), null, "01/06/2018 E.C.",
				"Sample Teacher ናሙና መምህር", List.of(block), new Decision("NONE", "Grade 10"), true, "ትጉ ተማሪ ናት። A careful and kind student.", 100, 1,
				12, false, true);
		byte[] pdf = this.renderer.render(card, official());
		sample("report-card", pdf);
		assertThat(pagesOf(pdf)).hasSize(1);
		assertThat(textOf(pdf)).contains("REPORT CARD", "Semester I", "7 / 42", "አበበች", "Homeroom comment");
		assertThat(QrReader.decode(pagesOf(pdf).getFirst())).isEqualTo(LINK);
	}

	@Test
	void aReportCardWithManyCoursesAndALongCommentFlowsOntoAFurtherPage() throws Exception {
		List<SubjectRow> rows = new ArrayList<>();
		for (int i = 0; i < 34; i++) {
			rows.add(new SubjectRow(new UUID(9, i), "Course " + (i + 1) + " ኮርስ", List.of("81.5"), null,
					"Works carefully and asks good questions in every lesson. በጣም ጥሩ ሥራ ነው።"));
		}
		YearBlock block = new YearBlock(new UUID(1, 1), "2018 E.C.", "Grade 10", "10D", List.of("Semester I"), false, rows,
				List.of(new Summary("2771", "81.50", "3 / 41")), null, "A");
		DocumentSnapshot card = new DocumentSnapshot(1, "REPORT_CARD", "SAMPLE", 1, "en", "ETHIOPIAN", List.of("Sample Region", "Bureau of Education"),
				new SchoolBlock("Sample Secondary School", List.of(), "+000 00 000 0000", null, null),
				new StudentBlock("ናሙና ተማሪ", "MALE", "16", "S-0002", null, null), null, "01/06/2018 E.C.", "Sample Teacher", List.of(block),
				new Decision("NONE", "Grade 10"), true, "ትጉ ተማሪ ነው። ".repeat(40), 100, 1, 12, false, true);
		byte[] pdf = this.renderer.render(card, official());
		sample("report-card-long", pdf);
		assertThat(pagesOf(pdf).size()).isGreaterThanOrEqualTo(2);
		assertThat(textOf(pdf)).contains("REPORT CARD", "Semester I", "Mark (of 100)", "Course 34", "3 / 41", "Homeroom comment", "Parent or guardian").doesNotContain("is promoted");
	}

	@Test
	void aCharacterTheFontDoesNotHaveIsNeverPrintedAsSomethingElse() {
		DocumentFonts fonts = new DocumentFonts();
		assertThat(fonts.printable("አበበ Kebede-O'Neil 12.5 (ኣብርሃ) é")).isTrue();
		assertThat(fonts.printable("Smile 😀")).isFalse();
		assertThat(fonts.printable("محمد")).isFalse();
		assertThat(DocumentFonts.normalize("  a\tb c​\r\nd  ")).isEqualTo("a b c\nd");
	}

}
