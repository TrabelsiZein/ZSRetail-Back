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

import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.7.0, sellers B3: sales_line.seller_id (bigint, nullable, no foreign key) and its index ix_sales_line_seller, in
 * db/3.7.0/update.sql section sales-line-seller as Hibernate writes them (SQLServer2012Dialect, Spring's naming): a
 * start before the script adds the same, the script then adds nothing. The seller's code and name are not columns
 * (transient, filled when read back); the JSON of a line without a seller is the JSON of before.
 */
class SalesLineSellerColumnTest {

	@Test
	@DisplayName("Hibernate's sales_line has seller_id bigint and the index; the section adds the same, guarded; no other column")
	void sameColumnAndIndex() throws Exception {
		List<String> ddl = hibernateDdl();
		String line = table(ddl, "sales_line");
		assertEquals("seller_id bigint", column(line, "seller_id"));
		assertFalse(line.contains("seller_code") || line.contains("seller_name"), "the code and the name are not stored");
		assertTrue(ddl.contains("create index ix_sales_line_seller on sales_line (seller_id);"), "Hibernate's index");
		assertTrue(ddl.stream().noneMatch(s -> s.startsWith("alter table sales_line") && s.contains("seller")),
				"no foreign key");

		String section = normalised(section("sales-line-seller"));
		assertTrue(section.contains("if object_id(n'sales_line', n'u') is not null and col_length(n'sales_line', "
				+ "n'seller_id') is null alter table sales_line add seller_id bigint;"));
		assertTrue(section.contains("not exists (select 1 from sys.indexes where name = n'ix_sales_line_seller' and"
				+ " object_id = object_id(n'sales_line')) create index ix_sales_line_seller on sales_line (seller_id);"));
	}

	@Test
	@DisplayName("A line without a seller writes no seller key; with one, sellerId (and the code and name when filled)")
	void json() throws Exception {
		ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
		SalesLine none = new SalesLine();
		String json = mapper.writeValueAsString(none);
		assertFalse(json.contains("seller"), json);
		SalesLine sold = new SalesLine();
		sold.setSellerId(7L);
		sold.setSellerCode("S01");
		sold.setSellerName("Sami");
		json = mapper.writeValueAsString(sold);
		assertTrue(json.contains("\"sellerId\":7") && json.contains("\"sellerCode\":\"S01\"")
				&& json.contains("\"sellerName\":\"Sami\""), json);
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
			Path file = Files.createTempFile("sales-line-seller-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(SalesLineSellerColumnTest::normalised)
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

	private static String section(String name) throws Exception {
		String whole;
		try (InputStream in = SalesLineSellerColumnTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
