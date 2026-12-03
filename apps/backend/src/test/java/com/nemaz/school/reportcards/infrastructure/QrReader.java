package com.nemaz.school.reportcards.infrastructure;

import java.awt.image.BufferedImage;
import java.util.Map;

import com.google.zxing.BinaryBitmap;
import com.google.zxing.DecodeHintType;
import com.google.zxing.NotFoundException;
import com.google.zxing.RGBLuminanceSource;
import com.google.zxing.ReaderException;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.qrcode.QRCodeReader;

/** Reads the QR code of a rendered page, as a phone would (tests). */
public final class QrReader {

	private QrReader() {
	}

	/** The content of the page's QR code, or null when the page has none. */
	public static String decode(BufferedImage page) {
		// the code sits in the bottom right corner: looking there only keeps the table out of the detector's way
		int x = page.getWidth() * 2 / 3;
		int y = page.getHeight() * 3 / 4;
		int width = page.getWidth() - x;
		int height = page.getHeight() - y;
		int[] pixels = page.getRGB(x, y, width, height, null, 0, width);
		BinaryBitmap bitmap = new BinaryBitmap(new HybridBinarizer(new RGBLuminanceSource(width, height, pixels)));
		try {
			return new QRCodeReader().decode(bitmap, Map.of(DecodeHintType.TRY_HARDER, true)).getText();
		}
		catch (NotFoundException ex) {
			return null;
		}
		catch (ReaderException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
