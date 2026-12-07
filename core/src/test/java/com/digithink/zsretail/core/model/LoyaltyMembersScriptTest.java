package com.digithink.zsretail.core.model;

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
 * 3.7.0, loyalty members step 1: db/3.7.0/update.sql, section loyalty-members, against what Hibernate writes
 * (SQLServer2012Dialect, Spring's naming): the two indexes word for word (a start with ddl-auto=update creates them, the
 * script then adds nothing), the names in nvarchar(100) not null (ddl-auto never changes a column's type: the script
 * does, keeping the column's nullability), every other column of loyalty_member as before.
 */
class LoyaltyMembersScriptTest {

	@Test
	@DisplayName("Hibernate's two indexes, the same in the section, each guarded by its name")
	void indexes() throws Exception {
		List<String> ddl = hibernateDdl();
		String phone = "create index ix_loyalty_member_phone on loyalty_member (phone);";
		String member = "create index ix_loyalty_transaction_member on loyalty_transaction (loyalty_member_id);";
		assertTrue(ddl.contains(phone), "Hibernate's phone index");
		assertTrue(ddl.contains(member), "Hibernate's member index");

		String section = normalised(section("loyalty-members"));
		assertTrue(section.contains("if object_id(n'loyalty_member', n'u') is not null and not exists (select 1 from"
				+ " sys.indexes where name = n'ix_loyalty_member_phone' and object_id = object_id(n'loyalty_member'))"
				+ " " + phone), section);
		assertTrue(section.contains("if object_id(n'loyalty_transaction', n'u') is not null and not exists (select 1 from"
				+ " sys.indexes where name = n'ix_loyalty_transaction_member' and object_id ="
				+ " object_id(n'loyalty_transaction')) " + member), section);
	}

	@Test
	@DisplayName("Hibernate's names are nvarchar(100) not null; the section changes a varchar name, keeping its nullability")
	void names() throws Exception {
		String table = table(hibernateDdl(), "loyalty_member");
		assertEquals("first_name nvarchar(100) not null", column(table, "first_name"));
		assertEquals("last_name nvarchar(100) not null", column(table, "last_name"));
		// Nothing else moved to nvarchar: the card, the phone, the email as before
		assertEquals("card_number varchar(50) not null", column(table, "card_number"));
		assertEquals("phone varchar(30)", column(table, "phone"));
		assertEquals("email varchar(150)", column(table, "email"));

		String section = normalised(section("loyalty-members"));
		for (String name : new String[] { "first_name", "last_name" }) {
			String guard = "if exists (select 1 from sys.columns where object_id = object_id(n'loyalty_member') and name ="
					+ " n'" + name + "' and system_type_id = type_id(n'varchar') and max_length between 1 and 100 and"
					+ " is_nullable = ";
			assertTrue(section.contains(guard + "0) alter table loyalty_member alter column " + name
					+ " nvarchar(100) not null;"), name + " not null");
			assertTrue(section.contains(guard + "1) alter table loyalty_member alter column " + name
					+ " nvarchar(100) null;"), name + " null");
		}
	}

	private static String column(String createTable, String name) {
		Matcher m = Pattern.compile("[(,] ?(" + name + " [a-z0-9]+(\\(\\d+\\))?[^,)]*)").matcher(createTable);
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
			Path file = Files.createTempFile("loyalty-members-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				return Files.readAllLines(file, StandardCharsets.UTF_8).stream().map(LoyaltyMembersScriptTest::normalised)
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
		try (InputStream in = LoyaltyMembersScriptTest.class.getResourceAsStream("/db/3.7.0/update.sql")) {
			assertTrue(in != null, "db/3.7.0/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name);
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}
}
