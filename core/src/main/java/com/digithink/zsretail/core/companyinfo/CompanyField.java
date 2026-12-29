package com.digithink.zsretail.core.companyinfo;

import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.beans.PropertyAccessorFactory;

import lombok.Getter;

/**
 * 3.13.0: the fields of the company information (company_information), and which ones a head office may send to its stores
 * (docs/modules/store-company-info.md). Read by both sides. A field that is not {@link #isSent} is always the store's: it is never
 * sent, and never written whatever is received.
 */
@Getter
public enum CompanyField {

	COMPANY_NAME("companyName", "Nom de la société", 200, true, true),
	LOGO("logoBase64", "Logo", CompanyField.LOGO_LENGTH, true, false),
	MATRICULE_FISCAL("matriculeFiscal", "Matricule fiscal", 100, true, true),
	WEBSITE("website", "Site web", 200, true, false),
	COUNTRY("country", "Pays", 100, true, false),
	BANK_NAME("bankName", "Banque", 200, true, false),
	BANK_ACCOUNT("bankAccount", "Compte bancaire", 100, true, false),
	RIB("rib", "RIB", 100, true, false),
	INVOICE_FOOTER_NOTE("invoiceFooterNote", "Note de pied de facture", 1000, true, false),

	ADDRESS("address", "Adresse", 500, false, false),
	CITY("city", "Ville", 100, false, false),
	POSTAL_CODE("postalCode", "Code postal", 20, false, false),
	PHONE("phone", "Téléphone", 50, false, false),
	FAX("fax", "Fax", 50, false, false),
	EMAIL("email", "E-mail", 200, false, false);

	/** An image of 2 MB as a data URL, the limit of the page (in base64: 4 characters for 3 bytes), and its prefix. */
	static final int LOGO_LENGTH = (2 * 1024 * 1024 + 2) / 3 * 4 + 100;

	private static final List<CompanyField> SENT = Collections.unmodifiableList(
			Arrays.stream(values()).filter(CompanyField::isSent).collect(Collectors.toList()));

	/** Its name in CompanyInformation, in CompanyInformationDTO, on the screens and between a head office and its stores. */
	private final String code;
	/** The French name, for the event. */
	private final String label;
	private final int maxLength;
	private final boolean sent;
	/** Sent, never empty: a ticket or an invoice needs it. */
	private final boolean required;

	CompanyField(String code, String label, int maxLength, boolean sent, boolean required) {
		this.code = code;
		this.label = label;
		this.maxLength = maxLength;
		this.sent = sent;
		this.required = required;
	}

	/** The fields a head office may send, in the order of its page. */
	public static List<CompanyField> sentFields() {
		return SENT;
	}

	public static Optional<CompanyField> find(String code) {
		return Arrays.stream(values()).filter(field -> field.code.equals(code)).findFirst();
	}

	/** The field a head office may send. {@link CompanyFieldRefusal} UNKNOWN_FIELD: there is none, or it is the store's own. */
	public static CompanyField sentField(String code) {
		return find(code).filter(CompanyField::isSent).orElseThrow(() -> new CompanyFieldRefusal(CompanyFieldRefusal.UNKNOWN_FIELD,
				"The company information " + code + " is not one a head office sends.", "field", code));
	}

	/** Its value in a CompanyInformation or a CompanyInformationDTO. */
	public String of(Object information) {
		return (String) PropertyAccessorFactory.forBeanPropertyAccess(information).getPropertyValue(code);
	}

	public void set(Object information, String value) {
		PropertyAccessorFactory.forBeanPropertyAccess(information).setPropertyValue(code, value);
	}

	/** The value as it is kept: without the spaces around it, "" for none, one kind of line break. */
	public static String clean(String value) {
		return value == null ? "" : value.trim().replace("\r\n", "\n");
	}

	/**
	 * The value to send, cleaned. {@link CompanyFieldRefusal} when it cannot be kept by a store: empty where it is needed, too long,
	 * not an image, or with characters its columns do not keep (varchar, code page 1252: Arabic would print as question marks).
	 */
	public String checked(String value) {
		String text = clean(value);
		if (text.isEmpty()) {
			if (required) {
				throw new CompanyFieldRefusal(CompanyFieldRefusal.REQUIRED, "The company information " + code + " cannot be empty.",
						"field", code);
			}
			return text;
		}
		if (text.length() > maxLength) {
			throw new CompanyFieldRefusal(CompanyFieldRefusal.TOO_LONG, "The company information " + code + " takes " + maxLength
					+ " characters at most.", "field", code).with("max", maxLength);
		}
		if (this == LOGO && !(text.startsWith("data:image/") && text.contains(";base64,"))) {
			throw new CompanyFieldRefusal(CompanyFieldRefusal.NOT_AN_IMAGE, "The logo is not an image.", "field", code);
		}
		String lost = notKept(text);
		if (!lost.isEmpty()) {
			throw new CompanyFieldRefusal(CompanyFieldRefusal.CHARACTERS_NOT_KEPT, "The company information " + code
					+ " has characters the stores do not keep: " + lost, "field", code).with("characters", lost);
		}
		return text;
	}

	/** The first characters (10 at most) of a text that a store's columns do not keep; "" when they keep them all. */
	private static String notKept(String text) {
		CharsetEncoder kept = Charset.forName("windows-1252").newEncoder();
		if (kept.canEncode(text)) {
			return "";
		}
		return text.codePoints().mapToObj(point -> new String(Character.toChars(point))).filter(one -> !kept.canEncode(one))
				.distinct().limit(10).collect(Collectors.joining());
	}

	/** What is told, compared and listed for a value: the value itself, the logo by its {@link #mark}. */
	public String told(String value) {
		String text = clean(value);
		return this == LOGO && !text.isEmpty() ? mark(text) : text;
	}

	/** 16 characters that change with the text. */
	public static String mark(String text) {
		try {
			byte[] hash = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
			StringBuilder mark = new StringBuilder();
			for (int i = 0; i < 8; i++) {
				mark.append(String.format("%02x", hash[i]));
			}
			return mark.toString();
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}
}
