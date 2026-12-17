package com.nemaz.school.fees.application;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import com.nemaz.school.audit.AuditEntry;
import com.nemaz.school.audit.AuditLog;
import com.nemaz.school.audit.AuditOutcome;
import com.nemaz.school.common.calendar.EthiopianCalendar;
import com.nemaz.school.common.error.ApiException;
import com.nemaz.school.common.i18n.SupportedLocales;
import com.nemaz.school.common.pdf.DocumentFonts;
import com.nemaz.school.common.persistence.Rows;
import com.nemaz.school.common.security.CurrentUser;
import com.nemaz.school.fees.application.FeePaymentModels.GuardianReceiptView;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLine;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptLineType;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptMethod;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptStatus;
import com.nemaz.school.fees.application.FeePaymentModels.ReceiptView;
import com.nemaz.school.fees.infrastructure.ReceiptRenderer;
import com.nemaz.school.reportcards.ReceiptCodes;
import com.nemaz.school.system.RateLimiter;
import com.nemaz.school.tenancy.CountryResolver;
import com.nemaz.school.tenancy.SettingScope;
import com.nemaz.school.tenancy.SettingsService;

import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The PDF of a receipt, <b>made on demand</b> and stored nowhere: the stored receipt is immutable but for its one-time void, so a
 * page made now shows the void as soon as there is one, and no file has to be replaced or protected on its own.
 * <ul>
 * <li><b>Readers</b> are exactly the readers of the receipt: this asks {@link ReceiptService} first (finance staff with
 * {@code school.fees.read}; guardians as for the receipt itself), so the two cannot disagree.</li>
 * <li><b>Figures</b> (number, date, lines, amounts, method, state) come from the stored receipt, never recomputed from invoices or
 * payments. The school's name and address and the student's name are as they are when the page is made.</li>
 * <li><b>One document for everybody</b>: no staff name, no payer, no reason for a void.</li>
 * <li><b>Verification</b>: the first print stores the keyed hash of the receipt's token ({@code receipts.verification_hash}, set
 * once); the token itself is derived again for each print ({@code reportcards.ReceiptCodes}).</li>
 * </ul>
 */
@Service
public class ReceiptPrintService {

	private static final String ETHIOPIAN = "ETHIOPIAN";

	private final ReceiptService receipts;

	private final ReceiptCodes codes;

	private final ReceiptRenderer renderer;

	private final DocumentFonts fonts;

	private final SupportedLocales locales;

	private final CountryResolver countries;

	private final SettingsService settings;

	private final RateLimiter limiter;

	private final AuditLog audit;

	private final JdbcClient jdbc;

	ReceiptPrintService(ReceiptService receipts, ReceiptCodes codes, ReceiptRenderer renderer, DocumentFonts fonts,
			SupportedLocales locales, CountryResolver countries, SettingsService settings, RateLimiter limiter, AuditLog audit,
			JdbcClient jdbc) {
		this.receipts = receipts;
		this.codes = codes;
		this.renderer = renderer;
		this.fonts = fonts;
		this.locales = locales;
		this.countries = countries;
		this.settings = settings;
		this.limiter = limiter;
		this.audit = audit;
		this.jdbc = jdbc;
	}

	/** The file and the name it is saved under (the receipt number: never a person's name). */
	public record Printed(byte[] bytes, String fileName) {

		@Override
		public String toString() {
			return "Printed[redacted]";
		}

	}

	/** What is printed, from the stored receipt. */
	private record Stored(UUID id, UUID schoolId, String number, String studentName, ReceiptMethod method, long amountMinor,
			String currencyCode, long allocatedMinor, long creditMinor, List<ReceiptLine> lines, ReceiptStatus status, Instant issuedAt,
			Instant voidedAt) {
	}

	@Transactional
	public Printed forStaff(CurrentUser user, UUID schoolId, UUID receiptId, String language) {
		ReceiptView r = this.receipts.get(user, schoolId, receiptId);
		return print(user, new Stored(r.id(), schoolId, r.number(), r.studentName(), r.method(), r.amountMinor(), r.currencyCode(),
				r.allocatedMinor(), r.creditMinor(), r.lines(), r.status(), r.issuedAt(), r.voidedAt()), language);
	}

	@Transactional
	public Printed forGuardian(CurrentUser user, UUID receiptId, String language) {
		GuardianReceiptView r = this.receipts.mine(user, receiptId);
		return print(user, new Stored(r.id(), r.schoolId(), r.number(), r.studentName(), r.method(), r.amountMinor(), r.currencyCode(),
				r.allocatedMinor(), r.creditMinor(), r.lines(), r.status(), r.issuedAt(), r.voidedAt()), language);
	}

	private Printed print(CurrentUser user, Stored r, String requested) {
		this.limiter.consume("fee-receipt-print-user", user.userId().toString(), 300, Duration.ofHours(1), "fee.rate_limited",
				RateLimiter.FailureMode.CLOSED);
		String language = this.locales
			.localeOf((requested != null) ? requested : LocaleContextHolder.getLocale().getLanguage())
			.getLanguage();
		byte[] pdf = this.renderer.render(page(r, language, link(r.id(), language)));
		this.audit.record(AuditEntry.of("fees.receipt.print", AuditOutcome.SUCCESS).target("receipt", r.id()).school(r.schoolId()));
		return new Printed(pdf, "receipt-" + r.number() + ".pdf");
	}

	/** The link of the QR code; the first print of a receipt stores the hash it will be found by. */
	private String link(UUID receiptId, String language) {
		String stored = storedHash(receiptId);
		ReceiptCodes.Link link = this.codes.link(receiptId, stored, language);
		if (stored == null) {
			int set = this.jdbc.sql("update receipts set verification_hash = :hash where id = :id and verification_hash is null")
				.param("hash", link.hash())
				.param("id", receiptId)
				.update();
			if (set == 0) {
				// printed at the same moment elsewhere: print the link that was stored
				link = this.codes.link(receiptId, storedHash(receiptId), language);
			}
		}
		return link.url();
	}

	private String storedHash(UUID receiptId) {
		return this.jdbc.sql("select coalesce(verification_hash, '') from receipts where id = :id")
			.param("id", receiptId)
			.query(String.class)
			.optional()
			.filter((hash) -> !hash.isEmpty())
			.orElse(null);
	}

	private record School(String name, String calendar, String phone, UUID addressId) {
	}

	private ReceiptRenderer.Receipt page(Stored r, String language, String verifyUrl) {
		School school = this.jdbc.sql("select name, default_calendar_code, phone_e164, address_id from schools where id = :id")
			.param("id", r.schoolId())
			.query((rs, i) -> new School(rs.getString("name"), rs.getString("default_calendar_code"), rs.getString("phone_e164"),
					Rows.uuid(rs, "address_id")))
			.single();
		int digits = this.jdbc.sql("select minor_units from currencies where code = :code")
			.param("code", r.currencyCode())
			.query(Integer.class)
			.single();
		List<ReceiptRenderer.Line> lines = new ArrayList<>();
		for (ReceiptLine line : r.lines()) {
			lines.add(new ReceiptRenderer.Line(print(description(line, language)), money(line.amountMinor(), digits)));
		}
		String phone = setting("reportcards.contact_phone", r.schoolId());
		String voidNotice = null;
		if (r.status() == ReceiptStatus.VOIDED) {
			voidNotice = this.renderer.text(language, "void_notice", date(r, r.voidedAt(), school.calendar(), language));
		}
		return new ReceiptRenderer.Receipt(language, print(school.name()), address(school.addressId(), language),
				(phone != null) ? phone : print(school.phone()), setting("reportcards.contact_po_box", r.schoolId()), r.number(),
				date(r, r.issuedAt(), school.calendar(), language), print(r.studentName()),
				this.renderer.text(language, "method." + r.method().name()), r.currencyCode(), lines, money(r.allocatedMinor(), digits),
				(r.creditMinor() > 0) ? money(r.creditMinor(), digits) : null, money(r.amountMinor(), digits), voidNotice, verifyUrl);
	}

	private String description(ReceiptLine line, String language) {
		if (line.type() == ReceiptLineType.CREDIT) {
			return this.renderer.text(language, "line.credit");
		}
		String number = (line.invoiceNumber() != null) ? line.invoiceNumber() : "";
		return (line.installmentNo() != null)
				? this.renderer.text(language, "line.installment", number, Integer.toString(line.installmentNo()))
				: this.renderer.text(language, "line.invoice", number);
	}

	static String money(long minor, int digits) {
		return String.format(Locale.ROOT, "%,." + digits + "f", BigDecimal.valueOf(minor, digits));
	}

	/** The school-local date of an instant, as the school's calendar writes it. */
	private String date(Stored r, Instant at, String calendar, String language) {
		LocalDate date = LocalDate.ofInstant(at, this.countries.schoolZone(r.schoolId()));
		if (ETHIOPIAN.equals(calendar)) {
			EthiopianCalendar.Civil civil = EthiopianCalendar.toEthiopian(date);
			return this.renderer.text(language, "date_ec",
					String.format(Locale.ROOT, "%02d/%02d/%d", civil.day(), civil.month(), civil.year()));
		}
		return String.format(Locale.ROOT, "%02d/%02d/%d", date.getDayOfMonth(), date.getMonthValue(), date.getYear());
	}

	/** The school's areas, the smallest first, in the receipt's language (else English, else the text the school typed). */
	private String address(UUID addressId, String language) {
		if (addressId == null) {
			return null;
		}
		return this.jdbc.sql("""
				select concat_ws(', ',
				       coalesce(a3.name_i18n ->> :language, a3.name_i18n ->> 'en', d.administrative_level_3),
				       coalesce(a2.name_i18n ->> :language, a2.name_i18n ->> 'en', d.administrative_level_2),
				       coalesce(a1.name_i18n ->> :language, a1.name_i18n ->> 'en', d.administrative_level_1))
				from addresses d
				left join administrative_areas a1 on a1.id = d.admin_area_1_id
				left join administrative_areas a2 on a2.id = d.admin_area_2_id
				left join administrative_areas a3 on a3.id = d.admin_area_3_id
				where d.id = :address""")
			.param("language", language)
			.param("address", addressId)
			.query(String.class)
			.optional()
			.map(this::print)
			.orElse(null);
	}

	private String setting(String key, UUID schoolId) {
		return print(this.settings.getString(key, SettingScope.school(schoolId)).orElse(null));
	}

	/** The text as it is printed, or null when empty; 422 when the font cannot show it (nothing is dropped from a receipt). */
	private String print(String text) {
		String normalized = DocumentFonts.normalize(text);
		if (normalized == null || normalized.isEmpty()) {
			return null;
		}
		if (!this.fonts.printable(normalized)) {
			throw ApiException.unprocessable("fee.receipt_unprintable");
		}
		return normalized;
	}

}
