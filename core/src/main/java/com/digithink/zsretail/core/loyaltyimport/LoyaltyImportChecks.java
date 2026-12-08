package com.digithink.zsretail.core.loyaltyimport;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportFile.Line;
import com.digithink.zsretail.core.service.LoyaltyCardCheck;
import com.digithink.zsretail.core.service.LoyaltyService;

/**
 * 3.7.0, loyalty members step 2b: one line's own checks, before the whole file's (the card check, the phones). Two
 * levels (decision of 2026-12-08):
 * <ul>
 * <li>a mandatory field wrong (card, nom, prénom, téléphone, solde): the line is refused, its first reason only;</li>
 * <li>an optional field wrong (email, birth date, enrolment date, "A déjà converti"): the member is imported, that field
 * left empty (the enrolment date: today; "A déjà converti": Non), and the line has a warning per field.</li>
 * </ul>
 */
public final class LoyaltyImportChecks {

	/** loyalty_member.first_name / last_name. */
	public static final int NAME_MAX = 100;
	/** loyalty_member.email. */
	public static final int EMAIL_MAX = 150;
	private static final Pattern PHONE = Pattern.compile("\\d{8}");
	private static final Pattern EMAIL = Pattern.compile("[^\\s@]+@[^\\s@]+\\.[^\\s@]+");
	private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d/M/uuuu").withResolverStyle(
			ResolverStyle.STRICT);
	private static final LocalDate OLDEST = LocalDate.of(1900, 1, 1);

	private LoyaltyImportChecks() {
	}

	/** A line refused or warned about: its Excel row, its level, its column (1 to 9; 0: the line), its card, its code. */
	public static final class Issue {
		public final int row;
		public final String level;
		public final int column;
		public final String card;
		public final String code;
		public final Map<String, Object> params;

		public Issue(int row, String level, int column, String card, String code, Map<String, Object> params) {
			this.row = row;
			this.level = level;
			this.column = column;
			this.card = card;
			this.code = code;
			this.params = params == null ? Collections.emptyMap() : params;
		}

		@Override
		public String toString() {
			return row + " " + level + " " + code + " " + params;
		}
	}

	/** A line whose mandatory fields are right: what is imported, and its warnings. */
	public static final class Member {
		public final int row;
		public final String card;
		public final String lastName;
		public final String firstName;
		public final String phone;
		public final String email;
		public final LocalDate birthDate;
		/** Null: today. */
		public final LocalDate enrolledAt;
		public final int balance;
		public final boolean converted;
		public final List<Issue> warnings;

		Member(int row, String card, String lastName, String firstName, String phone, String email,
				LocalDate birthDate, LocalDate enrolledAt, int balance, boolean converted, List<Issue> warnings) {
			this.row = row;
			this.card = card;
			this.lastName = lastName;
			this.firstName = firstName;
			this.phone = phone;
			this.email = email;
			this.birthDate = birthDate;
			this.enrolledAt = enrolledAt;
			this.balance = balance;
			this.converted = converted;
			this.warnings = warnings;
		}
	}

	/** The line's result: a member (maybe with warnings) or its refusal. */
	public static final class Result {
		public final Member member;
		public final Issue refusal;

		Result(Member member, Issue refusal) {
			this.member = member;
			this.refusal = refusal;
		}
	}

	static Map<String, Object> params(Object... keyValues) {
		Map<String, Object> m = new LinkedHashMap<>();
		for (int i = 0; i + 1 < keyValues.length; i += 2) {
			m.put((String) keyValues[i], keyValues[i + 1]);
		}
		return m;
	}

	private static Result refused(Line line, String card, int column, String code, Object... keyValues) {
		return new Result(null, new Issue(line.row, LoyaltyImportTexts.REFUSED, column, card, code, params(keyValues)));
	}

	public static Result check(Line line, LocalDate today) {
		String card = LoyaltyCardCheck.normalise(line.get(LoyaltyImportFile.CARD));
		String shown = card == null ? "" : card;
		if (card == null) {
			return refused(line, shown, 1, LoyaltyImportTexts.CARD_REQUIRED);
		}
		if (line.cardChangedByExcel) {
			return refused(line, shown, 1, LoyaltyImportTexts.CARD_CHANGED_BY_EXCEL, "card", card);
		}
		String last = line.get(LoyaltyImportFile.LAST_NAME);
		if (last.isEmpty()) {
			return refused(line, shown, 2, LoyaltyImportTexts.LAST_NAME_REQUIRED);
		}
		if (last.length() > NAME_MAX) {
			return refused(line, shown, 2, LoyaltyImportTexts.LAST_NAME_TOO_LONG, "max", NAME_MAX);
		}
		String first = line.get(LoyaltyImportFile.FIRST_NAME);
		if (first.isEmpty()) {
			return refused(line, shown, 3, LoyaltyImportTexts.FIRST_NAME_REQUIRED);
		}
		if (first.length() > NAME_MAX) {
			return refused(line, shown, 3, LoyaltyImportTexts.FIRST_NAME_TOO_LONG, "max", NAME_MAX);
		}
		String rawPhone = line.get(LoyaltyImportFile.PHONE);
		if (rawPhone.isEmpty()) {
			return refused(line, shown, 4, LoyaltyImportTexts.PHONE_REQUIRED);
		}
		String phone = LoyaltyService.normalizePhone(rawPhone);
		if (!PHONE.matcher(phone).matches()) {
			return refused(line, shown, 4, LoyaltyImportTexts.PHONE_INVALID, "value", rawPhone);
		}
		String rawBalance = line.get(LoyaltyImportFile.BALANCE);
		if (rawBalance.isEmpty()) {
			return refused(line, shown, 8, LoyaltyImportTexts.BALANCE_REQUIRED);
		}
		Integer balance = balance(rawBalance);
		if (balance == null) {
			return refused(line, shown, 8, LoyaltyImportTexts.BALANCE_INVALID, "value", rawBalance);
		}

		List<Issue> warnings = null;
		String email = line.get(LoyaltyImportFile.EMAIL);
		if (!email.isEmpty()) {
			String code = email.length() > EMAIL_MAX ? LoyaltyImportTexts.EMAIL_TOO_LONG
					: EMAIL.matcher(email).matches() ? null : LoyaltyImportTexts.EMAIL_INVALID;
			if (code != null) {
				warnings = warn(warnings, line, card, 5, code, LoyaltyImportTexts.EMAIL_TOO_LONG.equals(code)
						? params("max", EMAIL_MAX) : params("value", email));
				email = null;
			}
		} else {
			email = null;
		}
		LocalDate birth = null;
		String rawBirth = line.get(LoyaltyImportFile.BIRTH_DATE);
		if (!rawBirth.isEmpty()) {
			birth = day(rawBirth);
			if (birth == null) {
				warnings = warn(warnings, line, card, 6, LoyaltyImportTexts.BIRTH_DATE_INVALID, params("value", rawBirth));
			} else if (birth.isAfter(today)) {
				warnings = warn(warnings, line, card, 6, LoyaltyImportTexts.BIRTH_DATE_FUTURE, params("value", rawBirth));
				birth = null;
			}
		}
		LocalDate enrolled = null;
		String rawEnrolled = line.get(LoyaltyImportFile.ENROLLED_AT);
		if (!rawEnrolled.isEmpty()) {
			enrolled = day(rawEnrolled);
			if (enrolled == null) {
				warnings = warn(warnings, line, card, 7, LoyaltyImportTexts.ENROLLED_AT_INVALID,
						params("value", rawEnrolled));
			} else if (enrolled.isAfter(today)) {
				warnings = warn(warnings, line, card, 7, LoyaltyImportTexts.ENROLLED_AT_FUTURE,
						params("value", rawEnrolled));
				enrolled = null;
			}
		}
		Boolean converted = yesNo(line.get(LoyaltyImportFile.CONVERTED));
		if (converted == null) {
			warnings = warn(warnings, line, card, 9, LoyaltyImportTexts.CONVERTED_INVALID,
					params("value", line.get(LoyaltyImportFile.CONVERTED)));
			converted = Boolean.FALSE;
		}
		return new Result(new Member(line.row, card, last, first, phone, email, birth, enrolled, balance, converted,
				warnings == null ? Collections.emptyList() : warnings), null);
	}

	private static List<Issue> warn(List<Issue> warnings, Line line, String card, int column, String code,
			Map<String, Object> params) {
		List<Issue> list = warnings == null ? new ArrayList<>(2) : warnings;
		list.add(new Issue(line.row, LoyaltyImportTexts.WARNING, column, card, code, params));
		return list;
	}

	/** A whole number of 0 or more ("1 200", "12,0", "12.0" read 1200, 12, 12), at most an int; null otherwise. */
	static Integer balance(String raw) {
		String s = raw.replaceAll("[\\s  ]", "").replace(',', '.');
		try {
			BigDecimal n = new BigDecimal(s);
			if (n.signum() < 0 || n.stripTrailingZeros().scale() > 0 || n.compareTo(BigDecimal.valueOf(Integer.MAX_VALUE)) > 0) {
				return null;
			}
			return n.intValueExact();
		} catch (NumberFormatException | ArithmeticException e) {
			return null;
		}
	}

	/** JJ/MM/AAAA (one digit allowed for the day and month), from 1900; null otherwise. */
	static LocalDate day(String raw) {
		try {
			LocalDate d = LocalDate.parse(raw.trim(), DAY);
			return d.isBefore(OLDEST) ? null : d;
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	/** Oui / Non (yes / no, o / n, 1 / 0, true / false), empty: Non; anything else: null. */
	static Boolean yesNo(String raw) {
		String s = LoyaltyImportFile.normalised(raw);
		switch (s.toLowerCase(Locale.ROOT)) {
			case "":
			case "non":
			case "no":
			case "n":
			case "0":
			case "false":
			case "faux":
				return Boolean.FALSE;
			case "oui":
			case "yes":
			case "o":
			case "y":
			case "1":
			case "true":
			case "vrai":
				return Boolean.TRUE;
			default:
				return null;
		}
	}
}
