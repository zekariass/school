package com.nemaz.school.media.infrastructure;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import com.nemaz.school.media.domain.ScanResult;
import com.nemaz.school.media.domain.ScanResult.Verdict;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The clamd protocol client against an in-process fake clamd: CLEAN, INFECTED (the EICAR answer), every kind of ERROR, the size
 * limits, timeouts and the deadline. Nothing here needs ClamAV or Docker; {@code ClamAvContainerIT} runs the same client against
 * the real thing when asked to.
 */
class ClamAvScannerTest {

	private FakeClamd server;

	@AfterEach
	void stop() {
		if (this.server != null) {
			this.server.close();
		}
	}

	private ClamAvScanner scanner(Duration timeout, Duration deadline, long maxSize) {
		return new ClamAvScanner("127.0.0.1", this.server.port(), timeout, deadline, maxSize, 1024, 2);
	}

	private ClamAvScanner scanner() {
		return scanner(Duration.ofSeconds(5), Duration.ofSeconds(20), 10_000_000);
	}

	private static ScanResult scan(ClamAvScanner scanner, byte[] content) {
		return scanner.scan(new ByteArrayInputStream(content), content.length);
	}

	private static byte[] bytes(int length) {
		byte[] data = new byte[length];
		for (int i = 0; i < length; i++) {
			data[i] = (byte) (i * 31 + 7);
		}
		return data;
	}

	@Test
	void aCleanAnswerIsCleanAndTheProtocolIsFollowedExactly() {
		this.server = FakeClamd.replying("stream: OK");
		byte[] content = bytes(5000);

		ScanResult result = scan(scanner(), content);

		assertThat(result.verdict()).isEqualTo(Verdict.CLEAN);
		FakeClamd.Session session = this.server.sessions().getFirst();
		assertThat(session.command).isEqualTo("zINSTREAM\0");
		assertThat(session.received).isEqualTo(content);
		// 1024-byte chunks, each announced by its big-endian length, and the zero-length terminator
		assertThat(session.chunkSizes).containsExactly(1024, 1024, 1024, 1024, 904);
		assertThat(session.terminated).isTrue();
	}

	@Test
	void theEicarAnswerIsInfectedWithTheSignatureAsACode() {
		this.server = FakeClamd.replying("stream: Eicar-Test-Signature FOUND");

		ScanResult result = scan(scanner(), bytes(100));

		assertThat(result.verdict()).isEqualTo(Verdict.INFECTED);
		assertThat(result.signature()).isEqualTo("Eicar-Test-Signature");
	}

	@Test
	void aSignatureIsReducedToSafeCharactersAndLength() {
		assertThat(ScanResult.infected("Win.Test/EICAR HDB-1;<b>x</b>").signature()).matches("[A-Za-z0-9._-]{1,64}");
		assertThat(ScanResult.infected("a".repeat(500)).signature()).hasSize(64);
		assertThat(ScanResult.infected("  ").signature()).isEqualTo("unknown");
		assertThat(ScanResult.infected(null).signature()).isEqualTo("unknown");
	}

	@Test
	void aScannerErrorIsAnErrorNeverAPass() {
		this.server = FakeClamd.replying("stream: lstat() failed ERROR");

		ScanResult result = scan(scanner(), bytes(100));

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isTrue();
		assertThat(result.errorCode()).isEqualTo("scanner_error");
	}

	@Test
	void clamdsOwnSizeLimitIsAPermanentError() {
		this.server = FakeClamd.replying("INSTREAM size limit exceeded. ERROR");

		ScanResult result = scan(scanner(), bytes(100));

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isFalse();
		assertThat(result.errorCode()).isEqualTo("scanner_size_limit");
	}

	@Test
	void aFileOverOurLimitIsRefusedWithoutConnecting() {
		this.server = FakeClamd.replying("stream: OK");

		ScanResult result = scan(scanner(Duration.ofSeconds(5), Duration.ofSeconds(20), 1000), bytes(5000));

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isFalse();
		assertThat(result.errorCode()).isEqualTo("size_limit");
		assertThat(this.server.sessions()).isEmpty();
	}

	@Test
	void aStreamLongerThanDeclaredIsNotTrusted() {
		this.server = FakeClamd.replying("stream: OK");
		byte[] content = bytes(3000);

		ScanResult result = scanner().scan(new ByteArrayInputStream(content), 2000);

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.errorCode()).isEqualTo("size_changed");
	}

	@Test
	void aStreamShorterThanDeclaredIsNotTrusted() {
		this.server = FakeClamd.replying("stream: OK");
		byte[] content = bytes(1500);

		ScanResult result = scanner().scan(new ByteArrayInputStream(content), 4000);

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.errorCode()).isEqualTo("size_changed");
	}

	@Test
	void anUnexpectedAnswerIsAnError() {
		this.server = FakeClamd.replying("hello there");
		assertThat(scan(scanner(), bytes(10)).errorCode()).isEqualTo("unexpected_reply");

		this.server.close();
		this.server = FakeClamd.replying("stream: OK and more");
		assertThat(scan(scanner(), bytes(10)).verdict()).isEqualTo(Verdict.ERROR);

		this.server.close();
		this.server = FakeClamd.replying("OK");
		assertThat(scan(scanner(), bytes(10)).verdict()).isEqualTo(Verdict.ERROR);
	}

	@Test
	void aConnectionClosedWithoutAnAnswerIsAnError() {
		this.server = FakeClamd.hangingUp();

		ScanResult result = scan(scanner(), bytes(10));

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isTrue();
		// depending on timing the peer's close shows up as an empty answer or as a reset connection: never as a pass
		assertThat(result.errorCode()).isIn("no_reply", "unreachable");
	}

	@Test
	void anUnreachableScannerIsAnErrorThatCanBeRetried() throws IOException {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		ClamAvScanner scanner = new ClamAvScanner("127.0.0.1", closedPort, Duration.ofSeconds(2), Duration.ofSeconds(5), 1000000,
				1024, 1);

		ScanResult result = scan(scanner, bytes(10));

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isTrue();
		assertThat(result.errorCode()).isEqualTo("unreachable");
		assertThat(scanner.reachable()).isFalse();
	}

	@Test
	void aScannerThatNeverAnswersTimesOut() {
		this.server = FakeClamd.silent();
		long start = System.nanoTime();

		ScanResult result = scan(scanner(Duration.ofMillis(500), Duration.ofSeconds(20), 1000000), bytes(10));

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.retryable()).isTrue();
		assertThat(result.errorCode()).isEqualTo("timeout");
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(10));
	}

	@Test
	void aScannerThatStopsReadingIsCutOffAtTheDeadline() {
		this.server = FakeClamd.notReading();
		byte[] content = bytes(40_000_000);
		long start = System.nanoTime();

		// the socket buffers fill up, the write blocks, and the watchdog closes the connection at the deadline
		ScanResult result = scanner(Duration.ofSeconds(30), Duration.ofSeconds(1), 100_000_000).scan(new ByteArrayInputStream(content),
				content.length);

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.errorCode()).isEqualTo("timeout");
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(15));
	}

	@Test
	void aFailingSourceIsAnErrorNotAPass() {
		this.server = FakeClamd.replying("stream: OK");
		InputStream broken = new InputStream() {
			@Override
			public int read() throws IOException {
				throw new IOException("storage went away");
			}
		};

		ScanResult result = scanner().scan(broken, 100);

		assertThat(result.verdict()).isEqualTo(Verdict.ERROR);
		assertThat(result.errorCode()).isEqualTo("read_failed");
	}

	@Test
	void pingTellsWhetherTheScannerAnswers() {
		this.server = FakeClamd.replying("stream: OK");
		assertThat(scanner().reachable()).isTrue();
		this.server.close();
		this.server = FakeClamd.hangingUp();
		assertThat(scanner().reachable()).isFalse();
	}

	@Test
	void theScannerNeverLogsOrReturnsRawScannerText() {
		this.server = FakeClamd.replying("stream: top-secret-file-name.pdf is evil ERROR");

		ScanResult result = scan(scanner(), bytes(10));

		assertThat(result.toString()).doesNotContain("top-secret");
	}

	@Test
	void aBlankHostIsRefusedAtStartup() {
		org.assertj.core.api.Assertions.assertThatThrownBy(
				() -> new ClamAvScanner(" ", 3310, Duration.ofSeconds(1), Duration.ofSeconds(1), 1000, 1024, 1))
			.isInstanceOf(IllegalStateException.class)
			.hasMessageContaining("SCHOOL_MEDIA_SCANNER_CLAMAV_HOST");
	}

	// --- a fake clamd ------------------------------------------------------------------

	/** A TCP server speaking just enough of clamd: it records what it received and answers as scripted. */
	static final class FakeClamd implements AutoCloseable {

		static final class Session {

			String command;

			byte[] received = new byte[0];

			final List<Integer> chunkSizes = new ArrayList<>();

			boolean terminated;

		}

		private enum Mode {

			REPLY, HANG_UP, SILENT, NOT_READING

		}

		private final ServerSocket server;

		private final Mode mode;

		private final String reply;

		private final List<Session> sessions = new CopyOnWriteArrayList<>();

		private final List<Socket> open = new CopyOnWriteArrayList<>();

		private final AtomicInteger connections = new AtomicInteger();

		private FakeClamd(Mode mode, String reply) {
			this.mode = mode;
			this.reply = reply;
			try {
				this.server = new ServerSocket(0, 50, java.net.InetAddress.getLoopbackAddress());
			}
			catch (IOException ex) {
				throw new IllegalStateException(ex);
			}
			Thread acceptor = new Thread(this::acceptLoop, "fake-clamd");
			acceptor.setDaemon(true);
			acceptor.start();
		}

		static FakeClamd replying(String reply) {
			return new FakeClamd(Mode.REPLY, reply);
		}

		static FakeClamd hangingUp() {
			return new FakeClamd(Mode.HANG_UP, null);
		}

		static FakeClamd silent() {
			return new FakeClamd(Mode.SILENT, null);
		}

		static FakeClamd notReading() {
			return new FakeClamd(Mode.NOT_READING, null);
		}

		int port() {
			return this.server.getLocalPort();
		}

		List<Session> sessions() {
			return this.sessions;
		}

		private void acceptLoop() {
			while (!this.server.isClosed()) {
				try {
					Socket socket = this.server.accept();
					this.open.add(socket);
					this.connections.incrementAndGet();
					Thread handler = new Thread(() -> handle(socket), "fake-clamd-conn");
					handler.setDaemon(true);
					handler.start();
				}
				catch (IOException ex) {
					return;
				}
			}
		}

		private void handle(Socket socket) {
			try (socket) {
				if (this.mode == Mode.HANG_UP) {
					return;
				}
				if (this.mode == Mode.NOT_READING) {
					Thread.sleep(60_000);
					return;
				}
				DataInputStream in = new DataInputStream(socket.getInputStream());
				OutputStream out = socket.getOutputStream();
				Session session = new Session();
				session.command = readCommand(in);
				if ("zPING\0".equals(session.command)) {
					write(out, "PONG");
					return;
				}
				this.sessions.add(session);
				ByteArrayOutputStream body = new ByteArrayOutputStream();
				while (true) {
					int length;
					try {
						length = in.readInt();
					}
					catch (IOException ex) {
						break;
					}
					if (length == 0) {
						session.terminated = true;
						break;
					}
					session.chunkSizes.add(length);
					body.write(in.readNBytes(length));
				}
				session.received = body.toByteArray();
				if (this.mode == Mode.SILENT) {
					Thread.sleep(60_000);
					return;
				}
				write(out, this.reply);
			}
			catch (IOException | InterruptedException ex) {
				// the client went away: nothing to answer
			}
		}

		private static String readCommand(DataInputStream in) throws IOException {
			StringBuilder command = new StringBuilder();
			int b;
			while ((b = in.read()) >= 0) {
				command.append((char) b);
				if (b == 0) {
					break;
				}
			}
			return command.toString();
		}

		private static void write(OutputStream out, String text) throws IOException {
			out.write((text + "\0").getBytes(StandardCharsets.US_ASCII));
			out.flush();
		}

		@Override
		public void close() {
			try {
				this.server.close();
			}
			catch (IOException ex) {
				// closing
			}
			this.open.forEach((socket) -> {
				try {
					socket.close();
				}
				catch (IOException ex) {
					// closing
				}
			});
		}

	}

	@SuppressWarnings("unused")
	private static Function<byte[], byte[]> identity() {
		return Function.identity();
	}

}
