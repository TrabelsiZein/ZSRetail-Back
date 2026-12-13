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
 * 3.7.0, exchange step 3, parts 3d + 3e: the two nullable columns payment.voucher_store_code varchar(50) and
 * return_voucher.checked_used_amount, in db/3.7.0/update.sql section voucher-checks as Hibernate writes them
 * (SQLServer2012Dialect, Spring's naming): a start before the script adds the same, the script then adds nothing. No
 * foreign key. The JSON of a row without them is the JSON of before.
 */
class VoucherCheckColumnsTest {

	@Test
	@DisplayName("Hibernate's two columns, no foreign key; the section adds the same, each guarded, no row written")
	void sameColumns() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals("voucher_store_code varchar(50)", column(table(ddl, "payment"), "voucher_store_code"));
		assertEquals("checked_used_amount double precision",
				column(table(ddl, "return_voucher"), "checked_used_amount"));
		assertTrue(ddl.stream().noneMatch(s -> s.startsWith("alter table") && (s.contains("voucher_store_code")
				|| s.contains("checked_used_amount"))), "no foreign key");

		String section = normalised(section("voucher-checks"));
		assertTrue(section.contains("if object_id(n'payment', n'u') is not null and col_length(n'payment', "
				+ "n'voucher_store_code') is null alter table payment add voucher_store_code varchar(50);"), section);
		assertTrue(section.contains("if object_id(n'return_voucher', n'u') is not null and col_length(n'return_voucher', "
				+ "n'checked_used_amount') is null alter table return_voucher add checked_used_amount double precision;"),
				section);
		assertFalse(section.contains("update ") || section.contains("not null;"), "no row written, every column nullable");
	}

	@Test
	@DisplayName("A payment and a voucher without them write no key; set, they are in the JSON")
	void json() throws Exception {
		com.fasterxml.jackson.databind.ObjectMapper mapper = new com.fasterxml.jackson.databind.ObjectMapper()
				.findAndRegisterModules();
		String none = mapper.writeValueAsString(new Payment()) + mapper.writeValueAsString(new ReturnVoucher());
		assertFalse(none.contains("voucherStoreCode") || none.contains("checkedUsedAmount"), none);
		Payment payment = new Payment();
		payment.setVoucherStoreCode("STORE-D");
		assertTrue(mapper.writeValueAsString(payment).contains("\"voucherStoreCode\":\"STORE-D\""));
		ReturnVoucher voucher = new ReturnVoucher();
		voucher.setCheckedUsedAmount(12.3456);
		voucher.roundAmounts();
		assertEquals(12.346, voucher.getCheckedUsedAmount());
	}

	private static String column(String createTable, String name) {
		Matcher m = Pattern.compile("[(,] ?(" + name + " [^,)]*\\)?)").matcher(createTable);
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
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(VoucherCheckColumnsTest::normalised)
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
		try (InputStream in = VoucherCheckColumnsTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
