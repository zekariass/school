package com.nemaz.school.common.pdf;

import java.awt.Color;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.EncodeHintType;
import com.google.zxing.WriterException;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.util.Matrix;

/**
 * Drawing on one page with the origin at the top left. Two kinds of marks: the <b>form</b> (lines, boxes, labels), which a
 * data-only print onto pre-printed stationery leaves out, and the <b>data</b> (what the system filled in), always drawn.
 */
public final class PdfCanvas {

	public static final float ASCENT = 0.82f;

	public static final float LEADING = 1.28f;

	public enum Align {

		LEFT, CENTER, RIGHT

	}

	private final PDPageContentStream stream;

	private final float pageHeight;

	private final boolean dataOnly;

	final PDFont regular;

	final PDFont bold;

	public PdfCanvas(PDPageContentStream stream, float pageHeight, boolean dataOnly, PDFont regular, PDFont bold) {
		this.stream = stream;
		this.pageHeight = pageHeight;
		this.dataOnly = dataOnly;
		this.regular = regular;
		this.bold = bold;
	}

	public static float width(PDFont font, float size, String text) throws IOException {
		return font.getStringWidth(text) / 1000f * size;
	}

	/** One line; {@code x} is the left, centre or right edge according to {@code align}. */
	private void draw(float x, float baseline, PDFont font, float size, Align align, String text) throws IOException {
		if (text == null || text.isEmpty()) {
			return;
		}
		float left = switch (align) {
			case LEFT -> x;
			case CENTER -> x - width(font, size, text) / 2f;
			case RIGHT -> x - width(font, size, text);
		};
		this.stream.beginText();
		this.stream.setFont(font, size);
		this.stream.newLineAtOffset(left, this.pageHeight - baseline);
		this.stream.showText(text);
		this.stream.endText();
	}

	public void label(float x, float baseline, PDFont font, float size, Align align, String text) throws IOException {
		if (!this.dataOnly) {
			draw(x, baseline, font, size, align, text);
		}
	}

	public void value(float x, float baseline, PDFont font, float size, Align align, String text) throws IOException {
		draw(x, baseline, font, size, align, text);
	}

	public void line(float x1, float y1, float x2, float y2, float weight) throws IOException {
		if (this.dataOnly) {
			return;
		}
		this.stream.setLineWidth(weight);
		this.stream.moveTo(x1, this.pageHeight - y1);
		this.stream.lineTo(x2, this.pageHeight - y2);
		this.stream.stroke();
	}

	public void dotted(float x1, float y, float x2) throws IOException {
		if (this.dataOnly) {
			return;
		}
		this.stream.setLineDashPattern(new float[] { 1f, 2f }, 0);
		line(x1, y, x2, y, 0.5f);
		this.stream.setLineDashPattern(new float[0], 0);
	}

	public void box(float x, float y, float w, float h, float weight) throws IOException {
		if (this.dataOnly) {
			return;
		}
		this.stream.setLineWidth(weight);
		this.stream.addRect(x, this.pageHeight - y - h, w, h);
		this.stream.stroke();
	}

	public void dashedBox(float x, float y, float w, float h) throws IOException {
		if (this.dataOnly) {
			return;
		}
		this.stream.setLineDashPattern(new float[] { 3f, 3f }, 0);
		box(x, y, w, h, 0.6f);
		this.stream.setLineDashPattern(new float[0], 0);
	}

	/**
	 * The lines of {@code text} no wider than {@code maxWidth}: broken at spaces and Ethiopic word spaces, and inside a word only
	 * when the word alone is too wide. Line breaks of the text are kept. Nothing is ever cut off.
	 */
	public static List<String> wrap(PDFont font, float size, String text, float maxWidth) throws IOException {
		List<String> lines = new ArrayList<>();
		if (text == null || text.isEmpty()) {
			return lines;
		}
		for (String paragraph : text.split("\n")) {
			StringBuilder line = new StringBuilder();
			for (String word : paragraph.split("(?<=[ ፡])")) {
				if (width(font, size, (line + word).stripTrailing()) <= maxWidth) {
					line.append(word);
					continue;
				}
				if (!line.isEmpty()) {
					lines.add(line.toString().stripTrailing());
					line.setLength(0);
				}
				for (int offset = 0; offset < word.length();) {
					int cp = word.codePointAt(offset);
					if (!line.isEmpty() && width(font, size, (line + Character.toString(cp)).stripTrailing()) > maxWidth) {
						lines.add(line.toString().stripTrailing());
						line.setLength(0);
					}
					line.appendCodePoint(cp);
					offset += Character.charCount(cp);
				}
			}
			if (!line.isEmpty()) {
				lines.add(line.toString().stripTrailing());
			}
		}
		return lines;
	}

	/** Text fitted into a width: one line at the largest size from {@code size} to {@code min}, else wrapped at {@code min}. */
	public record Fitted(float size, List<String> lines) {

		public float height() {
			return Math.max(1, this.lines.size()) * this.size * LEADING;
		}

	}

	public static Fitted fit(PDFont font, float size, float min, String text, float maxWidth) throws IOException {
		if (text == null || text.isEmpty()) {
			return new Fitted(size, List.of());
		}
		if (text.indexOf('\n') < 0) {
			for (float s = size; s >= min; s -= 0.5f) {
				if (width(font, s, text) <= maxWidth) {
					return new Fitted(s, List.of(text));
				}
			}
		}
		return new Fitted(min, wrap(font, min, text, maxWidth));
	}

	/** Fitted text in a cell, vertically centred. */
	public void cell(Fitted fitted, PDFont font, float x, float y, float w, float h, Align align, boolean form) throws IOException {
		float top = y + (h - fitted.height()) / 2f;
		float anchor = switch (align) {
			case LEFT -> x + 3;
			case CENTER -> x + w / 2f;
			case RIGHT -> x + w - 3;
		};
		float baseline = top + fitted.size() * ASCENT + fitted.size() * (LEADING - 1) / 2f;
		for (String line : fitted.lines()) {
			if (form) {
				label(anchor, baseline, font, fitted.size(), align, line);
			}
			else {
				value(anchor, baseline, font, fitted.size(), align, line);
			}
			baseline += fitted.size() * LEADING;
		}
	}

	/** The QR code of {@code content} as filled squares, {@code size} points wide. */
	public void qr(String content, float x, float y, float size) throws IOException {
		BitMatrix matrix;
		try {
			matrix = new QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, 0, 0,
					java.util.Map.of(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M, EncodeHintType.MARGIN, 0));
		}
		catch (WriterException ex) {
			throw new IllegalStateException("The verification link could not be encoded", ex);
		}
		float module = size / matrix.getWidth();
		this.stream.setNonStrokingColor(Color.BLACK);
		for (int row = 0; row < matrix.getHeight(); row++) {
			for (int column = 0; column < matrix.getWidth(); column++) {
				if (matrix.get(column, row)) {
					this.stream.addRect(x + column * module, this.pageHeight - y - (row + 1) * module, module, module);
				}
			}
		}
		this.stream.fill();
	}

	/** A large diagonal grey mark across the page. */
	public void watermark(String text, float pageWidth) throws IOException {
		float size = 40;
		float length = width(this.bold, size, text);
		if (length > pageWidth) {
			size = size * pageWidth / length;
			length = pageWidth;
		}
		this.stream.saveGraphicsState();
		this.stream.setNonStrokingColor(new Color(200, 200, 200));
		this.stream.beginText();
		this.stream.setFont(this.bold, size);
		double angle = Math.toRadians(45);
		float x = (float) (pageWidth / 2f - Math.cos(angle) * length / 2f);
		float y = (float) (this.pageHeight / 2f - Math.sin(angle) * length / 2f);
		this.stream.setTextMatrix(Matrix.getRotateInstance(angle, x, y));
		this.stream.showText(text);
		this.stream.endText();
		this.stream.restoreGraphicsState();
	}

}
