package com.digithink.zsretail.core.convention;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * 3.6.0, conventions step 2, part B3: sales_header.convention_id, sales_header.convention_card_id and
 * sales_line.convention_id in db/3.6.0/update.sql are the columns Hibernate writes (SQLServer2012Dialect, Spring's
 * naming): a start before the script adds the same columns, the script then adds nothing. Nullable, no default, no
 * foreign key, no index on them from Hibernate (none for a plain Long). Limits L1 adds sales_header.convention_use,
 * sales_line.convention_amount, Hibernate's index of the return lines, and the script's own filtered index of the
 * counts (ix_sales_header_convention_card).
 */
class SaleConventionColumnsTest {

	@Test
	@DisplayName("Hibernate's sales_header and sales_line have the three bigint columns; the script adds the same, guarded")
	void sameColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String header = table(ddl, "sales_header");
		String line = table(ddl, "sales_line");
		assertEquals("convention_id bigint", column(header, "convention_id"));
		assertEquals("convention_card_id bigint", column(header, "convention_card_id"));
		assertEquals("convention_id bigint", column(line, "convention_id"));
		assertTrue(ddl.stream().noneMatch(s -> s.contains("references convention")
				&& (s.startsWith("alter table sales_header") || s.startsWith("alter table sales_line"))), "no foreign key");
		assertTrue(ddl.stream().noneMatch(s -> s.startsWith("create index") && s.contains("convention")
				&& s.contains("sales_")), "no index");

		String script = normalised(script());
		assertTrue(script.contains("if object_id(n'sales_header', n'u') is not null and col_length(n'sales_header', "
				+ "n'convention_id') is null alter table sales_header add convention_id bigint;"));
		assertTrue(script.contains("if object_id(n'sales_header', n'u') is not null and col_length(n'sales_header', "
				+ "n'convention_card_id') is null alter table sales_header add convention_card_id bigint;"));
		assertTrue(script.contains("if object_id(n'sales_line', n'u') is not null and col_length(n'sales_line', "
				+ "n'convention_id') is null alter table sales_line add convention_id bigint;"));
		assertFalse(script.contains("on sales_line (convention"), "no index on sales_line");
	}

	@Test
	@DisplayName("Limits L1: convention_use (bit) and convention_amount (float) as Hibernate writes them, the return lines'"
			+ " index in Hibernate's form, the filtered index of the counts written by the script only")
	void limitsColumnsAndIndexes() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals("convention_use bit", column(table(ddl, "sales_header"), "convention_use"));
		assertEquals("convention_amount double precision", column(table(ddl, "sales_line"), "convention_amount"));
		assertTrue(ddl.contains("create index ix_return_line_original_sales_line on return_line (original_sales_line_id);"),
				"Hibernate's index of ReturnLine");
		assertTrue(ddl.stream().noneMatch(s -> s.contains("ix_sales_header_convention_card")), "not Hibernate's");

		String script = normalised(script());
		assertTrue(script.contains("if object_id(n'sales_header', n'u') is not null and col_length(n'sales_header', "
				+ "n'convention_use') is null alter table sales_header add convention_use bit;"));
		assertTrue(script.contains("if object_id(n'sales_line', n'u') is not null and col_length(n'sales_line', "
				+ "n'convention_amount') is null alter table sales_line add convention_amount double precision;"));
		assertTrue(script.contains("create index ix_return_line_original_sales_line on return_line (original_sales_line_id);"));
		assertTrue(script.contains("not exists (select 1 from sys.indexes where name = n'ix_sales_header_convention_card'"
				+ " and object_id = object_id(n'sales_header'))"), "guarded by name");
		assertTrue(script.contains("create index ix_sales_header_convention_card on sales_header (convention_card_id,"
				+ " completed_date) include (status, convention_use) where convention_card_id is not null"), "filtered");
	}

	private static String column(String createTable, String name) {
		Matcher m = Pattern.compile("[(,] ?(" + name + " [^,)]*)").matcher(createTable);
		assertTrue(m.find(), createTable);
		return m.group(1).trim();
	}

	private static String table(List<String> ddl, String name) {
		List<String> found = ddl.stream().filter(s -> s.startsWith("create table " + name + " ")).collect(Collectors.toList());
		assertEquals(1, found.size(), name);
		return found.get(0);
	}

	/** Hibernate's statements over every entity of core (their references), normalised. */
	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			MetadataSources sources = new MetadataSources(registry);
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core.model",
					"com.digithink.zsretail.core.convention.model" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					sources.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				}
			}
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("sales-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(SaleConventionColumnsTest::normalised)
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

	private static String script() throws Exception {
		try (InputStream in = SaleConventionColumnsTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
