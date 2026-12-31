package com.digithink.zsretail.headoffice.storejob;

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

import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobChange;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobOrder;
import com.digithink.zsretail.headoffice.storejob.model.HoStoreJobReport;

/**
 * 3.14.0: db/3.14.0/update.sql, section ho-store-jobs, creates the tables in Hibernate's form (a start with
 * ddl-auto=update adds nothing), on a head office's database only.
 */
class HoStoreJobTablesTest {

	private static final Class<?>[] ENTITIES = { HoStoreJobOrder.class, HoStoreJobReport.class, HoStoreJobChange.class };

	@Test
	@DisplayName("The section holds every statement Hibernate writes for its tables, each guarded")
	void scriptIsHibernatesForm() throws Exception {
		String section = section();
		List<String> ddl = hibernateDdl(ENTITIES);
		assertEquals(ENTITIES.length, ddl.stream().filter(s -> s.startsWith("create table")).count(), ddl.toString());
		for (String statement : ddl) {
			assertTrue(section.contains(normalised(statement)), "not in the section: " + statement);
			if (statement.startsWith("create table")) {
				String table = statement.split(" ")[2];
				assertTrue(section.contains("if object_id(n'ho_store', n'u') is not null and object_id(n'" + table
						+ "', n'u') is null create table " + table + " ("), table);
			}
		}
	}

	private static String section() throws Exception {
		String whole;
		try (InputStream in = HoStoreJobTablesTest.class.getResourceAsStream("/db/3.14.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		return normalised(whole.substring(whole.indexOf("-- >>> section ho-store-jobs"),
				whole.indexOf("-- <<< section ho-store-jobs")).replaceAll("(?m)--.*$", ""));
	}

	private static List<String> hibernateDdl(Class<?>... entities) throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("ho-store-jobs-ddl", ".sql");
		try {
			MetadataSources sources = new MetadataSources(registry);
			for (Class<?> entity : entities) {
				sources.addAnnotatedClass(entity);
			}
			Metadata metadata = sources.getMetadataBuilder().applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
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
