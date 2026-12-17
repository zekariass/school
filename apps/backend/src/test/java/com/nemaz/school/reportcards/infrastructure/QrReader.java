package com.nemaz.school.reportcards.infrastructure;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.google.zxing.Binarizer;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.LuminanceSource;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.GlobalHistogramBinarizer;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

/**
 * Reads the QR code of a rendered page, as a phone would (tests).
 * <p>
 * A page is rasterised with anti-aliasing and a module of the code is not a whole number of pixels, so now and then (about one random
 * token in a thousand) the detector finds the code but the first read ends in a checksum or format error: the sampling grid fell half a
 * pixel off in a way that the error correction cannot repair. A phone simply reads the next camera frame; here the same image is read
 * again with other binarizers and at other scales, which are different views of the same pixels. The content that comes out must still
 * be the link the code holds: nothing is accepted that does not decode and check its own error correction, and a page with no code at
 * all is still {@code null}.
 */
public final class QrReader {

	private static final Map<DecodeHintType, Object> HINTS = Map.of(DecodeHintType.TRY_HARDER, true);

	/** The ways the same pixels are looked at, in order: first as they are, then smoothed or enlarged. */
	private static final List<Function<BufferedImage, BufferedImage>> VIEWS = List.of(Function.identity(), (image) -> scale(image, 2), (image) -> scale(image, 3),
			(image) -> scale(image, 4));

	private QrReader() {
	}

	/** The content of the page's QR code, or null when the page has none. */
	public static String decode(BufferedImage page) {
		// the code sits in the bottom right corner: looking there only keeps the table out of the detector's way
		int x = page.getWidth() * 2 / 3;
		int y = page.getHeight() * 3 / 4;
		BufferedImage corner = page.getSubimage(x, y, page.getWidth() - x, page.getHeight() - y);
		ReaderException failure = null;
		for (Function<BufferedImage, BufferedImage> view : VIEWS) {
			BufferedImage image = view.apply(corner);
			int width = image.getWidth();
			int height = image.getHeight();
			int[] pixels = image.getRGB(0, 0, width, height, null, 0, width);
			LuminanceSource source = new RGBLuminanceSource(width, height, pixels);
			for (Binarizer binarizer : new Binarizer[] { new HybridBinarizer(source), new GlobalHistogramBinarizer(source) }) {
				try {
					return new QRCodeReader().decode(new BinaryBitmap(binarizer), HINTS).getText();
				}
				catch (NotFoundException ex) {
					// no code in this view: another view may still have it
					failure = (failure == null) ? ex : failure;
				}
				catch (ReaderException ex) {
					// a code that was found but not read: a worse failure than none found, kept for the report
					failure = (failure instanceof NotFoundException || failure == null) ? ex : failure;
				}
			}
		}
		if (failure instanceof NotFoundException || failure == null) {
			return null;
		}
		throw new IllegalStateException(failure);
	}

	/** The image enlarged by a whole factor with smooth (bicubic) interpolation. */
	private static BufferedImage scale(BufferedImage image, int factor) {
		BufferedImage scaled = new BufferedImage(image.getWidth() * factor, image.getHeight() * factor, BufferedImage.TYPE_INT_RGB);
		java.awt.Graphics2D graphics = scaled.createGraphics();
		try {
			graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
			graphics.drawImage(image, 0, 0, scaled.getWidth(), scaled.getHeight(), null);
		}
		finally {
			graphics.dispose();
		}
		return scaled;
	}

}
