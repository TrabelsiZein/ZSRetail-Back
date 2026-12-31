package com.digithink.zsretail.core.service;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.security.Signature;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Base64;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/**
 * 3.13.0: a licence file, read and its signature checked; what it says is known only through here. Made by LicenseGenerator:
 * <pre>
 * { "data": { "version": 2, "company": "...", "installationId": "64 characters", "issuedAt": "2026-12-29", "expiresAt": "2027-12-31" },
 *   "signature": "base 64, SHA256withRSA of the compact JSON of data" }
 * </pre>
 * The old format had no version: its installationId was made of Windows values ({@link OldMachineId}), the same on every PC cloned from one
 * disk. 3.13.0 refused it; 3.13.1 takes it until {@link #OLD_FORMAT_END}, the time to give each machine its new licence.
 */
@Getter
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
public final class LicenseFile {

	/** The version of the files made today. */
	public static final int VERSION = 2;

	/** The last day of the licences of the old format, whatever end they say. The same date is in LicenseGenerator. */
	public static final LocalDate OLD_FORMAT_END = LocalDate.of(2027, 2, 28);

	/**
	 * Its own, never the one of the application: the signature is checked on the compact JSON this one writes, and a setting of the
	 * application's (an indentation, another Jackson) would make every licence in place a changed file.
	 */
	private static final ObjectMapper JSON = new ObjectMapper();

	/** Why a file is refused; the front has a sentence for each (serverErrors.LICENSE_...). */
	public enum Refusal {
		/** Not a licence file, or one of a version made after this application. */
		LICENSE_FILE_INVALID("This file is not a licence file this version can read."),
		LICENSE_BAD_SIGNATURE("The licence's signature is not valid: the file was changed, or was not made by ZS Retail."),
		/** After {@link LicenseFile#OLD_FORMAT_END}. */
		LICENSE_OLD_FORMAT("This licence has the old format: a new licence is needed."),
		LICENSE_OTHER_MACHINE("This licence was made for another machine."),
		LICENSE_EXPIRED("This licence has expired."),
		LICENSE_MACHINE_NOT_READ("Windows did not give the hardware values of this machine: the licence could not be checked, try again in a minute."),
		LICENSE_MACHINE_UNUSABLE("This machine gives no usable hardware number: no licence can be made for it."),
		/** The application was built without its public key. */
		LICENSE_KEY_MISSING("The application has no key to check a licence with: contact the support.");

		@Getter
		private final String text;

		Refusal(String text) {
			this.text = text;
		}
	}

	@Getter
	public static class Refused extends RuntimeException {
		private static final long serialVersionUID = 1L;
		private final transient Refusal refusal;

		Refused(Refusal refusal) {
			super(refusal.getText());
			this.refusal = refusal;
		}
	}

	private final String company;
	private final String installationId;
	private final LocalDate issuedAt;
	/** Of an old format, {@link #OLD_FORMAT_END} at the latest. */
	private final LocalDate expiresAt;
	/** The old format: its installationId is the one of {@link OldMachineId}. */
	private final boolean old;

	/** The signature first: of a file that was changed, nothing is believed, its version neither. */
	static LicenseFile read(String text, PublicKey key) {
		JsonNode data;
		String signature;
		try {
			JsonNode root = JSON.readTree(text);
			data = root == null ? null : root.get("data");
			signature = root == null ? "" : root.path("signature").asText();
		} catch (JsonProcessingException e) {
			throw new Refused(Refusal.LICENSE_FILE_INVALID);
		}
		if (data == null || !data.isObject() || signature.isBlank()) {
			throw new Refused(Refusal.LICENSE_FILE_INVALID);
		}
		if (!signed(data, signature, key)) {
			throw new Refused(Refusal.LICENSE_BAD_SIGNATURE);
		}
		boolean old = !data.has("version");
		String company = data.path("company").asText();
		String installationId = data.path("installationId").asText();
		if (!old && data.path("version").asInt() != VERSION || company.isBlank() || installationId.isBlank()) {
			throw new Refused(Refusal.LICENSE_FILE_INVALID);
		}
		try {
			LocalDate expiresAt = LocalDate.parse(data.path("expiresAt").asText());
			return new LicenseFile(company, installationId, LocalDate.parse(data.path("issuedAt").asText()),
					old && expiresAt.isAfter(OLD_FORMAT_END) ? OLD_FORMAT_END : expiresAt, old);
		} catch (DateTimeException e) {
			throw new Refused(Refusal.LICENSE_FILE_INVALID);
		}
	}

	private static boolean signed(JsonNode data, String signature, PublicKey key) {
		try {
			Signature check = Signature.getInstance("SHA256withRSA");
			check.initVerify(key);
			check.update(JSON.writeValueAsString(data).getBytes(StandardCharsets.UTF_8));
			return check.verify(Base64.getDecoder().decode(signature));
		} catch (GeneralSecurityException | JsonProcessingException | IllegalArgumentException e) {
			return false; // not base 64, not the length of a signature: not one of ours
		}
	}
}
