package com.digithink.zsretail.core.service;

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
 * 3.6.0, the loyalty sections of db/3.6.0/update.sql (each between its ">>> section" and "<<< section" lines; four
 * separate scripts during the development, folded into update.sql at the closing) add the columns Hibernate writes
 * (SQLServer2012Dialect, Spring's naming): a start before the script adds the same columns, the script then only fills
 * what it fills. Nullable, no default.
 * - loyalty-first-conversion (rule D): loyalty_program.first_conversion_min_balance, loyalty_member.first_conversion_at;
 *   the backfill touches only members without a date, from their REDEEMED rows (a second run changes nothing).
 * - loyalty-earn-base (step 3): sales_header.loyalty_earn_base, no data (null: the formula of before).
 * - loyalty-payment-methods (rule C): payment_method.gives_loyalty_points; yes (1) for every method without a value
 *   (a second run changes nothing, a "no" set on the page stays).
 * - loyalty-eligible-lines (rules A and B): loyalty_program.promotion_lines_earn_points, clearance_lines_earn_points,
 *   sales_line.loyalty_eligible, no data (null: yes, the behaviour of before).
 */
class LoyaltyScriptsColumnsTest {

	@Test
	@DisplayName("Hibernate's two nullable columns; the script adds the same, guarded, and fills only empty dates")
	void sameColumnsAndGuardedBackfill() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals("first_conversion_min_balance int", column(table(ddl, "loyalty_program"), "first_conversion_min_balance"));
		assertEquals("first_conversion_at datetime2", column(table(ddl, "loyalty_member"), "first_conversion_at"));

		String script = normalised(script("loyalty-first-conversion"));
		assertTrue(script.contains("if object_id(n'loyalty_program', n'u') is not null and col_length(n'loyalty_program', "
				+ "n'first_conversion_min_balance') is null alter table loyalty_program add first_conversion_min_balance int;"));
		assertTrue(script.contains("if object_id(n'loyalty_member', n'u') is not null and col_length(n'loyalty_member', "
				+ "n'first_conversion_at') is null alter table loyalty_member add first_conversion_at datetime2;"));
		assertTrue(script.contains("where type = ''redeemed'' and points > 0"), "from the REDEEMED rows");
		assertTrue(script.contains("where m.first_conversion_at is null"), "only members without a date");
		assertTrue(script.contains("where version in ('3.5.0', '3.6.0')"), "the version check");
	}

	@Test
	@DisplayName("Step 3: sales_header.loyalty_earn_base, Hibernate's form, guarded; no data")
	void earnBaseColumn() throws Exception {
		assertEquals("loyalty_earn_base double precision", column(table(hibernateDdl(), "sales_header"), "loyalty_earn_base"));
		String script = normalised(script("loyalty-earn-base"));
		assertTrue(script.contains("if object_id(n'sales_header', n'u') is not null and col_length(n'sales_header', "
				+ "n'loyalty_earn_base') is null alter table sales_header add loyalty_earn_base double precision;"));
		assertTrue(!script.contains("update sales_header"), "no data");
		assertTrue(script.contains("where version in ('3.5.0', '3.6.0')"), "the version check");
	}

	@Test
	@DisplayName("Rule C: payment_method.gives_loyalty_points, Hibernate's form, guarded; yes only where empty")
	void givesLoyaltyPointsColumn() throws Exception {
		assertEquals("gives_loyalty_points bit", column(table(hibernateDdl(), "payment_method"), "gives_loyalty_points"));
		String script = normalised(script("loyalty-payment-methods"));
		assertTrue(script.contains("if object_id(n'payment_method', n'u') is not null and col_length(n'payment_method', "
				+ "n'gives_loyalty_points') is null alter table payment_method add gives_loyalty_points bit;"));
		assertTrue(script.contains("update payment_method set gives_loyalty_points = 1 where gives_loyalty_points is null"),
				"yes only for the methods without a value");
		assertTrue(script.contains("where version in ('3.5.0', '3.6.0')"), "the version check");
	}

	@Test
	@DisplayName("Rules A and B: the two programme switches and sales_line.loyalty_eligible, Hibernate's form, guarded; no data")
	void eligibleLinesColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		String program = table(ddl, "loyalty_program");
		assertEquals("promotion_lines_earn_points bit", column(program, "promotion_lines_earn_points"));
		assertEquals("clearance_lines_earn_points bit", column(program, "clearance_lines_earn_points"));
		assertEquals("loyalty_eligible bit", column(table(ddl, "sales_line"), "loyalty_eligible"));
		String script = normalised(script("loyalty-eligible-lines"));
		assertTrue(script.contains("if object_id(n'loyalty_program', n'u') is not null and col_length(n'loyalty_program', "
				+ "n'promotion_lines_earn_points') is null alter table loyalty_program add promotion_lines_earn_points bit;"));
		assertTrue(script.contains("if object_id(n'loyalty_program', n'u') is not null and col_length(n'loyalty_program', "
				+ "n'clearance_lines_earn_points') is null alter table loyalty_program add clearance_lines_earn_points bit;"));
		assertTrue(script.contains("if object_id(n'sales_line', n'u') is not null and col_length(n'sales_line', "
				+ "n'loyalty_eligible') is null alter table sales_line add loyalty_eligible bit;"));
		assertTrue(!script.contains("update loyalty_program") && !script.contains("update sales_line"), "no data");
		assertTrue(script.contains("where version in ('3.5.0', '3.6.0')"), "the version check");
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

	/** Hibernate's statements over every entity of core's model (their references), normalised. */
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
			Path file = Files.createTempFile("loyalty-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream()
						.map(LoyaltyScriptsColumnsTest::normalised).collect(Collectors.toList());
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

	/**
	 * The section of db/3.6.0/update.sql between "-- >>> section name" and "-- <<< section name", with the script's
	 * version check in front (the section itself has none: the script's first batch stops it all).
	 */
	private static String script(String name) throws Exception {
		String script;
		try (InputStream in = LoyaltyScriptsColumnsTest.class.getResourceAsStream("/db/3.6.0/update.sql")) {
			assertTrue(in != null, "db/3.6.0/update.sql on the class path");
			script = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String versionCheck = "IF NOT EXISTS (SELECT 1 FROM APP_VERSION WHERE version IN ('3.5.0', '3.6.0'))";
		assertTrue(script.contains(versionCheck), "the version check");
		int start = script.indexOf("-- >>> section " + name);
		int end = script.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name + " in db/3.6.0/update.sql");
		return versionCheck + "\n" + script.substring(start, end);
	}
}
