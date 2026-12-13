package com.digithink.zsretail.headoffice.service;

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
import java.util.stream.Collectors;

import javax.persistence.Entity;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.type.filter.AnnotationTypeFilter;

/**
 * 3.7.0, exchange step 3, part 3c: db/3.7.0/update.sql, section ho-vouchers, creates ho_voucher and ho_voucher_use in
 * Hibernate's form (every statement Hibernate writes for them on SQL Server, word for word, so a start with
 * ddl-auto=update adds nothing), on a head office database only (guarded by ho_store), and loads the vouchers of the
 * return copies already at the head office once (source LOADED).
 */
class HoVoucherTablesTest {

	private static final String[] TABLES = { "ho_voucher", "ho_voucher_use" };

	@Test
	@DisplayName("every statement Hibernate writes for the two tables is in the section, guarded")
	void sameStatements() throws Exception {
		List<String> ddl = hibernateDdl().stream().filter(HoVoucherTablesTest::aboutTheTables).collect(Collectors.toList());
		String section = normalised(section("ho-vouchers"));
		assertTrue(ddl.size() >= 8, String.join("\n", ddl));
		for (String statement : ddl) {
			assertTrue(section.contains(statement), "missing in the section: " + statement);
		}
		assertTrue(section.contains("if object_id(n'ho_store', n'u') is not null and object_id(n'ho_voucher', n'u') is null"),
				section);
		assertTrue(section.contains("if object_id(n'ho_store', n'u') is not null and object_id(n'ho_voucher_use', n'u') is null"),
				section);
	}

	@Test
	@DisplayName("the vouchers of the return copies are loaded once, closed when the return is cancelled or its rest given up")
	void loadsTheReturnCopies() throws Exception {
		String section = normalised(section("ho-vouchers"));
		assertTrue(section.contains("insert into ho_voucher"), section);
		assertTrue(section.contains("from ho_return"), section);
		assertTrue(section.contains("'loaded'"), section);
		assertTrue(section.contains("where r.voucher_number is not null"), section);
		assertTrue(section.contains("not exists (select 1 from ho_voucher v where v.store_id = r.store_id and v.voucher_number = r.voucher_number)"),
				section);
		assertTrue(section.contains("when r.status = 'cancelled' or coalesce(r.voucher_forfeited_amount, 0) > 0 then 'closed'"),
				section);
	}

	private static boolean aboutTheTables(String statement) {
		for (String table : TABLES) {
			if (statement.startsWith("create table " + table + " ") || statement.startsWith("alter table " + table + " ")
					|| statement.matches("create (unique )?index \\w+ on " + table + " .*")) {
				return true;
			}
		}
		return false;
	}

	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			MetadataSources sources = new MetadataSources(registry);
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core.model", "com.digithink.zsretail.headoffice.model" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					sources.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				}
			}
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("ho-vouchers-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				List<String> statements = new ArrayList<>();
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					String statement = normalised(line);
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

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String section(String name) throws Exception {
		String whole;
		try (InputStream in = HoVoucherTablesTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertEquals(true, start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
