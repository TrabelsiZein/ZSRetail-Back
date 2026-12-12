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
 * 3.7.0, exchange part 1b: the four nullable exchange columns (sales_header.exchange_return_id,
 * return_header.exchange_sales_header_id, payment.exchange_credit, return_voucher.forfeited_amount), in db/3.7.0/update.sql
 * section exchange-columns as Hibernate writes them (SQLServer2012Dialect, Spring's naming): a start before the script adds
 * the same, the script then adds nothing. No foreign key. The JSON of a row without them is the JSON of before.
 */
class ExchangeColumnsTest {

	@Test
	@DisplayName("Hibernate's four columns, no foreign key; the section adds the same, each guarded")
	void sameColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals("exchange_return_id bigint", column(table(ddl, "sales_header"), "exchange_return_id"));
		assertEquals("exchange_sales_header_id bigint",
				column(table(ddl, "return_header"), "exchange_sales_header_id"));
		assertEquals("exchange_credit bit", column(table(ddl, "payment"), "exchange_credit"));
		assertEquals("forfeited_amount double precision", column(table(ddl, "return_voucher"), "forfeited_amount"));
		assertTrue(ddl.stream().noneMatch(s -> s.startsWith("alter table") && s.contains("exchange_")), "no foreign key");

		String section = normalised(section("exchange-columns"));
		assertTrue(section.contains("if object_id(n'sales_header', n'u') is not null and col_length(n'sales_header', "
				+ "n'exchange_return_id') is null alter table sales_header add exchange_return_id bigint;"), section);
		assertTrue(section.contains("if object_id(n'return_header', n'u') is not null and col_length(n'return_header', "
				+ "n'exchange_sales_header_id') is null alter table return_header add exchange_sales_header_id bigint;"),
				section);
		assertTrue(section.contains("if object_id(n'payment', n'u') is not null and col_length(n'payment', "
				+ "n'exchange_credit') is null alter table payment add exchange_credit bit;"), section);
		assertTrue(section.contains("if object_id(n'return_voucher', n'u') is not null and col_length(n'return_voucher', "
				+ "n'forfeited_amount') is null alter table return_voucher add forfeited_amount double precision;"), section);
		assertFalse(section.contains("update ") || section.contains("not null;"), "no row written, every column nullable");
	}

	@Test
	@DisplayName("A row without them writes no key; set, each is in the JSON")
	void json() throws Exception {
		ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
		String none = mapper.writeValueAsString(new SalesHeader()) + mapper.writeValueAsString(new ReturnHeader())
				+ mapper.writeValueAsString(new Payment()) + mapper.writeValueAsString(new ReturnVoucher());
		assertFalse(none.contains("exchange") || none.contains("forfeited"), none);

		SalesHeader sale = new SalesHeader();
		sale.setExchangeReturnId(3L);
		ReturnHeader ret = new ReturnHeader();
		ret.setExchangeSalesHeaderId(4L);
		Payment payment = new Payment();
		payment.setExchangeCredit(true);
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setForfeitedAmount(12.5);
		assertTrue(mapper.writeValueAsString(sale).contains("\"exchangeReturnId\":3"));
		assertTrue(mapper.writeValueAsString(ret).contains("\"exchangeSalesHeaderId\":4"));
		assertTrue(mapper.writeValueAsString(payment).contains("\"exchangeCredit\":true"));
		assertTrue(mapper.writeValueAsString(voucher).contains("\"forfeitedAmount\":12.5"));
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
			Path file = Files.createTempFile("exchange-columns-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(ExchangeColumnsTest::normalised)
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
		try (InputStream in = ExchangeColumnsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
