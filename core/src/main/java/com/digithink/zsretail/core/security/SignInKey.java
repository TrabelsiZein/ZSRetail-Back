package com.digithink.zsretail.core.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Connection;
import java.time.LocalDateTime;
import java.util.Base64;

import javax.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;

import com.auth0.jwt.algorithms.Algorithm;
import com.digithink.zsretail.core.service.AppVersionGuard;
import com.digithink.zsretail.core.service.MachineFingerprintService;

import lombok.extern.log4j.Log4j2;

/**
 * 3.12.0: the key the tokens of this installation are signed with (docs/modules/sign-in.md). Before, one key written in the
 * code, the same in every store of every customer: whoever read the WAR made a token of any user, anywhere.
 * <p>
 * Made by the application itself at its first start (32 random bytes), kept in its database (sign_in_key, one row) and read
 * at each start: a restart signs nobody out. Nothing to do by hand. It never leaves this class: no getter, no log, no API;
 * the others ask it to sign ({@link #algorithm}) or to stamp ({@link #stamp}).
 * <p>
 * A store is often installed from a copy of another one's database: the row says which installation it was made for (this
 * machine and the database's name). At a start where it is another one, a new key is made, so two stores never share one;
 * everybody signs in once more there. A new key on purpose (a stolen one): delete the row and start again.
 */
@Component
@Log4j2
public class SignInKey {

	private static final int BYTES = 32;

	private final SignInKeyRepository rows;
	private final ObjectProvider<AppVersionGuard> versionGuard;
	private final MachineFingerprintService machine;
	private final DataSource dataSource;

	private volatile byte[] key;

	@Autowired
	SignInKey(SignInKeyRepository rows, ObjectProvider<AppVersionGuard> versionGuard, MachineFingerprintService machine,
			DataSource dataSource) {
		this.rows = rows;
		this.versionGuard = versionGuard;
		this.machine = machine;
		this.dataSource = dataSource;
	}

	private SignInKey(byte[] key) {
		this(null, null, null, null);
		this.key = key;
	}

	/** A key of its own, in memory only: for the tests. */
	public static SignInKey inMemory() {
		return new SignInKey(random());
	}

	/** The key of the database, made there at the first start; after the version guard: nothing is written in a database refused. */
	@PostConstruct
	void load() {
		if (versionGuard != null) {
			versionGuard.getIfAvailable();
		}
		String here = here();
		SignInKeyRow row = rows.findById(SignInKeyRow.ONLY_ID).orElse(null);
		if (row == null || !here.equals(row.getMadeFor())) {
			String copiedFrom = row == null ? null : row.getMadeFor();
			row = make(copiedFrom, here);
			log.info(copiedFrom != null ? "Sign-in key: this database comes from another installation, a new key was made; everybody signs in"
					+ " again once" : "Sign-in key made for this installation; everybody signs in again once");
		}
		key = Base64.getDecoder().decode(row.getSecret());
	}

	/** Two starts at the same moment: the first row written is the key of both. */
	private SignInKeyRow make(String copiedFrom, String here) {
		String secret = Base64.getEncoder().encodeToString(random());
		try {
			if (copiedFrom == null) {
				rows.insert(secret, here, LocalDateTime.now());
			} else {
				rows.replace(copiedFrom, secret, here, LocalDateTime.now());
			}
		} catch (DataIntegrityViolationException e) {
			log.info("Sign-in key: made by another start of this installation at the same moment, kept");
		}
		return rows.findById(SignInKeyRow.ONLY_ID)
				.orElseThrow(() -> new IllegalStateException("The sign-in key could not be kept in the database (sign_in_key)."));
	}

	/** This installation: the machine (as the licence knows it) and the name of its database, digested. */
	private String here() {
		String database;
		try (Connection connection = dataSource.getConnection()) {
			database = connection.getCatalog();
		} catch (java.sql.SQLException e) {
			throw new IllegalStateException("The name of the database could not be read.", e);
		}
		try {
			byte[] digest = MessageDigest.getInstance("SHA-256").digest(
					(machine.getInstallationId() + "|" + String.valueOf(database).toLowerCase()).getBytes(StandardCharsets.UTF_8));
			return Base64.getEncoder().encodeToString(digest);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	private static byte[] random() {
		byte[] bytes = new byte[BYTES];
		new SecureRandom().nextBytes(bytes);
		return bytes;
	}

	/** What signs a token and checks one. */
	Algorithm algorithm() {
		return Algorithm.HMAC256(key);
	}

	/** A short print of a text (a password's hash) under this key: the text cannot be found back from it. */
	String stamp(String text) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key, "HmacSHA256"));
			byte[] full = mac.doFinal(("password:" + text).getBytes(StandardCharsets.UTF_8));
			return Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.Arrays.copyOf(full, 12));
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}
}
