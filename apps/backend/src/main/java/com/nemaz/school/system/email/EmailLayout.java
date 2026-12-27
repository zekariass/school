package com.nemaz.school.system.email;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The one layout of every e-mail: a header with the product name, the paragraphs of the message, a footer. Inline styles only, no
 * remote images, no web fonts, no tracking pixel, no script. Every value reaches the HTML through {@link #escape}; a link is only
 * made from an {@code http(s)://} address found in the (already escaped) text.
 */
final class EmailLayout {

	private static final Pattern URL = Pattern.compile("https?://[^\\s<>\"']+");

	private static final String TEXT = "#1f2430";

	private static final String MUTED = "#5f6577";

	private static final String BRAND = "#5b21b6";

	private EmailLayout() {
	}

	static String escape(String value) {
		if (value == null) {
			return "";
		}
		StringBuilder out = new StringBuilder(value.length() + 16);
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '&' -> out.append("&amp;");
				case '<' -> out.append("&lt;");
				case '>' -> out.append("&gt;");
				case '"' -> out.append("&quot;");
				case '\'' -> out.append("&#39;");
				default -> out.append(c);
			}
		}
		return out.toString();
	}

	/** The plain-text part: the message, a rule, the footer. */
	static String text(String body, String footer) {
		return body.strip() + "\n\n--\n" + footer.strip() + "\n";
	}

	/** The HTML part. {@code lang} is a language tag (it also helps screen readers and the mail client's font choice). */
	static String html(String lang, String brand, String body, String footer) {
		StringBuilder paragraphs = new StringBuilder();
		for (String paragraph : body.strip().split("\\n\\s*\\n")) {
			if (paragraph.isBlank()) {
				continue;
			}
			paragraphs.append("<p style=\"margin:0 0 16px 0;font-size:16px;line-height:1.55;color:")
				.append(TEXT)
				.append(";\">")
				.append(linkify(escape(paragraph.strip()).replace("\n", "<br>")))
				.append("</p>");
		}
		return "<!doctype html><html lang=\"" + escape(lang) + "\"><head><meta charset=\"utf-8\">"
				+ "<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><meta name=\"color-scheme\" content=\"light\">"
				+ "</head><body style=\"margin:0;padding:0;background:#f3f3f7;\">"
				+ "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"background:#f3f3f7;\"><tr>"
				+ "<td align=\"center\" style=\"padding:24px 12px;\">"
				+ "<table role=\"presentation\" width=\"100%\" cellpadding=\"0\" cellspacing=\"0\" style=\"max-width:560px;background:#ffffff;"
				+ "border-radius:12px;font-family:Arial,Helvetica,sans-serif;\">"
				+ "<tr><td style=\"padding:24px 28px 8px 28px;font-size:20px;font-weight:bold;color:" + BRAND + ";\">" + escape(brand)
				+ "</td></tr>"
				+ "<tr><td style=\"padding:8px 28px 8px 28px;\">" + paragraphs + "</td></tr>"
				+ "<tr><td style=\"padding:16px 28px 24px 28px;border-top:1px solid #e6e6ee;font-size:12px;line-height:1.5;color:" + MUTED
				+ ";\">" + escape(footer.strip()).replace("\n", "<br>") + "</td></tr>"
				+ "</table></td></tr></table></body></html>";
	}

	/** Turns the http(s) addresses of already-escaped text into links (trailing punctuation stays outside). */
	static String linkify(String escaped) {
		Matcher matcher = URL.matcher(escaped);
		StringBuilder out = new StringBuilder();
		while (matcher.find()) {
			String url = matcher.group();
			String tail = "";
			while (!url.isEmpty() && ".,;:!?)".indexOf(url.charAt(url.length() - 1)) >= 0) {
				tail = url.charAt(url.length() - 1) + tail;
				url = url.substring(0, url.length() - 1);
			}
			// the text is already escaped, so the address is safe inside the attribute and as the link text
			matcher.appendReplacement(out, Matcher.quoteReplacement("<a href=\"" + url + "\" style=\"color:" + BRAND + ";word-break:break-all;\">"
					+ url + "</a>" + tail));
		}
		matcher.appendTail(out);
		return out.toString();
	}

}
