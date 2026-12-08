package com.digithink.zsretail.core.loyaltyimport;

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

import com.digithink.zsretail.core.loyaltyimport.model.LoyaltyImportLine;
import com.digithink.zsretail.core.loyaltyimport.model.LoyaltyImportRun;

/**
 * 3.7.0, loyalty members step 2b: db/3.7.0/update.sql, section loyalty-import, creates loyalty_import_run and
 * loyalty_import_line in Hibernate's form (every statement Hibernate writes for SQL Server, word for word: a start with
 * ddl-auto=update adds nothing), on every database, once.
 */
class LoyaltyImportTablesTest {

	static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(LoyaltyImportRun.class)
					.addAnnotatedClass(LoyaltyImportLine.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("loyalty-import-ddl", ".sql");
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

	static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	static String section(String name) throws Exception {
		String whole;
		try (InputStream in = LoyaltyImportTablesTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name + " in db/3.7.0/update.sql");
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}

	@Test
	@DisplayName("The section loyalty-import holds every statement Hibernate writes for the two tables, word for word,"
			+ " each guarded so a second run changes nothing")
	void scriptIsHibernatesForm() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals(3, ddl.size(), "the two tables and the lines' index: " + ddl);
		String section = normalised(section("loyalty-import"));
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		assertTrue(section.contains("if object_id(n'loyalty_import_run', n'u') is null"));
		assertTrue(section.contains("if object_id(n'loyalty_import_line', n'u') is null"));
		assertTrue(section.contains("name = n'ix_loyalty_import_line_run'"));
	}
}
