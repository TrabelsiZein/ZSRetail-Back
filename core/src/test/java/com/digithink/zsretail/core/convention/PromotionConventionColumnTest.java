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
 * 3.6.0, conventions step 2, part B1: promotion.convention_id in db/3.6.0/update.sql is the column Hibernate writes for
 * Promotion.conventionId on SQL Server (SQLServer2012Dialect, Spring's naming, as a start). ddl-auto=update adds a
 * missing column as "alter table promotion add" and the same definition as in its create statement: a start before the
 * script adds this very column, and the script then adds only its index and its foreign key (which Hibernate does not
 * write: the field is a plain Long). The conventionCode of the form is not a column.
 */
class PromotionConventionColumnTest {

	@Test
	@DisplayName("Hibernate's promotion has convention_id bigint (nullable), no convention_code; the script adds the same")
	void sameColumn() throws Exception {
		String create = hibernatePromotionTable();
		Matcher column = Pattern.compile("[(,] ?(convention_id [^,)]*)").matcher(create);
		assertTrue(column.find(), create);
		String definition = column.group(1).trim();
		assertEquals("convention_id bigint", definition, "nullable, no default");
		assertFalse(create.contains("convention_code"), "the code shown is @Transient");

		String script = normalised(script());
		assertTrue(script.contains("if col_length(n'promotion', n'convention_id') is null alter table promotion add "
				+ definition + ";"), "the column, guarded, in Hibernate's form");
		assertTrue(script.contains("create index ix_promotion_convention on promotion (convention_id);"));
		assertTrue(script.contains("alter table promotion add constraint fk_promotion_convention foreign key "
				+ "(convention_id) references convention;"));
		int columnAt = script.indexOf("alter table promotion add convention_id");
		int batchEnd = script.indexOf(" go ", columnAt);
		int indexAt = script.indexOf("create index ix_promotion_convention");
		assertTrue(columnAt > 0 && batchEnd > columnAt && batchEnd < indexAt,
				"a GO between the column and its index (one batch is compiled before the column exists)");
		assertTrue(script.indexOf("create table convention ") < script.indexOf("fk_promotion_convention"),
				"the convention table first");
	}

	@Test
	@DisplayName("3.10.0: member_only and member_level_keys in Hibernate's form, guarded; the rows of before not written")
	void memberColumns() throws Exception {
		String create = hibernatePromotionTable();
		String script = normalised(script("3.10.0").replaceAll("(?m)--.*$", ""));
		for (String name : new String[] { "member_only", "member_level_keys" }) {
			Matcher column = Pattern.compile("[(,] ?(" + name + " [a-z]+(\\(\\d+\\))?)(,|\\))").matcher(create);
			assertTrue(column.find(), "nullable, no default: " + create);
			assertTrue(script.contains("if col_length(n'promotion', n'" + name + "') is null alter table promotion add "
					+ column.group(1) + ";"), column.group(1));
		}
		assertFalse(create.contains("member_level_names"), "the event log's names are @Transient");
		assertFalse(script.contains("update promotion"), "a promotion of before stays for everybody (null)");
	}

	/** Hibernate's create statement of promotion, over every entity of core (its references), normalised. */
	private static String hibernatePromotionTable() throws Exception {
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
			Path file = Files.createTempFile("promotion-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				List<String> tables = Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(String::trim)
						.map(PromotionConventionColumnTest::normalised)
						.filter(s -> s.startsWith("create table promotion ")).collect(Collectors.toList());
				assertEquals(1, tables.size(), "one promotion table");
				return tables.get(0);
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	/** Lower case, every run of white space one space. */
	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	private static String script() throws Exception {
		return script("3.6.0");
	}

	private static String script(String version) throws Exception {
		try (InputStream in = PromotionConventionColumnTest.class.getResourceAsStream("/db/" + version
				+ "/update.sql")) {
			assertTrue(in != null, "db/" + version + "/update.sql on the class path");
			return new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
	}
}
