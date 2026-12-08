package com.digithink.zsretail.store.holink.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;

/**
 * 3.7.0, loyalty members step 1 clean-up: the store's link columns a member's name reaches (hol_down_record.record_name,
 * reason, info; hol_loyalty_member_copy.last_error; hol_exchange_log.error) are nvarchar of their length in Hibernate's
 * DDL and in db/3.7.0/update.sql (section arabic-names, each changed from varchar keeping its nullability). The Arabic
 * name through each: DownRecordLogTest.arabicTexts, LinkExchangeLogTest.arabicError and, over the link,
 * SharedLoyaltyRoundTripTest.arabicNameThroughTheLink (network-tests).
 */
class ArabicNameColumnsTest {

	private static final String[][] COLUMNS = { { "hol_down_record", "record_name", "255" },
			{ "hol_down_record", "reason", "1000" }, { "hol_down_record", "info", "1000" },
			{ "hol_loyalty_member_copy", "last_error", "1000" }, { "hol_exchange_log", "error", "1000" } };

	@Test
	@DisplayName("The five columns: nvarchar in Hibernate's DDL, changed by the section from varchar, nullability kept")
	void columns() throws Exception {
		List<String> ddl = hibernateDdl();
		String section = normalised(section("arabic-names"));
		for (String[] c : COLUMNS) {
			String table = c[0];
			String name = c[1];
			String type = "nvarchar(" + c[2] + ")";
			List<String> create = ddl.stream().filter(s -> s.startsWith("create table " + table + " "))
					.collect(Collectors.toList());
			assertEquals(1, create.size(), table);
			Matcher m = Pattern.compile("[(,] ?(" + name + " [a-z0-9]+(\\(\\d+\\))?)").matcher(create.get(0));
			assertTrue(m.find(), table + "." + name);
			assertEquals(name + " " + type, m.group(1), "Hibernate: " + table + "." + name);
			String guard = "if exists (select 1 from sys.columns where object_id = object_id(n'" + table + "') and name = n'"
					+ name + "' and system_type_id = type_id(n'varchar') and max_length between 1 and " + c[2]
					+ " and is_nullable = ";
			assertTrue(section.contains(guard + "0) alter table " + table + " alter column " + name + " " + type
					+ " not null;"), table + "." + name + " not null");
			assertTrue(section.contains(guard + "1) alter table " + table + " alter column " + name + " " + type + " null;"),
					table + "." + name + " null");
		}
	}

	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(DownRecord.class)
					.addAnnotatedClass(LoyaltyMemberCopy.class).addAnnotatedClass(LinkExchange.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("arabic-names-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(ArabicNameColumnsTest::normalised)
						.collect(Collectors.toList());
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String section(String name) throws Exception {
		String whole;
		try (InputStream in = ArabicNameColumnsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
