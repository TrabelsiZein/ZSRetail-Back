package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.config.ConfigFileApplicationListener;
import org.springframework.boot.context.event.ApplicationEnvironmentPreparedEvent;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import com.digithink.zsretail.core.support.Repo;
import com.digithink.zsretail.support.Installations;

/**
 * Code cleanup step 6, proof: every key of every configuration resolves as it did before the store and the head office
 * became two applications. Each file of configs/ (as committed), and a start without an outside file of
 * each type, is started the way Spring Boot starts (every EnvironmentPostProcessor of spring.factories, in order, with
 * the configuration files of the classpath); the value of every key that a configuration file names is compared with
 * the record made on the code before the change (src/test/resources/config/configuration-keys.txt). A password or a
 * key is recorded as "(set)", never its value. -Dconfiguration.proof.write=true writes the record again (only on the
 * code before the change).
 * <p>
 * Code cleanup step 8 (the old lines removed): the record was written again twice, each time checked against the one
 * before. Topic A: erp.dynamicsnav.enabled and erp.navpospages.enabled out, erp.connector in, its value in every
 * configuration the connector its old line chose (true: the name; false or absent: none), nothing else changed. Topic
 * B: erp.dynamicsnav.* and erp.navpospages.* renamed erp.emtop.* and erp.happyness.*, every value unchanged. Topic C
 * changed nothing: no file names the type any more, spring.profiles.active and node.type are recorded explicitly and
 * resolve as before, from the application. The files of configs/local are read upgraded (Installations.upgraded). Then the
 * dead keys refused: the record lost erp.happyness.location-code and erp.happyness.invoices.years (the Happyness head
 * office of configs/local, upgraded, no longer has them), nothing else.
 * <p>
 * RFID step 2: the record gained the key rfid.enabled (the store type file says false): "keys 52" and one line per
 * configuration, false on a store, (none) on a head office; every other line unchanged.
 * <p>
 * Item variants (ZEN), step 9: erp.zen.company of configs/customers/zen-headoffice.properties is ESP, ZEN's company
 * (the invoices page is under Company('ESP')), was CHANGE_ME; every other line unchanged.
 * <p>
 * 3.2.0, table management out of General setup: the record gained pos.table-management.enabled and
 * pos.table-management.table-count (the store type file says false and 10): "keys 68" and two lines per configuration,
 * false and 10 on a store, (none) on a head office; every other line unchanged.
 * <p>
 * 3.3.0, communication module step 1: the record gained communication.enabled (core's application.properties says
 * false, no outside file names it): "keys 69" and one line per configuration, false everywhere; app.version is 3.3.0;
 * every other line unchanged.
 * <p>
 * 3.3.0, communication module step 3: the record gained communication.cycle-seconds (60), the three channels' enabled
 * (false) and provider (test) lines and communication.phone-country-code (216), all from core's application.properties:
 * "keys 77", eight lines per configuration, the same everywhere; every other line unchanged.
 * <p>
 * 3.3.0, communication module step 8a: the record gained the provider smtp's six keys (communication.email.smtp.host,
 * port 587, security starttls, username, password, timeout-seconds 15), the sender's two (communication.email.from-address,
 * from-name) and the two test-recipient lines (communication.test-recipient.phone, .email), all from core's
 * application.properties, empty but for the three defaults (the password "(set)", the record's rule for a secret):
 * "keys 87", ten lines per configuration, the same everywhere; every other line unchanged.
 * <p>
 * 3.3.0, communication module step 8b: the record gained the provider http's twenty keys (communication.sms.http.url,
 * method GET, body query, json-template, key, username, password, sender, phone-format with-plus, unicode-values
 * true,false, connect-timeout-seconds 10, read-timeout-seconds 30, accepted-status 200-299, accepted-field,
 * accepted-value, accepted-text, id-field, id-regex, error-field, channel-error-texts), all from core's
 * application.properties; the field.* and header.* lines have no default and no file names them: "keys 107", twenty
 * lines per configuration, the same everywhere; every other line unchanged.
 * <p>
 * 3.3.0, communication module step 8c: the record gained communication.sms.http.retry-no-answer (false) and the
 * WhatsApp provider meta's twelve keys (communication.whatsapp.meta.url https://graph.facebook.com, api-version v26.0,
 * phone-number-id, token, token-header Authorization, token-prefix Bearer, connect-timeout-seconds 10,
 * read-timeout-seconds 30, channel-codes, retry-codes, message-codes, template-codes), all from core's
 * application.properties; token, token-header and token-prefix are recorded "(set)" (a key naming a token, the record's
 * rule for a secret): "keys 120", thirteen lines per configuration, the same everywhere; every other line unchanged.
 * <p>
 * 3.3.0, communication module step 8e: the three provider lines have no default any more
 * (communication.&lt;channel&gt;.provider empty instead of test): "keys 120", three values per configuration changed.
 * <p>
 * 3.3.0, the Warranties page optional: the record gained warranty.enabled (the store type file says false; the dev,
 * rehearsal and happyness-from-scratch store files say true, to keep the page): "keys 121" and one line per
 * configuration, true on those nine stores, false on the other stores, (none) on a head office; every other line
 * unchanged.
 * <p>
 * 3.3.0, Commandes centrale optional: the record gained storeorders.enabled (the store type file says false; the ZEN
 * store of configs/customers says true): "keys 122" and one line per configuration, true on that store, false on the
 * other stores, (none) on a head office; every other line unchanged.
 * <p>
 * 3.4.0, opened from 3.3.0: app.version=3.4.0 on every configuration; the event log, eventlog.enabled (the store type
 * file says false, no other file has the line): "keys 123" and one line per configuration, false on every store,
 * (none) on a head office; every other line unchanged.
 * <p>
 * 3.6.0, opened from 3.5.0: app.version=3.6.0 on every configuration; the conventions module, convention.enabled (core's
 * application.properties says false, no other file has the line): "keys 124" and one line per configuration, false on
 * every store and every head office; every other line unchanged.
 * <p>
 * 3.6.0, the till's "Clients" button optional: the record gained pos.customer-selection.enabled (the store type file
 * says false; the EMTOP files configs/customers/erp-prod and dev/store-a, store-a-erp, store-test-nav say true): "keys
 * 125" and one line per configuration, true on those four stores, false on the other stores, (none) on a head office;
 * every other line unchanged.
 * <p>
 * 3.6.0, conventions step 5 (H1's prompt): configs/dev/headoffice.properties says convention.enabled=true (the dev
 * head office, as stores D and E): its line true; every other line unchanged.
 * <p>
 * 3.6.0, Réception transfert: the record gained transferreception.enabled (the store type file says false, no other file
 * has the line, the ParaFendri store included until its go-live): "keys 126" and one line per configuration, false on
 * every store, (none) on a head office; every other line unchanged.
 * <p>
 * 3.6.0, stock in all locations: the record gained locationstock.enabled (the store type file says false, no other
 * file has the line): "keys 127" and one line per configuration, false on every store, (none) on a head office; every
 * other line unchanged.
 * <p>
 * 3.7.0, sellers: the record gained seller.enabled (the store type file says false, no other file has the line): "keys
 * 128" and one line per configuration, false on every store, (none) on a head office; every other line unchanged.
 * <p>
 * 3.7.0, after 03dc6685 (ParaFendri's files): configs/happyness-from-scratch removed, its three configurations gone from
 * the record; the record written at 03dc6685 held a 129th key, U+FEFF then "#" (a byte order mark and a comment's #, read as a
 * key from a file saved with a BOM on that machine; no file of the repository has one): gone, "keys 128" again, one line
 * less per configuration; every other line unchanged.
 * <p>
 * 3.7.0, ZEN own stores (step Z1): configs/customers/zen-own-store.properties added (a store on the ERP, connector
 * zen): its configuration added to the record; every other line unchanged.
 * <p>
 * 3.7.0, ZEN own stores (step Z10): configs/customers/zen-own-headoffice.properties added (the head office of ZEN's own
 * stores, connector zen, supply NONE): its configuration added to the record; every other line unchanged.
 * <p>
 * 3.12.0, discounts per item: the record gained itemdiscount.enabled (the head office type file says false; the ZEN own head
 * office of configs/customers says true): "keys 129" and one line per configuration, true on that head office, false on the
 * others, (none) on a store; every other line unchanged.
 * <p>
 * 3.12.0, payment methods from the head office: the record gained paymentmethod.enabled (the head office type file says false, no
 * customer's file has the line): "keys 131" and one line per configuration, false on a head office, (none) on a store; ZEN's two
 * store files lost ownership.payment-methods=HEAD_OFFICE (LOCAL, the store type file's); every other line unchanged.
 * <p>
 * 3.12.0, settings sent to the stores: the record gained storesettings.enabled (the head office type file says false, no
 * customer's file has the line): one key more and one line per configuration, false on a head office, (none) on a store.
 * <p>
 * 3.13.0, company information sent to the stores: the record gained companyinfo.enabled, in the same way; true in
 * ParaFendri's head office file.
 * <p>
 * 3.12.0, sellers from the head office: the record gained ownership.sellers (LOCAL in both type files); seller.enabled is false on a
 * head office (its type file says it now).
 * <p>
 * 3.12.0, the new promotion offers: the record gained promotion.new-offers.enabled (core's application.properties says false, no
 * file of configs/ has the line): one key more and "false" in every configuration.
 * <p>
 * 3.13.0, ParaFendri's go-live: the lines of its two files alone changed (the store: promotions, loyalty, payment methods and
 * sellers HEAD_OFFICE, four modules off, the head office's address in its Tomcat; the head office: payment methods, sellers,
 * settings of the stores and new promotion offers on); every other configuration unchanged.
 * <p>
 * 3.13.0, users of the stores from the head office: the record gained ownership.users (LOCAL in both type files) and user.enabled (the
 * head office type file says false, (none) on a store; no customer's file has either line): two keys more, every other line unchanged.
 * <p>
 * 3.14.0, ERP jobs of the stores from the head office: the record gained storejobs.enabled (the head office type file says false, no
 * customer's file has the line): one key more and one line per configuration, false on a head office, (none) on a store.
 * <p>
 * 3.14.0, on without a line: paymentmethod.enabled, storesettings.enabled and seller.enabled true on every head office (its type file),
 * promotion.new-offers.enabled true in every configuration (core's application.properties). A store's seller.enabled is unchanged.
 */
class ConfigurationKeysProofTest {

	static final Path RECORD = Paths.get("src", "test", "resources", "config", "configuration-keys.txt");

	@TempDir
	Path folder;

	/** A configuration: its outside file (null: none) and the type it names (store when it names none). */
	static final class Configuration {
		final Path file;
		final String type;

		Configuration(Path file, String type) {
			this.file = file;
			this.type = type;
		}
	}

	Map<String, Configuration> configurations() throws IOException {
		Map<String, Configuration> configurations = new LinkedHashMap<>();
		for (String file : Installations.machineFiles()) {
			Path path = Installations.MACHINES.resolve(file);
			configurations.put("configs/" + file, new Configuration(path, Installations.typeOf(file)));
		}
		for (String file : Installations.configFiles()) {
			Path path = committed(file);
			configurations.put("configs/" + file, new Configuration(path, Installations.typeOf(file)));
		}
		configurations.put("no outside file, store", new Configuration(null, "store"));
		configurations.put("no outside file, headoffice", new Configuration(null, "headoffice"));
		return configurations;
	}

	/**
	 * A file of configs/ as committed (configs/local is edited on this machine), copied to a temporary folder (the file on
	 * disk when git cannot answer). Code cleanup step 8: upgraded (Installations.upgraded), as Zein will upgrade it.
	 */
	Path committed(String file) throws IOException {
		Path copy = folder.resolve("configs").resolve(file);
		Files.createDirectories(copy.getParent());
		byte[] content = null;
		try {
			Process git = new ProcessBuilder("git", "show", "HEAD:configs/" + file).directory(Repo.ROOT.toFile()).start();
			try (InputStream in = git.getInputStream()) {
				content = in.readAllBytes();
			}
			if (git.waitFor() != 0 || content.length == 0) {
				content = null;
			}
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
		Files.write(copy, content != null ? content : Files.readAllBytes(Installations.CONFIGS.resolve(file)));
		Properties lines = Installations.file(copy);
		Properties upgraded = Installations.upgraded(lines);
		if (!upgraded.equals(lines)) {
			try (OutputStream out = Files.newOutputStream(copy)) {
				upgraded.store(out, null);
			}
		}
		return copy;
	}

	/**
	 * A start of this configuration, as Spring Boot starts: the outside file named as by -Dzsretail.machine-file, then
	 * every EnvironmentPostProcessor (ConfigFileApplicationListener among them). Before the change (the record): the
	 * single application, its type named by the file (or, without a file, by -Dspring.profiles.active=headoffice).
	 * Since code cleanup step 6.5: the application of the configuration's type, as it prepares a start (its default
	 * properties and its profile, see support/Starts).
	 */
	static StandardEnvironment start(Configuration configuration) {
		Map<String, Object> systemProperties = new HashMap<>();
		if (configuration.file != null) {
			systemProperties.put(MachineFileEnvironmentPostProcessor.MACHINE_FILE_KEY, configuration.file.toString());
		}
		StandardEnvironment env = new StandardEnvironment();
		// Only what the test gives: the machine's own variables and properties must not change the record
		env.getPropertySources().replace(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME, new HashMap<>()));
		env.getPropertySources().replace(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME,
				new MapPropertySource(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME, new HashMap<>()));
		env.getPropertySources().addFirst(new MapPropertySource("test-system-properties", systemProperties));
		env.getPropertySources().addLast(
				new MapPropertySource("defaultProperties", new HashMap<>(ZsRetailApplication.defaults(configuration.type))));
		Set<String> profiles = new LinkedHashSet<>(Collections.singleton(configuration.type));
		profiles.addAll(Arrays.asList(env.getActiveProfiles()));
		env.setActiveProfiles(profiles.toArray(new String[0]));
		SpringApplication application = new SpringApplication();
		new ConfigFileApplicationListener()
				.onApplicationEvent(new ApplicationEnvironmentPreparedEvent(application, new String[0], env));
		return env;
	}

	/** Every key a configuration file names: the application*.properties of the classpath and every outside file. */
	static TreeSet<String> keys(Map<String, Configuration> configurations) throws IOException {
		TreeSet<String> keys = new TreeSet<>();
		for (Resource resource : new PathMatchingResourcePatternResolver()
				.getResources("classpath*:application*.properties")) {
			Properties properties = new Properties();
			try (InputStream in = resource.getInputStream()) {
				properties.load(in);
			}
			keys.addAll(properties.stringPropertyNames());
		}
		for (Configuration configuration : configurations.values()) {
			if (configuration.file != null) {
				keys.addAll(Installations.file(configuration.file).stringPropertyNames());
			}
		}
		keys.add(MachineFileEnvironmentPostProcessor.LOADED_KEY);
		// Code cleanup step 8: no file names the type any more; the application does (its default properties)
		keys.add("spring.profiles.active");
		keys.add("node.type");
		return keys;
	}

	static boolean secret(String key) {
		String lower = key.toLowerCase();
		return lower.contains("password") || lower.contains("secret") || lower.contains("api-key")
				|| lower.contains("token");
	}

	/** The value of a key as the application reads it; a secret as "(set)"; a path of this machine made relative. */
	String value(StandardEnvironment env, String key) {
		if (!env.containsProperty(key)) {
			return "(none)";
		}
		if (secret(key)) {
			return "(set)";
		}
		String value;
		try {
			value = env.getProperty(key);
		} catch (IllegalArgumentException unresolved) {
			value = "(unresolved: " + env.getPropertySources().stream()
					.filter(source -> source.containsProperty(key)).findFirst().map(source -> source.getProperty(key))
					.orElse(null) + ")";
		}
		return value == null ? "(null)" : value.replace(folder.toString(), "<copy>").replace(Repo.ROOT.toString(), "<repo>")
				.replace('\\', '/');
	}

	List<String> record() throws IOException {
		Map<String, Configuration> configurations = configurations();
		TreeSet<String> keys = keys(configurations);
		List<String> lines = new ArrayList<>();
		lines.add("keys " + keys.size());
		for (Map.Entry<String, Configuration> configuration : configurations.entrySet()) {
			lines.add("== " + configuration.getKey());
			StandardEnvironment env;
			try {
				env = start(configuration.getValue());
			} catch (RuntimeException refused) {
				lines.add("refused: " + refused.getMessage());
				continue;
			}
			lines.add("profiles=" + String.join(",", env.getActiveProfiles()));
			for (String key : keys) {
				lines.add(key + "=" + value(env, key));
			}
		}
		return lines;
	}

	@Test
	@DisplayName("Every key of every configuration resolves as in the record made before the two applications")
	void sameKeysAsRecorded() throws Exception {
		List<String> now = record();
		if (Boolean.getBoolean("configuration.proof.write")) {
			Files.createDirectories(RECORD.getParent());
			Files.write(RECORD, now, StandardCharsets.UTF_8);
		}
		List<String> recorded = Files.readAllLines(RECORD, StandardCharsets.UTF_8);
		// A floor against an empty record: 973 lines since configs/local left the repository (2026-10-11)
		assertTrue(recorded.size() > 900, "lines recorded: " + recorded.size());
		for (int i = 0; i < Math.max(now.size(), recorded.size()); i++) {
			assertEquals(i < recorded.size() ? recorded.get(i) : "(none)", i < now.size() ? now.get(i) : "(none)",
					"line " + (i + 1));
		}
	}
}
