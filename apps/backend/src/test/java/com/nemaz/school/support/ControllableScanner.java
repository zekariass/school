package com.nemaz.school.support;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

import com.nemaz.school.media.domain.MalwareScanner;
import com.nemaz.school.media.domain.ScanResult;

/**
 * The malware scanner of the integration tests (replaces the configured adapter, like {@link RecordingPushSender} does for pushes).
 * By default it behaves like a healthy scanner: it reads the whole file, answers INFECTED when the content contains
 * {@link #MALWARE} (a made-up marker, not a real signature) and CLEAN otherwise. A test can make it fail instead with
 * {@link #failWith}; it must call {@link #reset()} in an {@code @AfterEach} so the next test class finds a healthy scanner.
 */
public class ControllableScanner implements MalwareScanner {

	/** Content containing these bytes is "infected" for this scanner; the signature it reports is {@link #SIGNATURE}. */
	public static final String MALWARE = "u11-fake-malware-marker";

	public static final String SIGNATURE = "Test.Fake-Signature.U11";

	private volatile ScanResult failure;

	private volatile boolean up = true;

	private volatile Runnable duringScan;

	private final AtomicInteger scans = new AtomicInteger();

	@Override
	public String id() {
		return "test";
	}

	@Override
	public ScanResult scan(InputStream content, long sizeBytes) {
		this.scans.incrementAndGet();
		byte[] bytes;
		try {
			bytes = content.readAllBytes();
		}
		catch (IOException ex) {
			return ScanResult.error("read_failed", true);
		}
		Runnable hook = this.duringScan;
		if (hook != null) {
			hook.run();
		}
		ScanResult forced = this.failure;
		if (forced != null) {
			return forced;
		}
		return new String(bytes, StandardCharsets.ISO_8859_1).contains(MALWARE) ? ScanResult.infected(SIGNATURE)
				: ScanResult.clean();
	}

	@Override
	public boolean reachable() {
		return this.up;
	}

	/** Every scan answers {@code result} (for example {@code ScanResult.error("timeout", true)}) until {@link #reset()}. */
	public void failWith(ScanResult result) {
		this.failure = result;
		this.up = false;
	}

	/** Runs {@code action} in the middle of every scan (after the content was read), for example to take the file's lease away. */
	public void duringScan(Runnable action) {
		this.duringScan = action;
	}

	public int scans() {
		return this.scans.get();
	}

	public void reset() {
		this.failure = null;
		this.duringScan = null;
		this.up = true;
	}

}
