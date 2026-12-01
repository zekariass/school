package com.nemaz.school.media.infrastructure;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nemaz.school.media.domain.MalwareScanner;
import com.nemaz.school.media.domain.ScanResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * {@link MalwareScanner} over the clamd TCP protocol ({@code zINSTREAM}, null-terminated commands): the file is streamed in
 * length-prefixed chunks and the answer is {@code stream: OK}, {@code stream: <Signature> FOUND} or an {@code ERROR}. One
 * short-lived socket per scan (no pool to go stale behind a restarting clamd); at most {@code maxConcurrent} scans at a time.
 *
 * <p>
 * Fail closed: anything but a complete {@code stream: OK} is an {@link ScanResult#error} or an infection. A stream that is
 * longer or shorter than the declared size, a refused size, a timeout, a reset connection and an unknown reply are errors, never
 * CLEAN. The reply text is never logged or kept; an infection keeps only a sanitized signature code. A watchdog closes the socket
 * at the overall {@code deadline}, so a clamd that stops reading cannot hold a thread forever.
 */
public class ClamAvScanner implements MalwareScanner {

	private static final Logger log = LoggerFactory.getLogger(ClamAvScanner.class);

	static final String ID = "clamav";

	private static final byte[] INSTREAM = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);

	private static final byte[] PING = "zPING\0".getBytes(StandardCharsets.US_ASCII);

	private static final Pattern FOUND = Pattern.compile("^stream: (.{1,200}) FOUND$");

	private static final int MAX_REPLY = 1024;

	private static final ScheduledExecutorService WATCHDOG = Executors.newSingleThreadScheduledExecutor((task) -> {
		Thread thread = new Thread(task, "clamav-watchdog");
		thread.setDaemon(true);
		return thread;
	});

	private final String host;

	private final int port;

	private final int timeoutMillis;

	private final Duration deadline;

	private final long maxSize;

	private final int chunkSize;

	private final Semaphore permits;

	public ClamAvScanner(String host, int port, Duration timeout, Duration deadline, long maxSize, int chunkSize,
			int maxConcurrent) {
		if (host == null || host.isBlank()) {
			throw new IllegalStateException("The ClamAV scanner is not configured: school.media.scanner.clamav.host "
					+ "(SCHOOL_MEDIA_SCANNER_CLAMAV_HOST) is required");
		}
		this.host = host.strip();
		this.port = port;
		this.timeoutMillis = (int) Math.min(Integer.MAX_VALUE, Math.max(1, timeout.toMillis()));
		this.deadline = deadline;
		this.maxSize = maxSize;
		this.chunkSize = Math.max(1024, chunkSize);
		this.permits = new Semaphore(Math.max(1, maxConcurrent));
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public ScanResult scan(InputStream content, long sizeBytes) {
		if (sizeBytes > this.maxSize) {
			return ScanResult.error("size_limit", false);
		}
		boolean acquired = false;
		try {
			acquired = this.permits.tryAcquire(this.deadline.toMillis(), TimeUnit.MILLISECONDS);
			if (!acquired) {
				return ScanResult.error("scanner_busy", true);
			}
			return stream(content, sizeBytes);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			return ScanResult.error("interrupted", true);
		}
		finally {
			if (acquired) {
				this.permits.release();
			}
		}
	}

	private ScanResult stream(InputStream content, long sizeBytes) {
		AtomicBoolean timedOut = new AtomicBoolean();
		try (Socket socket = new Socket()) {
			ScheduledFuture<?> watchdog = WATCHDOG.schedule(() -> {
				timedOut.set(true);
				closeQuietly(socket);
			}, this.deadline.toMillis(), TimeUnit.MILLISECONDS);
			try {
				socket.connect(new InetSocketAddress(this.host, this.port), this.timeoutMillis);
				socket.setSoTimeout(this.timeoutMillis);
				return converse(socket, content, sizeBytes);
			}
			finally {
				watchdog.cancel(false);
			}
		}
		catch (SocketTimeoutException ex) {
			return ScanResult.error("timeout", true);
		}
		catch (IOException ex) {
			// connection refused, reset, closed by the watchdog: the scanner did not give an answer
			log.warn("ClamAV scan failed: {}", ex.getClass().getSimpleName());
			return ScanResult.error(timedOut.get() ? "timeout" : "unreachable", true);
		}
	}

	private ScanResult converse(Socket socket, InputStream content, long sizeBytes) throws IOException {
		OutputStream out = socket.getOutputStream();
		out.write(INSTREAM);
		byte[] frame = new byte[4 + this.chunkSize];
		long sent = 0;
		boolean writeFailed = false;
		while (true) {
			int read;
			try {
				read = content.read(frame, 4, this.chunkSize);
			}
			catch (IOException ex) {
				// the object store failed, not the scanner
				return ScanResult.error("read_failed", true);
			}
			if (read < 0) {
				break;
			}
			if (read == 0) {
				continue;
			}
			sent += read;
			if (sent > this.maxSize || sent > sizeBytes) {
				return ScanResult.error(sent > sizeBytes ? "size_changed" : "size_limit", false);
			}
			frame[0] = (byte) (read >>> 24);
			frame[1] = (byte) (read >>> 16);
			frame[2] = (byte) (read >>> 8);
			frame[3] = (byte) read;
			try {
				out.write(frame, 0, 4 + read);
			}
			catch (IOException ex) {
				// clamd may have answered and hung up (for example "INSTREAM size limit exceeded"): read what it said
				writeFailed = true;
				break;
			}
		}
		if (!writeFailed) {
			if (sent != sizeBytes) {
				return ScanResult.error("size_changed", false);
			}
			out.write(new byte[] { 0, 0, 0, 0 });
			out.flush();
		}
		ScanResult result = interpret(readReply(socket.getInputStream()));
		if (writeFailed && result.isClean()) {
			// cannot happen with a well-behaved clamd; never trust a verdict on a stream that was not fully sent
			return ScanResult.error("incomplete_stream", true);
		}
		return result;
	}

	/** The reply up to its terminating NUL (or the end of the stream); {@code null} when clamd said nothing. */
	private static String readReply(InputStream in) throws IOException {
		ByteArrayOutputStream reply = new ByteArrayOutputStream();
		int b;
		while ((b = in.read()) > 0 && reply.size() < MAX_REPLY) {
			reply.write(b);
		}
		if (b > 0) {
			return null;
		}
		return (reply.size() == 0) ? null : reply.toString(StandardCharsets.US_ASCII).strip();
	}

	/** Maps clamd's reply to a result. Only an exact {@code stream: OK} is clean. */
	static ScanResult interpret(String reply) {
		if (reply == null) {
			return ScanResult.error("no_reply", true);
		}
		if (reply.equals("stream: OK")) {
			return ScanResult.clean();
		}
		Matcher found = FOUND.matcher(reply);
		if (found.matches()) {
			return ScanResult.infected(found.group(1));
		}
		if (reply.endsWith("ERROR")) {
			// "INSTREAM size limit exceeded. ERROR": the file is larger than clamd's StreamMaxLength, so trying again cannot help
			return ScanResult.error(reply.contains("size limit") ? "scanner_size_limit" : "scanner_error",
					!reply.contains("size limit"));
		}
		return ScanResult.error("unexpected_reply", true);
	}

	@Override
	public boolean reachable() {
		try (Socket socket = new Socket()) {
			socket.connect(new InetSocketAddress(this.host, this.port), this.timeoutMillis);
			socket.setSoTimeout(this.timeoutMillis);
			socket.getOutputStream().write(PING);
			socket.getOutputStream().flush();
			return "PONG".equals(readReply(socket.getInputStream()));
		}
		catch (IOException ex) {
			return false;
		}
	}

	private static void closeQuietly(Socket socket) {
		try {
			socket.close();
		}
		catch (IOException ex) {
			// nothing to do
		}
	}

}
