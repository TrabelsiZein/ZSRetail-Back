package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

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

import com.digithink.zsretail.store.model.NumberCounter;

/**
 * 3.7.0, exchange step 3, part 3b: db/3.7.0/update.sql, section number-counter, creates number_counter in Hibernate's
 * form (every statement Hibernate writes for SQL Server, SQLServer2012Dialect, Spring's naming, word for word, so a
 * start with ddl-auto=update adds nothing), on a store database only (guarded by quick_quantity), and makes the row VOU.
 */
class NumberCounterTableTest {

	/** The statements Hibernate writes to create the table on SQL Server, one per line, without the ";". */
	static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(NumberCounter.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("number-counter-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				List<String> statements = new ArrayList<>();
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					String statement = line.trim();
					if (statement.endsWith(";")) {
						statement = statement.substring(0, statement.length() - 1).trim();
					}
					if (!statement.isEmpty()) {
						statements.add(statement);
					}
				}
				return statements;
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	/** Lower case, every run of white space one space: the script may wrap a statement and indent it. */
	static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	/** The section of db/3.7.0/update.sql, its comments removed. */
	static String section(String name) throws Exception {
		String whole;
		try (InputStream in = NumberCounterTableTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name + " in db/3.7.0/update.sql");
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}

	@Test
	@DisplayName("The section number-counter holds every statement Hibernate writes for the table, on a store, and the row")
	void scriptIsHibernatesForm() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals(2, ddl.size(), "the table and its unique key: " + ddl);
		String section = normalised(section("number-counter"));
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		assertTrue(section.contains("if object_id(n'quick_quantity', n'u') is not null and object_id(n'number_counter',"
				+ " n'u') is null"), "created on a store database only, once");
		assertTrue(section.contains("insert into number_counter (code, counter_month, last_value) values ('vou', '', 0)"),
				"the row VOU made, no number taken");
	}
}
