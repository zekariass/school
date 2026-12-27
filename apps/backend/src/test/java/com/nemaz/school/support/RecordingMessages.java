package com.nemaz.school.support;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingDeque;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.LinkedBlockingDeque;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.nemaz.school.system.EmailMessage;
import com.nemaz.school.system.EmailResult;
import com.nemaz.school.system.EmailSender;
import com.nemaz.school.system.SmsSender;

/**
 * Captures SMS and email sent by the application (delivery is asynchronous, so tests await). E-mail can be scripted:
 * {@link #script} makes the next attempts fail the way a provider can, {@link #setConfigured} plays "provider = none"; always call
 * {@link #resetEmail} afterwards (the instance is shared by every test of the context).
 */
public class RecordingMessages implements SmsSender, EmailSender {

	private static final Pattern CODE = Pattern.compile("\\b(\\d{6})\\b");

	private final Map<String, BlockingDeque<String>> inbox = new ConcurrentHashMap<>();

	private final List<EmailMessage> emails = new CopyOnWriteArrayList<>();

	private final Deque<EmailResult> scripted = new ArrayDeque<>();

	private volatile boolean configured = true;

	@Override
	public void send(String phoneE164, String text) {
		box(phoneE164).add(text);
	}

	@Override
	public EmailResult deliver(EmailMessage message) {
		EmailResult scriptedResult;
		synchronized (this.scripted) {
			scriptedResult = this.scripted.poll();
		}
		if (scriptedResult != null && !scriptedResult.sent()) {
			return scriptedResult;
		}
		this.emails.add(message);
		box(message.to()).add(message.subject() + "\n" + message.text());
		return EmailResult.sent("recorded");
	}

	@Override
	public boolean configured() {
		return this.configured;
	}

	/** The next attempts get these results, in order (then everything succeeds again). */
	public void script(EmailResult... results) {
		synchronized (this.scripted) {
			this.scripted.addAll(List.of(results));
		}
	}

	public void setConfigured(boolean configured) {
		this.configured = configured;
	}

	public void resetEmail() {
		synchronized (this.scripted) {
			this.scripted.clear();
		}
		this.configured = true;
	}

	/** Every e-mail delivered so far (text and HTML), oldest first. */
	public List<EmailMessage> emailsTo(String address) {
		return this.emails.stream().filter((m) -> address.equalsIgnoreCase(m.to())).toList();
	}

	public int emailCount() {
		return this.emails.size();
	}

	/** The next message to {@code destination}, waiting up to 5 seconds. */
	public String awaitMessage(String destination) {
		try {
			String message = box(destination).poll(5, TimeUnit.SECONDS);
			if (message == null) {
				throw new AssertionError("No message delivered to " + destination);
			}
			return message;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	/** The 6-digit code of the next message to {@code destination}. */
	public String awaitCode(String destination) {
		Matcher matcher = CODE.matcher(awaitMessage(destination));
		if (!matcher.find()) {
			throw new AssertionError("No code in message to " + destination);
		}
		return matcher.group(1);
	}

	/** True when nothing reaches {@code destination} within {@code wait}. */
	public boolean nothingDelivered(String destination, Duration wait) {
		try {
			return box(destination).poll(wait.toMillis(), TimeUnit.MILLISECONDS) == null;
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
			throw new AssertionError(ex);
		}
	}

	private BlockingDeque<String> box(String destination) {
		return this.inbox.computeIfAbsent(destination, (d) -> new LinkedBlockingDeque<>());
	}

}
