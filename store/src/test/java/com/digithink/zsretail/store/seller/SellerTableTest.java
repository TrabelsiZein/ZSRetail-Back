package com.digithink.zsretail.store.seller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;

import javax.persistence.PersistenceException;

import org.hibernate.Session;
import org.hibernate.SessionFactory;
import org.hibernate.boot.Metadata;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.hibernate.cfg.AvailableSettings;
import org.hibernate.cfg.Configuration;
import org.hibernate.tool.hbm2ddl.SchemaExport;
import org.hibernate.tool.schema.TargetType;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.orm.jpa.hibernate.SpringImplicitNamingStrategy;
import org.springframework.boot.orm.jpa.hibernate.SpringPhysicalNamingStrategy;

import com.digithink.zsretail.store.seller.model.Seller;

/**
 * 3.7.0, sellers B2 (docs/modules/sellers.md): the table seller.
 * <ul>
 * <li>db/3.7.0/update.sql, section seller-table, creates it in Hibernate's form: every statement Hibernate writes for
 * SQL Server (SQLServer2012Dialect, Spring's naming, as a start) is in the section, word for word, so a start with
 * ddl-auto=update adds nothing; only on a store database (guarded by quick_quantity, a store's table);</li>
 * <li>on H2 (made by Hibernate): the code and the card unique, the text kept as typed (nvarchar).</li>
 * </ul>
 */
class SellerTableTest {

	private static SessionFactory sessions;

	@BeforeAll
	static void database() {
		Configuration configuration = new Configuration().addAnnotatedClass(Seller.class);
		configuration.setPhysicalNamingStrategy(new SpringPhysicalNamingStrategy());
		configuration.setImplicitNamingStrategy(new SpringImplicitNamingStrategy());
		sessions = configuration.setProperty("hibernate.connection.driver_class", "org.h2.Driver")
				.setProperty("hibernate.connection.url", "jdbc:h2:mem:seller;DB_CLOSE_DELAY=-1;MODE=MSSQLServer")
				.setProperty("hibernate.dialect", "org.hibernate.dialect.H2Dialect")
				.setProperty("hibernate.hbm2ddl.auto", "create-drop").buildSessionFactory();
	}

	@AfterAll
	static void close() {
		sessions.close();
	}

	/** The statements Hibernate writes to create the table on SQL Server, one per line, without the ";". */
	static List<String> hibernateDdl() throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		try {
			Metadata metadata = new MetadataSources(registry).addAnnotatedClass(Seller.class).getMetadataBuilder()
					.applyPhysicalNamingStrategy(new SpringPhysicalNamingStrategy())
					.applyImplicitNamingStrategy(new SpringImplicitNamingStrategy()).build();
			Path file = Files.createTempFile("seller-ddl", ".sql");
			try {
				new SchemaExport().setFormat(false).setDelimiter(";").setOutputFile(file.toString())
						.createOnly(EnumSet.of(TargetType.SCRIPT), metadata);
				List<String> statements = new ArrayList<>();
				for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
					String statement = line.trim();
					if (statement.endsWith(";")) {
						statement = statement.substring(0, statement.length() - 1).trim();
					}
					if (!statement.isEmpty()) {
						statements.add(statement);
					}
				}
				return statements;
			} finally {
				Files.deleteIfExists(file);
			}
		} finally {
			StandardServiceRegistryBuilder.destroy(registry);
		}
	}

	/** Lower case, every run of white space one space: the script may wrap a statement and indent it. */
	static String normalised(String sql) {
		return sql.replaceAll("\\s+", " ").trim().toLowerCase(Locale.ROOT);
	}

	/** The section of db/3.7.0/update.sql, its comments removed. */
	static String section(String name) throws Exception {
		return section("3.7.0", name);
	}

	private static String section(String version, String name) throws Exception {
		String whole;
		try (InputStream in = SellerTableTest.class.getResourceAsStream("/db/" + version + "/update.sql")) {
			assertTrue(in != null, "db/" + version + "/update.sql on the class path");
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		int start = whole.indexOf("-- >>> section " + name);
		int end = whole.indexOf("-- <<< section " + name);
		assertTrue(start >= 0 && end > start, "the section " + name + " in db/" + version + "/update.sql");
		return whole.substring(start, end).replaceAll("(?m)--.*$", "");
	}

	@Test
	@DisplayName("The section seller-table holds every statement Hibernate writes for the table, word for word, on a store")
	void scriptIsHibernatesForm() throws Exception {
		List<String> ddl = hibernateDdl();
		assertEquals(3, ddl.size(), "the table and its two unique keys: " + ddl);
		String section = normalised(section("seller-table"));
		for (String statement : ddl) { // 3.12.0 added a column, by its own section
			assertTrue(section.contains(normalised(statement).replace(" head_office_key varchar(36),", "")), "not in the section: "
					+ statement);
		}
		String added = normalised(section("3.12.0", "sellers-from-headoffice"));
		assertTrue(ddl.get(0).contains(" head_office_key varchar(36),"), ddl.get(0));
		assertTrue(added.contains("if object_id(n'seller', n'u') is not null and col_length(n'seller', n'head_office_key') is null"
				+ " alter table seller add head_office_key varchar(36);"));
		assertTrue(section.contains("if object_id(n'quick_quantity', n'u') is not null and object_id(n'seller', n'u') is null"),
				"created on a store database only, once");
		String joined = String.join("\n", ddl);
		assertFalse(joined.matches("(?s).*\\b(code|name|card_number) varchar.*"), "nvarchar: " + joined);
	}

	private static Seller seller(String code, String card) {
		Seller seller = new Seller();
		seller.setCode(code);
		seller.setName("Sami Ben Ali — سامي");
		seller.setCardNumber(card);
		return seller;
	}

	@Test
	@DisplayName("A new seller is active, its name kept as typed; the code twice and the card twice are refused")
	void uniqueAndKept() {
		try (Session session = sessions.openSession()) {
			session.beginTransaction();
			Seller seller = seller("S01", "VND-000001");
			session.persist(seller);
			session.flush();
			session.clear();
			Seller read = session.get(Seller.class, seller.getId());
			assertEquals("Sami Ben Ali — سامي", read.getName(), "nvarchar: accents and Arabic kept");
			assertTrue(read.getActive());
			session.getTransaction().rollback();
		}
		for (Seller[] pair : new Seller[][] { { seller("S02", "VND-000002"), seller("S02", "VND-000003") },
				{ seller("S04", "VND-000004"), seller("S05", "VND-000004") } }) {
			try (Session session = sessions.openSession()) {
				session.beginTransaction();
				session.persist(pair[0]);
				assertThrows(PersistenceException.class, () -> { // an identity: the insert is at the persist
					session.persist(pair[1]);
					session.flush();
				});
				session.getTransaction().rollback();
			}
		}
	}
}
