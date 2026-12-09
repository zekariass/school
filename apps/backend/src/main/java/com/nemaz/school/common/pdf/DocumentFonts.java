package com.nemaz.school.common.pdf;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.text.Normalizer;

import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * The fonts of printed documents: Noto Sans Ethiopic (SIL Open Font License 1.1, its text beside the files), which holds the
 * Ethiopic script and basic Latin. Ge'ez is a syllabary: each syllable is one precomposed character, written left to right with
 * no reordering and no ligatures, so a PDF needs no shaping engine, only the glyphs. A character the font does not have is
 * never replaced or dropped on an official document: {@link #printable} says no and the document is not issued.
 */
@Component
public class DocumentFonts {

	private static final String DIRECTORY = "fonts/noto-sans-ethiopic/";

	private final byte[] regular;

	private final byte[] bold;

	private final CmapLookup glyphs;

	public DocumentFonts() {
		this.regular = read(DIRECTORY + "NotoSansEthiopic-Regular.ttf");
		this.bold = read(DIRECTORY + "NotoSansEthiopic-Bold.ttf");
		try {
			// kept open for the life of the application: the lookup reads from it
			TrueTypeFont font = new TTFParser().parse(new RandomAccessReadBuffer(this.regular));
			this.glyphs = font.getUnicodeCmapLookup();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	private static byte[] read(String path) {
		try (InputStream in = new ClassPathResource(path).getInputStream()) {
			return in.readAllBytes();
		}
		catch (IOException ex) {
			throw new UncheckedIOException(ex);
		}
	}

	public byte[] regular() {
		return this.regular;
	}

	public byte[] bold() {
		return this.bold;
	}

	/** The text as it is printed: composed (NFC), every kind of white space as one space, line breaks kept. */
	public static String normalize(String text) {
		if (text == null) {
			return null;
		}
		String composed = Normalizer.normalize(text, Normalizer.Form.NFC).replace("\r\n", "\n").replace('\r', '\n');
		StringBuilder out = new StringBuilder(composed.length());
		composed.codePoints().forEach((cp) -> {
			if (cp == '\n') {
				out.append('\n');
			}
			else if (Character.isWhitespace(cp) || Character.isSpaceChar(cp)) {
				out.append(' ');
			}
			else if (!Character.isISOControl(cp) && Character.getType(cp) != Character.FORMAT) {
				out.appendCodePoint(cp);
			}
		});
		return out.toString().strip();
	}

	/** True when every character of the (normalized) text has a glyph. */
	public synchronized boolean printable(String text) {
		if (text == null) {
			return true;
		}
		return text.codePoints().filter((cp) -> cp != '\n').allMatch((cp) -> this.glyphs.getGlyphId(cp) > 0);
	}

}
