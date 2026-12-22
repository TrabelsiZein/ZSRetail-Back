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
 * 3.10.0, promotions on several targets: db/3.10.0/update.sql, section promotion-targets, creates what Hibernate writes
 * for Promotion.targets (SQLServer2012Dialect, Spring's naming), word for word, each statement guarded: a start with
 * ddl-auto=update before the script creates the same, the script then does nothing. No promotion of before is written. The
 * same for the soldé condition (section promotion-clearance).
 */
public class PromotionTargetsScriptTest {

	@Test
	@DisplayName("The table of the targets, its index and its foreign key: Hibernate's form, guarded, no data")
	void scriptIsHibernatesForm() throws Exception {
		List<String> targets = hibernateDdl().stream().filter(s -> s.contains("promotion_target"))
				.collect(Collectors.toList());
		assertEquals(3, targets.size(), "the table, its index, its foreign key: " + targets);
		String section = section("promotion-targets");
		for (String statement : targets) {
			assertTrue(section.contains(statement + ";"), "not in the section: " + statement);
		}
		assertEquals(3, section.split("object_id\\(n'promotion_target', n'u'\\)", -1).length - 1, "each statement guarded");
		assertTrue(section.contains("name = n'idx_promotion_target_code'"), section);
		assertTrue(section.contains("object_id(n'fk_promotion_target_promotion', n'f') is null"), section);
		assertFalse(section.contains("insert ") || section.contains("update ") || section.contains("delete "), "no data");
	}

	@Test
	@DisplayName("The soldé condition: one nullable column, Hibernate's form, guarded; no promotion of before written")
	void clearanceColumn() throws Exception {
		String promotion = hibernateDdl().stream().filter(s -> s.startsWith("create table promotion ")).findFirst().get();
		assertTrue(promotion.contains(" clearance_condition varchar(20),"), "nullable, no default: " + promotion);
		assertEquals("if object_id(n'promotion', n'u') is not null and col_length(n'promotion', n'clearance_condition') is null"
				+ " alter table promotion add clearance_condition varchar(20); go", section("promotion-clearance"));
	}

	/** Hibernate's statements over every entity of core, normalised, without their ";". */
	public static List<String> hibernateDdl() throws Exception {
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
			Path file = Files.createTempFile("promotion-targets-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(PromotionTargetsScriptTest::normalised)
						.map(s -> s.endsWith(";") ? s.substring(0, s.length() - 1).trim() : s).filter(s -> !s.isEmpty())
						.collect(Collectors.toList());
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	/** One section of the script, without its comments, normalised. */
	private static String section(String name) throws Exception {
		return section("3.10.0", name);
	}

	public static String section(String version, String name) throws Exception {
		try (InputStream in = PromotionTargetsScriptTest.class.getResourceAsStream("/db/" + version + "/update.sql")) {
			String script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			int start = script.indexOf("-- >>> section " + name);
			int end = script.indexOf("-- <<< section " + name);
			assertTrue(start >= 0 && end > start, name);
			return normalised(script.substring(start, end).replaceAll("(?m)--.*$", ""));
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}
}
