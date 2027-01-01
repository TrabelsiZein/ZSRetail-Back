package com.digithink.zsretail.headoffice.paymentmethod;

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

import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodChange;
import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodList;

/**
 * 3.12.0 (ZEN): db/3.12.0/update.sql, section ho-payment-methods, creates the tables in Hibernate's form (a start with
 * ddl-auto=update adds nothing), on a head office's database only.
 */
class HoPaymentMethodTablesTest {

	private static final Class<?>[] ENTITIES = { HoPaymentMethodList.class, HoPaymentMethodChange.class };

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

	@Test
	@DisplayName("The columns added to ho_store are in Hibernate's form, each guarded")
	void columnsOfTheStores() throws Exception {
		String section = section();
		String store = hibernateDdl(Store.class).stream().filter(s -> s.startsWith("create table ho_store ")).findFirst().get();
		for (String column : new String[] { "owner_payment_methods varchar(20)", "payment_methods_version varchar(16)",
				"payment_methods_refused varchar(16)", "payment_methods_refusal nvarchar(1000)",
				"payment_method_codes nvarchar(2000)" }) {
			assertTrue(store.contains(", " + column + ","), column + ": " + store);
			assertTrue(section.contains("if object_id(n'ho_store', n'u') is not null and col_length(n'ho_store', n'"
					+ column.split(" ")[0] + "') is null alter table ho_store add " + column + ";"), column);
		}
	}

	@Test
	@DisplayName("After the review: the section says what it did (a PRINT for a head office, another for a store), and the release"
			+ " note tells to compare each store's cash, card and cheque codes before it is connected")
	void printAndReleaseNote() throws Exception {
		String section = section();
		assertTrue(section.endsWith("if object_id(n'ho_store', n'u') is not null print n'3.12.0 ho-payment-methods: the tables"
				+ " ho_payment_method_list and ho_payment_method_change and the five columns of ho_store are there.'; else print"
				+ " n'3.12.0 ho-payment-methods: nothing to add on a store.'; go"), section.substring(section.length() - 300));
		String whole;
		try (InputStream in = HoPaymentMethodTablesTest.class.getResourceAsStream("/db/3.12.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		String notes = whole.substring(whole.indexOf("-- >>> section release-notes"), whole.indexOf("-- <<< section release-notes"));
		assertTrue(notes.indexOf("DELETE FROM APP_RELEASE_NOTES WHERE version = '3.12.0';") < notes.lastIndexOf("INSERT INTO APP_RELEASE_NOTES"),
				"written again at each run");
		assertTrue(notes.contains("Comparez donc les codes espèces, carte et chèque de chaque magasin avec la liste du headoffice avant de"
				+ " le brancher."), notes);
		assertTrue(notes.contains("Ce sont ces codes qu''il envoie à l''ERP à chaque clôture."), notes);
	}

	@Test
	@DisplayName("3.14.0: the old codes' column is in Hibernate's form, guarded; a store has the table too")
	void oldCodesColumn() throws Exception {
		String table = hibernateDdl(PaymentMethod.class).stream().filter(s -> s.startsWith("create table payment_method ")).findFirst()
				.get();
		assertTrue(table.contains(", old_codes nvarchar(max),"), table);
		String whole;
		try (InputStream in = HoPaymentMethodTablesTest.class.getResourceAsStream("/db/3.14.0/update.sql")) {
			whole = normalised(new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
		assertTrue(whole.contains("if object_id(n'payment_method', n'u') is not null and col_length(n'payment_method', n'old_codes') is"
				+ " null alter table payment_method add old_codes nvarchar(max); go"), whole);
	}

	private static String section() throws Exception {
		String whole;
		try (InputStream in = HoPaymentMethodTablesTest.class.getResourceAsStream("/db/3.12.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		return normalised(whole.substring(whole.indexOf("-- >>> section ho-payment-methods"),
				whole.indexOf("-- <<< section ho-payment-methods")).replaceAll("(?m)--.*$", ""));
	}

	private static List<String> hibernateDdl(Class<?>... entities) throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("ho-payment-methods-ddl", ".sql");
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
