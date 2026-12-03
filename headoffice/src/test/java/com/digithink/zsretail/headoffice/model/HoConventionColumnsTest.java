package com.digithink.zsretail.headoffice.model;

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
 * 3.6.0, conventions step 6, part U1: the columns db/3.6.0/update.sql adds to ho_ticket, ho_ticket_line, ho_return and
 * ho_return_line are the ones Hibernate writes (SQLServer2012Dialect, Spring's naming): a head office started before
 * the script gets the same columns, the script then adds only the indexes. Each statement guarded by its table (a store
 * made since 2.3 has none) and its column (a second run changes nothing); the two filtered indexes are the script's only.
 */
public class HoConventionColumnsTest {

	private static final String[][] COLUMNS = {
			{ "ho_ticket", "convention_code", "nvarchar(30)" },
			{ "ho_ticket", "convention_card_number", "nvarchar(40)" },
			{ "ho_ticket", "convention_use", "bit" },
			{ "ho_ticket", "convention_amount", "double precision" },
			{ "ho_ticket_line", "convention_amount", "double precision" },
			{ "ho_return", "convention_code", "nvarchar(30)" },
			{ "ho_return", "convention_card_number", "nvarchar(40)" },
			{ "ho_return", "original_completed_date", "datetime2" },
			{ "ho_return", "convention_amount", "double precision" },
			{ "ho_return_line", "convention_amount", "double precision" },
			// Step 5, part B2: the Relevé's figures of the ticket and return copies
			{ "ho_ticket", "convention_public_amount", "double precision" },
			{ "ho_ticket", "convention_paid_amount", "double precision" },
			{ "ho_return", "convention_public_amount", "double precision" },
			{ "ho_return", "convention_paid_amount", "double precision" } };

	@Test
	@DisplayName("Hibernate's columns (nvarchar for the codes) are the script's, each guarded by its table and column")
	void sameColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String script = normalised(script());
		for (String[] column : COLUMNS) {
			String table = column[0];
			String name = column[1];
			assertEquals(name + " " + column[2], column(table(ddl, table), name), table + "." + name);
			assertTrue(script.contains("if object_id(n'" + table + "', n'u') is not null and col_length(n'" + table
					+ "', n'" + name + "') is null alter table " + table + " add " + name + " " + column[2] + ";"),
					"in the script, guarded: " + table + "." + name);
		}
		assertTrue(ddl.stream().noneMatch(s -> s.startsWith("create index") && s.contains(" on ho_")
				&& s.contains("convention")), "no index of Hibernate's on them");
	}

	@Test
	@DisplayName("The two filtered indexes of a card's counts, guarded by table, column and name, the script's only")
	void filteredIndexes() throws Exception {
		String script = normalised(script());
		assertTrue(script.contains("if object_id(n'ho_ticket', n'u') is not null and col_length(n'ho_ticket',"
				+ " n'convention_card_number') is not null and not exists (select 1 from sys.indexes where name ="
				+ " n'ix_ho_ticket_convention_card' and object_id = object_id(n'ho_ticket'))"));
		assertTrue(script.contains("create index ix_ho_ticket_convention_card on ho_ticket (convention_card_number,"
				+ " convention_code, completed_date) include (status, convention_use, convention_amount, store_id)"
				+ " where convention_card_number is not null"));
		assertTrue(script.contains("if object_id(n'ho_return', n'u') is not null and col_length(n'ho_return',"
				+ " n'convention_card_number') is not null and not exists (select 1 from sys.indexes where name ="
				+ " n'ix_ho_return_convention_card' and object_id = object_id(n'ho_return'))"));
		assertTrue(script.contains("create index ix_ho_return_convention_card on ho_return (convention_card_number,"
				+ " convention_code, original_completed_date) include (status, convention_amount, store_id)"
				+ " where convention_card_number is not null"));
		assertTrue(script.indexOf("ix_ho_ticket_convention_card") < script.indexOf("update app_version set version"),
				"before the version is set");
	}

	private static String column(String createTable, String name) {
		Matcher m = Pattern.compile("[(,] ?(" + name + " [^,]*?)(?=, |\\) ?;|, primary key)").matcher(createTable);
		assertTrue(m.find(), name + " in " + createTable);
		return m.group(1).trim();
	}

	private static String table(List<String> ddl, String name) {
		List<String> found = ddl.stream().filter(s -> s.startsWith("create table " + name + " ")).collect(Collectors.toList());
		assertEquals(1, found.size(), name);
		return found.get(0);
	}

	/** Hibernate's statements over the entities of core and of the head office, normalised (also HoHistoryIndexesTest). */
	public static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			MetadataSources sources = new MetadataSources(registry);
			ClassPathScanningCandidateComponentProvider scan = new ClassPathScanningCandidateComponentProvider(false);
			scan.addIncludeFilter(new AnnotationTypeFilter(Entity.class));
			for (String base : new String[] { "com.digithink.zsretail.core", "com.digithink.zsretail.headoffice" }) {
				for (BeanDefinition entity : scan.findCandidateComponents(base)) {
					sources.addAnnotatedClass(Class.forName(entity.getBeanClassName()));
				}
			}
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("ho-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(HoConventionColumnsTest::normalised)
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
		try (InputStream in = HoConventionColumnsTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
