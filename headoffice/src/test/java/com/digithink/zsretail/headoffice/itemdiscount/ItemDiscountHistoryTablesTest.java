package com.digithink.zsretail.headoffice.itemdiscount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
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

import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChange;
import com.digithink.zsretail.headoffice.itemdiscount.model.HoItemDiscountChangeLine;

/**
 * 3.12.0 (ZEN): db/3.12.0/update.sql, section item-discount, creates the history of the discounts per item in Hibernate's form
 * (every statement word for word: a start with ddl-auto=update adds nothing), on a head office's database only.
 */
class ItemDiscountHistoryTablesTest {

	@Test
	@DisplayName("The section holds every statement Hibernate writes for the two tables, each guarded, on a head office only")
	void scriptIsHibernatesForm() throws Exception {
		String whole;
		try (InputStream in = getClass().getResourceAsStream("/db/3.12.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String section = normalised(whole.substring(whole.indexOf("-- >>> section item-discount"),
				whole.indexOf("-- <<< section item-discount")).replaceAll("(?m)--.*$", ""));
		List<String> ddl = hibernateDdl();
		assertEquals(4, ddl.size(), "the two tables and the lines' two indexes: " + ddl);
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
		}
		for (String table : new String[] { "ho_item_discount_change", "ho_item_discount_change_line" }) {
			assertTrue(section.contains("if object_id(n'ho_store', n'u') is not null and object_id(n'" + table
					+ "', n'u') is null create table " + table + " ("), table);
		}
	}

	private static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("item-discount-history-ddl", ".sql");
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(HoItemDiscountChange.class)
					.addAnnotatedClass(HoItemDiscountChangeLine.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
					.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
			return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(line -> line.trim().replaceAll(";$", ""))
					.filter(line -> !line.isEmpty()).collect(Collectors.toList());
		} finally {
			Files.deleteIfExists(file);
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	private static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}
}
