package com.digithink.zsretail.core.model;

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

import javax.persistence.Entity;

/**
 * 3.8.0, loyalty member levels, step B1: db/3.8.0/update.sql, section loyalty-levels, adds what Hibernate writes for
 * the programme's levels and (B2) the member's level and last purchase (SQLServer2012Dialect, Spring's naming), word for
 * word, each statement guarded: a start with ddl-auto=update before the script adds the same, the script then adds
 * nothing. Nullable columns, no default, no data.
 */
class LoyaltyLevelsScriptTest {

	@Test
	@DisplayName("The two programme columns and the levels table with its foreign key: Hibernate's form, guarded, no data")
	void scriptIsHibernatesForm() throws Exception {
		List<String> ddl = hibernateDdl();
		String program = table(ddl, "loyalty_program");
		assertEquals("levels_enabled bit", column(program, "levels_enabled"));
		assertEquals("level_validity_months int", column(program, "level_validity_months"));

		List<String> levels = ddl.stream().filter(s -> s.contains("loyalty_program_level")).collect(Collectors.toList());
		assertEquals(2, levels.size(), "the table and its foreign key: " + levels);

		String section = section("loyalty-levels");
		assertTrue(section.contains("if object_id(n'loyalty_program', n'u') is not null and col_length(n'loyalty_program', "
				+ "n'levels_enabled') is null alter table loyalty_program add levels_enabled bit;"), section);
		assertTrue(section.contains("if object_id(n'loyalty_program', n'u') is not null and col_length(n'loyalty_program', "
				+ "n'level_validity_months') is null alter table loyalty_program add level_validity_months int;"), section);
		// B2: the member's level and last purchase
		String member = table(ddl, "loyalty_member");
		assertEquals("level_name nvarchar(50)", column(member, "level_name"));
		assertEquals("last_purchase_at datetime2", column(member, "last_purchase_at"));
		assertTrue(section.contains("if object_id(n'loyalty_member', n'u') is not null and col_length(n'loyalty_member', "
				+ "n'level_name') is null alter table loyalty_member add level_name nvarchar(50);"), section);
		assertTrue(section.contains("if object_id(n'loyalty_member', n'u') is not null and col_length(n'loyalty_member', "
				+ "n'last_purchase_at') is null alter table loyalty_member add last_purchase_at datetime2;"), section);
		// B5: the reclassification asked
		assertEquals("levels_reclass_requested_at datetime2", column(program, "levels_reclass_requested_at"));
		assertTrue(section.contains("if object_id(n'loyalty_program', n'u') is not null and col_length(n'loyalty_program', "
				+ "n'levels_reclass_requested_at') is null alter table loyalty_program add levels_reclass_requested_at"
				+ " datetime2;"), section);
		// F2: the members page's count and filter by level
		String index = "create index ix_loyalty_member_level_name on loyalty_member (level_name)";
		assertTrue(ddl.contains(index), "Hibernate's index: " + ddl.stream().filter(s -> s.contains("index"))
				.collect(Collectors.toList()));
		assertTrue(section.contains("and not exists (select 1 from sys.indexes where name = n'ix_loyalty_member_level_name'"
				+ " and object_id = object_id(n'loyalty_member')) " + index + ";"), section);
		for (String statement : levels) {
			statement = statement.replace(" level_key varchar(36),", ""); // 3.10.0: LoyaltyLevelKeyScriptTest
			assertTrue(section.contains(statement), "not in the section: " + statement);
		}
		assertTrue(section.contains("if object_id(n'loyalty_program', n'u') is not null"
				+ " and object_id(n'loyalty_program_level', n'u') is null create table loyalty_program_level"), section);
		String fk = levels.stream().filter(s -> s.contains("foreign key")).findFirst().get()
				.replaceAll(".*add constraint (\\w+) foreign key.*", "$1");
		assertTrue(section.contains("object_id(n'" + fk + "', n'f') is null"), "the foreign key guarded by its name");
		assertFalse(section.contains("update loyalty_program") || section.contains("insert into loyalty_program_level")
				|| section.contains("update loyalty_member"),
				"no data");
		assertTrue(script().contains("where version in ('3.7.0', '3.8.0')"), "the version check");
	}

	@Test
	@DisplayName("The release notes of 3.8.0 name the levels (French)")
	void releaseNote() throws Exception {
		String notes = section("release-notes");
		assertTrue(notes.contains("('3.8.0', 'new', n'fidélité : niveaux de fidélité"), notes);
	}

	private static String column(String createTable, String name) {
		Matcher m = Pattern.compile("[(,] ?(" + name + " \\w+(?:\\(\\d+\\))?[^,)]*)").matcher(createTable);
		assertTrue(m.find(), createTable);
		return m.group(1).trim();
	}

	private static String table(List<String> ddl, String name) {
		List<String> found = ddl.stream().filter(s -> s.startsWith("create table " + name + " ")).collect(Collectors.toList());
		assertEquals(1, found.size(), name);
		return found.get(0);
	}

	/** Hibernate's statements over every entity of core's model, normalised, without their ";". */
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
			Path file = Files.createTempFile("loyalty-levels-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(LoyaltyLevelsScriptTest::normalised)
						.map(s -> s.endsWith(";") ? s.substring(0, s.length() - 1).trim() : s)
						.filter(s -> !s.isEmpty()).collect(Collectors.toList());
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
		try (InputStream in = LoyaltyLevelsScriptTest.class.getResourceAsStream("/db/3.8.0/update.sql")) {
			assertTrue(in != null, "db/3.8.0/update.sql on the class path");
			return normalised(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
	}

	/** The section between "-- >>> section name" and "-- <<< section name", its comments removed, normalised. */
	private static String section(String name) throws Exception {
		String whole;
		try (InputStream in = LoyaltyLevelsScriptTest.class.getResourceAsStream("/db/3.8.0/update.sql")) {
			assertTrue(in != null, "db/3.8.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name + " in db/3.8.0/update.sql");
		return normalised(whole.substring(start, end).replaceAll("(?m)--.*$", ""));
	}
}
