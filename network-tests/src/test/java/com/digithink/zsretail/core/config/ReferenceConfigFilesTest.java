package com.digithink.zsretail.core.config;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.ConfigurationProperties;

import com.digithink.zsretail.core.support.Repo;

/**
 * 3.6.0: the two reference outside files, docs/config/reference-store.properties and reference-headoffice.properties,
 * hold every configuration key the code reads, and nothing else. A key "is in" a file as an active line (key=value) or a
 * commented one (#key=value, no space after #). The keys the code reads, by the application that reads them:
 * <ul>
 * <li>the sources of every project's src/main/java, outside comments: ${key...} (@Value and placeholders),
 * getProperty("key"), the constants named ..._KEY = "key", @ConditionalOnProperty(name = "key"); a key read by core or
 * erp-api is read by both applications, by store or headoffice by that one;</li>
 * <li>the connectors' settings (@ConfigurationProperties classes: every field, nested classes included), for the types
 * each connector runs on ({@link #CONNECTOR_TYPES});</li>
 * <li>the lines of core's application.properties (both) and of each type file (its type): the keys read through a
 * prefix in the code (the communication providers') are all there;</li>
 * <li>the Spring keys a deployment sets ({@link #DEPLOYMENT_KEYS}).</li>
 * </ul>
 * Then: what is not configuration ({@link #NOT_CONFIGURATION}) is dropped, and what makes no sense for a type
 * ({@link #NOT_FOR_STORE}, {@link #NOT_FOR_HEAD_OFFICE}) is left out of its file. Families whose names the installer
 * chooses ({@link #FAMILIES}) need one example line and accept any name.
 */
class ReferenceConfigFilesTest {

	private static final String STORE = "store";
	private static final String HEAD_OFFICE = "headoffice";
	private static final List<String> BOTH = Arrays.asList(STORE, HEAD_OFFICE);

	/** Read by the code but not configuration: fixed inside the WAR, set by the application itself, or refused. */
	static final Map<String, String> NOT_CONFIGURATION = new TreeMap<>();
	/** Read by core (both applications) but meaningless on a store, with the reason. */
	static final Map<String, String> NOT_FOR_STORE = new TreeMap<>();
	/** Read by core (both applications) but meaningless on a head office, with the reason. */
	static final Map<String, String> NOT_FOR_HEAD_OFFICE = new TreeMap<>();
	/** The types each connector runs on (its keys go in those files only). */
	static final Map<String, List<String>> CONNECTOR_TYPES = new LinkedHashMap<>();
	/** The Spring keys a deployment sets (not read by our code, read by Spring Boot). */
	static final List<String> DEPLOYMENT_KEYS = Arrays.asList("spring.datasource.url", "spring.datasource.username",
			"spring.datasource.password", "server.port", "logging.file.name", "logging.level.root");
	/** Key families whose last part the installer names: one example line each, any name accepted. */
	static final List<String> FAMILIES = Arrays.asList("communication.sms.http.field.", "communication.sms.http.header.");

	static {
		String fixed = "fixed inside the WAR (application.properties), never changed by an installation";
		for (String key : Arrays.asList("server.servlet.context-path", "spring.servlet.multipart.max-file-size",
				"spring.servlet.multipart.max-request-size", "spring.datasource.driverClassName",
				"spring.jpa.properties.hibernate.dialect", "spring.jpa.hibernate.ddl-auto")) {
			NOT_CONFIGURATION.put(key, fixed);
		}
		NOT_CONFIGURATION.put("app.version", "the build's version, written into the WAR by Maven");
		NOT_CONFIGURATION.put("catalina.base", "Tomcat's own folder, where the outside file is looked for");
		NOT_CONFIGURATION.put("zsretail.machine-file", "a system property naming the outside file, not a line of it");
		NOT_CONFIGURATION.put("zsretail.application.type", "set by the application itself (the WAR is the type)");
		NOT_CONFIGURATION.put("zsretail.context-name", "set by the application itself (the web context's name)");
		NOT_CONFIGURATION.put("spring.profiles.active", "a type line: refused at startup since code cleanup step 8");
		NOT_CONFIGURATION.put("node.type", "a type line: refused at startup since code cleanup step 8");
		NOT_CONFIGURATION.put("application.standalone", "removed at task 9.3: refused at startup");

		String hoOnly = "a head office setting: a store never reads it";
		for (String key : Arrays.asList("headoffice.stock.enabled", "headoffice.supply.source",
				"headoffice.storeorders.post", "headoffice.offline-after-seconds", "itemdiscount.enabled",
				"paymentmethod.enabled", "storesettings.enabled", "companyinfo.enabled", "storejobs.enabled", "user.enabled")) {
			NOT_FOR_STORE.put(key, hoOnly);
		}
		// 3.7.0, ZEN own stores (step Z1): a ZEN store's file carries the address, the company, the credentials, the VAT
		// and the timeouts only; the API path and the page names are the connector's defaults (never in a store's file);
		// the rest is the franchise head office's (catalogue engine, supply invoices, store orders, item images)
		String zenDefault = "a ZEN default (API path, page name): never written in a store's file";
		for (String key : Arrays.asList("erp.zen.api-path", "erp.zen.page.stock-points", "erp.zen.page.categories",
				"erp.zen.page.barcodes", "erp.zen.barcode-page-size")) {
			NOT_FOR_STORE.put(key, zenDefault);
		}
		String zenHeadOffice = "a setting of ZEN's franchise head office: a ZEN own store never reads it";
		for (String key : Arrays.asList("erp.zen.packet-size", "erp.zen.dry-run", "erp.zen.invoices.page",
				"erp.zen.invoices.lines-expand", "erp.zen.invoices.api-path", "erp.zen.invoices.number-prefix",
				"erp.zen.invoices.page-size", "erp.zen.invoices.seller-name", "erp.zen.order.mode",
				"erp.zen.products.url", "erp.zen.products.api-key")) {
			NOT_FOR_STORE.put(key, zenHeadOffice);
		}
		String storeModule = "a store module: true on a head office stops the startup";
		for (String key : Arrays.asList("rfid.enabled", "warranty.enabled", "storeorders.enabled", "eventlog.enabled",
				"pos.customer-selection.enabled", "transferreception.enabled", "locationstock.enabled")) {
			NOT_FOR_HEAD_OFFICE.put(key, storeModule);
		}
		String tables = "table service at the till: a head office never sells";
		NOT_FOR_HEAD_OFFICE.put("pos.table-management.enabled", tables);
		NOT_FOR_HEAD_OFFICE.put("pos.table-management.table-count", tables);
		NOT_FOR_HEAD_OFFICE.put("erp.parafendri.b2c-payment-classes", "read when a ticket is sent: a head office never sells");
		NOT_FOR_HEAD_OFFICE.put("sales.upstream", "a head office never sells: a non-empty value stops the startup");
		String link = "the head office link is a store's: headoffice.url on a head office stops the startup";
		for (String key : Arrays.asList("headoffice.url", "headoffice.api-key", "headoffice.heartbeat-interval-seconds",
				"headoffice.pull.interval-seconds", "headoffice.copies-down.read-timeout-seconds",
				"headoffice.loyalty-push.interval-seconds", "headoffice.sales-push.interval-seconds",
				"headoffice.sales-push.batch-size", "headoffice.sales-push.from-date",
				"headoffice.supply-push.interval-seconds", "headoffice.log-retention-days")) {
			NOT_FOR_HEAD_OFFICE.put(key, link);
		}

		// EMTOP: a store on NAV (no head office ability). Happyness and ZEN: a head office (catalogue by points de
		// stock, supply invoices, ZEN's store orders); their stores run with erp.connector=none. ParaFendri: a store
		// (tickets whole) and a head office (the catalogue of every point de stock).
		CONNECTOR_TYPES.put("emtop", Arrays.asList(STORE));
		CONNECTOR_TYPES.put("happyness", Arrays.asList(HEAD_OFFICE));
		CONNECTOR_TYPES.put("zen", BOTH); // 3.7.0, step Z1: its own stores too (a store on the ERP)
		CONNECTOR_TYPES.put("parafendri", BOTH);
	}

	private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([a-z][A-Za-z0-9-]*(?:\\.[A-Za-z0-9-]+)+)");
	private static final Pattern GET_PROPERTY = Pattern
			.compile("getProperty\\(\"([a-z][A-Za-z0-9-]*(?:\\.[A-Za-z0-9-]+)+)\"");
	private static final Pattern KEY_CONSTANT = Pattern
			.compile("static final String \\w+_KEY = \"([a-z][A-Za-z0-9-]*(?:\\.[A-Za-z0-9-]+)+)\"");
	private static final Pattern CONDITIONAL = Pattern
			.compile("@ConditionalOnProperty\\(\\s*name\\s*=\\s*\"([a-z][A-Za-z0-9.-]+)\"");
	private static final Pattern FILE_KEY = Pattern.compile("^#?([a-z][A-Za-z0-9-]*(?:\\.[A-Za-z0-9-]+)+)=");

	@Test
	@DisplayName("Every key a store reads is in docs/config/reference-store.properties, and only those")
	void storeFile() {
		check(STORE, "docs/config/reference-store.properties");
	}

	@Test
	@DisplayName("Every key a head office reads is in docs/config/reference-headoffice.properties, and only those")
	void headOfficeFile() {
		check(HEAD_OFFICE, "docs/config/reference-headoffice.properties");
	}

	@Test
	@DisplayName("The lists of the test name keys the code really reads (no stale exclusion)")
	void exclusionsAreRead() {
		Map<String, String> read = new TreeMap<>();
		read.putAll(keysRead(STORE));
		read.putAll(keysRead(HEAD_OFFICE));
		Set<String> unknown = new TreeSet<>();
		for (String key : NOT_FOR_STORE.keySet()) {
			if (!read.containsKey(key)) {
				unknown.add(key + " (NOT_FOR_STORE)");
			}
		}
		for (String key : NOT_FOR_HEAD_OFFICE.keySet()) {
			if (!read.containsKey(key)) {
				unknown.add(key + " (NOT_FOR_HEAD_OFFICE)");
			}
		}
		assertTrue(unknown.isEmpty(), "No code reads these keys any more: remove them from ReferenceConfigFilesTest's"
				+ " lists: " + unknown);
	}

	private static void check(String type, String file) {
		Map<String, String> read = keysRead(type);
		Map<String, String> notHere = STORE.equals(type) ? NOT_FOR_STORE : NOT_FOR_HEAD_OFFICE;
		Set<String> expected = new TreeSet<>(read.keySet());
		expected.removeAll(notHere.keySet());
		Set<String> inFile = keysOf(Repo.ROOT.resolve(file), false);

		List<String> problems = new ArrayList<>();
		for (String key : expected) {
			if (!inFile.contains(key)) {
				problems.add("missing: " + key + " (read by " + read.get(key) + "): add it to " + file
						+ " (key=value when mandatory, #key=default when optional, an explanation above it)");
			}
		}
		for (String family : FAMILIES) {
			if (inFile.stream().noneMatch(key -> key.startsWith(family))) {
				problems.add("missing: one example line of " + family + "<name> in " + file);
			}
		}
		for (String key : inFile) {
			boolean family = FAMILIES.stream().anyMatch(key::startsWith);
			if (notHere.containsKey(key)) {
				problems.add("not for this type: " + key + " is in " + file + " (" + notHere.get(key) + "): remove it");
			} else if (NOT_CONFIGURATION.containsKey(key)) {
				problems.add("not configuration: " + key + " is in " + file + " (" + NOT_CONFIGURATION.get(key)
						+ "): remove it");
			} else if (!family && !expected.contains(key)) {
				problems.add("stale: " + key + " is in " + file + " but no code of a " + type + " reads it: remove it,"
						+ " or teach ReferenceConfigFilesTest how the code reads it");
			}
		}
		assertEquals("", String.join("\n", problems), file + " is not the complete list of the keys a " + type
				+ " reads (" + expected.size() + " keys expected)");
	}

	/** Every configuration key the given application reads, with where it is read. */
	static Map<String, String> keysRead(String type) {
		Map<String, String> keys = new TreeMap<>();
		for (String project : Arrays.asList("erp-api", "core", type)) {
			scanSources(Repo.ROOT.resolve(project).resolve("src/main/java"), project, keys);
		}
		for (Map.Entry<String, List<String>> connector : CONNECTOR_TYPES.entrySet()) {
			if (connector.getValue().contains(type)) {
				Path sources = Repo.ROOT.resolve("connectors").resolve(connector.getKey()).resolve("src/main/java");
				scanSources(sources, "connectors/" + connector.getKey(), keys);
				settingsKeys(sources, "connectors/" + connector.getKey(), keys);
			}
		}
		for (String key : keysOf(Repo.ROOT.resolve("core/src/main/resources/application.properties"), true)) {
			keys.putIfAbsent(key, "core application.properties");
		}
		String typeFile = STORE.equals(type) ? "store/src/main/resources/application-store.properties"
				: "headoffice/src/main/resources/application-headoffice.properties";
		for (String key : keysOf(Repo.ROOT.resolve(typeFile), true)) {
			keys.putIfAbsent(key, typeFile);
		}
		for (String key : DEPLOYMENT_KEYS) {
			keys.putIfAbsent(key, "Spring Boot (a deployment sets it)");
		}
		keys.keySet().removeAll(NOT_CONFIGURATION.keySet());
		// A connector's keys in the files of the types it runs on only (core names none, the scan above is per type)
		for (Map.Entry<String, List<String>> connector : CONNECTOR_TYPES.entrySet()) {
			if (!connector.getValue().contains(type)) {
				keys.keySet().removeIf(key -> key.startsWith("erp." + connector.getKey() + "."));
			}
		}
		return keys;
	}

	private static void scanSources(Path sources, String project, Map<String, String> keys) {
		if (!Files.isDirectory(sources)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(sources)) {
			for (Path file : walk.filter(p -> p.toString().endsWith(".java")).collect(Collectors.toList())) {
				String code = withoutComments(new String(Files.readAllBytes(file), StandardCharsets.UTF_8));
				String where = project + " " + file.getFileName();
				for (Pattern pattern : Arrays.asList(PLACEHOLDER, GET_PROPERTY, KEY_CONSTANT, CONDITIONAL)) {
					Matcher m = pattern.matcher(code);
					while (m.find()) {
						keys.putIfAbsent(m.group(1), where);
					}
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	/** The code without its comments (javadoc and // lines): a key named in a comment is not read. */
	private static String withoutComments(String code) {
		String noBlocks = code.replaceAll("(?s)/\\*.*?\\*/", "");
		return Arrays.stream(noBlocks.split("\n")).map(line -> {
			int slashes = line.indexOf("//");
			return slashes >= 0 && !line.substring(0, slashes).contains("\"") ? line.substring(0, slashes) : line;
		}).collect(Collectors.joining("\n"));
	}

	/** The keys of a connector's @ConfigurationProperties classes: every field, the nested classes' under their name. */
	private static void settingsKeys(Path sources, String project, Map<String, String> keys) {
		try (Stream<Path> walk = Files.walk(sources)) {
			for (Path file : walk.filter(p -> p.toString().endsWith("Properties.java")).collect(Collectors.toList())) {
				String className = sources.relativize(file).toString().replace('\\', '/').replace('/', '.')
						.replaceAll("\\.java$", "");
				Class<?> settings = Class.forName(className);
				ConfigurationProperties annotation = settings.getAnnotation(ConfigurationProperties.class);
				if (annotation == null) {
					continue;
				}
				String prefix = annotation.prefix().isEmpty() ? annotation.value() : annotation.prefix();
				fields(settings, prefix, project + " " + settings.getSimpleName(), keys);
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		} catch (ClassNotFoundException e) {
			throw new IllegalStateException(e);
		}
	}

	private static void fields(Class<?> type, String prefix, String where, Map<String, String> keys) {
		for (Field field : type.getDeclaredFields()) {
			if (Modifier.isStatic(field.getModifiers())) {
				continue;
			}
			String key = prefix + "." + kebab(field.getName());
			if (field.getType().getDeclaringClass() != null && field.getType().getDeclaringClass().equals(type)) {
				fields(field.getType(), key, where, keys);
			} else {
				keys.putIfAbsent(key, where);
			}
		}
	}

	private static String kebab(String name) {
		return name.replaceAll("([a-z0-9])([A-Z])", "$1-$2").toLowerCase();
	}

	/**
	 * The keys of a properties file: its active key lines (key=...), and its commented ones (#key=...) unless activeOnly
	 * (the files inside the WAR: their commented lines are examples, not keys read by default).
	 */
	static Set<String> keysOf(Path file, boolean activeOnly) {
		Set<String> keys = new LinkedHashSet<>();
		try {
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
				String trimmed = line.trim();
				Matcher m = FILE_KEY.matcher(trimmed);
				if (m.find() && !(activeOnly && trimmed.startsWith("#"))) {
					keys.add(m.group(1));
				}
			}
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
		return keys;
	}
}
