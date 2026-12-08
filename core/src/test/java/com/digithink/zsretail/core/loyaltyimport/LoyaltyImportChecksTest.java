package com.digithink.zsretail.core.loyaltyimport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.util.Arrays;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Issue;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Member;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportChecks.Result;
import com.digithink.zsretail.core.loyaltyimport.LoyaltyImportFile.Line;

/**
 * 3.7.0, loyalty members step 2b: one line's checks. A mandatory field wrong refuses the line (its first reason, its
 * column); an optional one is a warning, the field left empty, the member imported.
 */
class LoyaltyImportChecksTest {

	private static final LocalDate TODAY = LocalDate.of(2026, 12, 8);

	private static String[] good() {
		return new String[] { "ZEN0001", "Ben Salah", "Amira", "22 123 456", "amira@mail.tn", "05/03/1990",
				"01/06/2020", "150", "Non" };
	}

	private static Result check(String[] v) {
		return LoyaltyImportChecks.check(new Line(7, v, false), TODAY);
	}

	private static Issue refused(int column, String value) {
		String[] v = good();
		v[column] = value;
		Result r = check(v);
		assertNull(r.member, "refused: " + Arrays.toString(v));
		assertEquals(LoyaltyImportTexts.REFUSED, r.refusal.level);
		assertEquals(7, r.refusal.row);
		assertEquals(column + 1, r.refusal.column);
		return r.refusal;
	}

	private static Member warned(int column, String value, String code) {
		String[] v = good();
		v[column] = value;
		Result r = check(v);
		assertNull(r.refusal);
		assertEquals(1, r.member.warnings.size(), "one warning: " + r.member.warnings);
		Issue w = r.member.warnings.get(0);
		assertEquals(LoyaltyImportTexts.WARNING, w.level);
		assertEquals(code, w.code);
		assertEquals(column + 1, w.column);
		assertEquals("ZEN0001", w.card);
		return r.member;
	}

	@Test
	@DisplayName("A good line: its member, the phone kept as 8 digits, the dates and the balance read, no warning")
	void goodLine() {
		Member m = check(good()).member;
		assertNotNull(m);
		assertEquals("ZEN0001", m.card);
		assertEquals("Ben Salah", m.lastName);
		assertEquals("Amira", m.firstName);
		assertEquals("22123456", m.phone);
		assertEquals("amira@mail.tn", m.email);
		assertEquals(LocalDate.of(1990, 3, 5), m.birthDate);
		assertEquals(LocalDate.of(2020, 6, 1), m.enrolledAt);
		assertEquals(150, m.balance);
		assertFalse(m.converted);
		assertTrue(m.warnings.isEmpty());
		String[] v = good();
		v[3] = "+216 22.123.456";
		assertEquals("22123456", check(v).member.phone);
	}

	@Test
	@DisplayName("The card: required; a card Excel changed (more than 15 digits in a number cell) refused")
	void card() {
		assertEquals(LoyaltyImportTexts.CARD_REQUIRED, refused(0, "  ").code);
		Result r = LoyaltyImportChecks.check(new Line(9, good(), true), TODAY);
		assertEquals(LoyaltyImportTexts.CARD_CHANGED_BY_EXCEL, r.refusal.code);
		assertEquals("ZEN0001", r.refusal.params.get("card"));
	}

	@Test
	@DisplayName("Nom and prénom: required, at most 100 characters")
	void names() {
		assertEquals(LoyaltyImportTexts.LAST_NAME_REQUIRED, refused(1, "").code);
		Issue tooLong = refused(1, repeat('x', 101));
		assertEquals(LoyaltyImportTexts.LAST_NAME_TOO_LONG, tooLong.code);
		assertEquals(100, tooLong.params.get("max"));
		assertEquals(LoyaltyImportTexts.FIRST_NAME_REQUIRED, refused(2, "").code);
		assertEquals(LoyaltyImportTexts.FIRST_NAME_TOO_LONG, refused(2, repeat('é', 101)).code);
		String[] v = good();
		v[1] = repeat('x', 100);
		v[2] = "عبد الله";
		assertNotNull(check(v).member, "100 characters and Arabic names pass");
	}

	@Test
	@DisplayName("The phone: required, 8 digits once its spaces and +216 removed")
	void phone() {
		assertEquals(LoyaltyImportTexts.PHONE_REQUIRED, refused(3, "").code);
		Issue invalid = refused(3, "2212345");
		assertEquals(LoyaltyImportTexts.PHONE_INVALID, invalid.code);
		assertEquals("2212345", invalid.params.get("value"));
		assertEquals(LoyaltyImportTexts.PHONE_INVALID, refused(3, "221234567").code);
		assertEquals(LoyaltyImportTexts.PHONE_INVALID, refused(3, "2212345a").code);
	}

	@Test
	@DisplayName("The balance: required, a whole number of 0 or more (decimals or below zero refused)")
	void balance() {
		assertEquals(LoyaltyImportTexts.BALANCE_REQUIRED, refused(7, "").code);
		assertEquals(LoyaltyImportTexts.BALANCE_INVALID, refused(7, "12.5").code);
		assertEquals(LoyaltyImportTexts.BALANCE_INVALID, refused(7, "12,5").code);
		assertEquals(LoyaltyImportTexts.BALANCE_INVALID, refused(7, "-3").code);
		assertEquals(LoyaltyImportTexts.BALANCE_INVALID, refused(7, "beaucoup").code);
		assertEquals(LoyaltyImportTexts.BALANCE_INVALID, refused(7, "3000000000").code);
		assertEquals(Integer.valueOf(1200), LoyaltyImportChecks.balance("1 200"));
		assertEquals(Integer.valueOf(12), LoyaltyImportChecks.balance("12,0"));
		assertEquals(Integer.valueOf(0), LoyaltyImportChecks.balance("0"));
	}

	@Test
	@DisplayName("Only the first mandatory reason is given, in the columns' order")
	void firstReasonOnly() {
		String[] v = good();
		v[1] = "";
		v[3] = "x";
		v[7] = "-1";
		assertEquals(LoyaltyImportTexts.LAST_NAME_REQUIRED, check(v).refusal.code);
	}

	@Test
	@DisplayName("The email: badly formed or over 150 characters, a warning and left empty")
	void email() {
		assertNull(warned(4, "amira.mail.tn", LoyaltyImportTexts.EMAIL_INVALID).email);
		assertNull(warned(4, "a@b", LoyaltyImportTexts.EMAIL_INVALID).email);
		Member m = warned(4, repeat('a', 146) + "@b.tn", LoyaltyImportTexts.EMAIL_TOO_LONG);
		assertNull(m.email);
		String[] v = good();
		v[4] = "";
		assertNull(check(v).member.email);
	}

	@Test
	@DisplayName("The birth date: not a date or in the future, a warning and left empty")
	void birthDate() {
		assertNull(warned(5, "31/02/1990", LoyaltyImportTexts.BIRTH_DATE_INVALID).birthDate);
		assertNull(warned(5, "1990-03-05", LoyaltyImportTexts.BIRTH_DATE_INVALID).birthDate);
		assertNull(warned(5, "01/01/1850", LoyaltyImportTexts.BIRTH_DATE_INVALID).birthDate);
		assertNull(warned(5, "09/12/2026", LoyaltyImportTexts.BIRTH_DATE_FUTURE).birthDate);
		String[] v = good();
		v[5] = "5/3/1990";
		assertEquals(LocalDate.of(1990, 3, 5), check(v).member.birthDate, "one digit accepted");
	}

	@Test
	@DisplayName("The enrolment date: not a date or in the future, a warning and today used; empty: today")
	void enrolmentDate() {
		assertNull(warned(6, "2020", LoyaltyImportTexts.ENROLLED_AT_INVALID).enrolledAt);
		assertNull(warned(6, "01/01/2027", LoyaltyImportTexts.ENROLLED_AT_FUTURE).enrolledAt);
		String[] v = good();
		v[6] = "08/12/2026";
		assertEquals(TODAY, check(v).member.enrolledAt, "today is not the future");
		v[6] = "";
		assertNull(check(v).member.enrolledAt);
	}

	@Test
	@DisplayName("A déjà converti: Oui / Non in any case, empty Non; anything else a warning, read Non")
	void converted() {
		String[] v = good();
		for (String yes : new String[] { "Oui", "OUI", "oui", "Yes", "1" }) {
			v[8] = yes;
			assertTrue(check(v).member.converted, yes);
		}
		for (String no : new String[] { "Non", "non", "", "0" }) {
			v[8] = no;
			assertFalse(check(v).member.converted, no);
		}
		assertFalse(warned(8, "peut-être", LoyaltyImportTexts.CONVERTED_INVALID).converted);
	}

	@Test
	@DisplayName("Several optional fields wrong: one warning each, in the columns' order, the member kept")
	void severalWarnings() {
		String[] v = good();
		v[4] = "x";
		v[5] = "x";
		v[6] = "x";
		v[8] = "x";
		Result r = check(v);
		assertNotNull(r.member);
		assertEquals(Arrays.asList(5, 6, 7, 9), Arrays.asList(r.member.warnings.get(0).column,
				r.member.warnings.get(1).column, r.member.warnings.get(2).column, r.member.warnings.get(3).column));
	}

	private static String repeat(char c, int n) {
		StringBuilder s = new StringBuilder();
		for (int i = 0; i < n; i++) {
			s.append(c);
		}
		return s.toString();
	}
}
