package com.digithink.zsretail.headoffice.storeuser;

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

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.headoffice.storeuser.model.HoRole;
import com.digithink.zsretail.headoffice.storeuser.model.HoUser;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserChange;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserList;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserReport;
import com.digithink.zsretail.headoffice.storeuser.model.HoUserStore;

/**
 * 3.13.0 (docs/modules/store-users.md): db/3.13.0/update.sql, section users-from-headoffice, creates the tables of a head office in
 * Hibernate's form (a start with ddl-auto=update adds nothing), and the columns of the users and the roles on every database.
 */
class HoStoreUserTablesTest {

	private static final Class<?>[] ENTITIES = { HoRole.class, HoUser.class, HoUserStore.class, HoUserList.class, HoUserReport.class,
			HoUserChange.class };

	@Test
	@DisplayName("The section holds every statement Hibernate writes for its tables, each guarded")
	void scriptIsHibernatesForm() throws Exception {
		String section = section();
		List<String> ddl = hibernateDdl(ENTITIES);
		assertEquals(ENTITIES.length + 1, ddl.stream().filter(s -> s.startsWith("create table")).count(), ddl.toString());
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
	@DisplayName("The column of ho_store the heartbeat writes, in Hibernate's form, once")
	void storeColumn() throws Exception {
		assertTrue(section().contains("if object_id(n'ho_store', n'u') is not null and col_length(n'ho_store', n'owner_users') is null"
				+ " alter table ho_store add owner_users varchar(20);"));
		assertTrue(hibernateDdl(com.digithink.zsretail.headoffice.model.Store.class).get(0).contains(" owner_users varchar(20)"));
	}

	@Test
	@DisplayName("The columns of user_account and app_role, in Hibernate's form, every one nullable, on both databases")
	void columnsOfTheUsers() throws Exception {
		List<String> ddl = hibernateDdl(UserAccount.class, AppRole.class);
		String users = ddl.stream().filter(s -> s.startsWith("create table user_account ")).findFirst().get();
		String roles = ddl.stream().filter(s -> s.startsWith("create table app_role ")).findFirst().get();
		String[][] columns = { { "user_account", "head_office_key", "varchar(36)" }, { "user_account", "head_office_password", "bigint" },
				{ "user_account", "head_office_badge", "int" }, { "user_account", "password_to_choose", "bit" },
				{ "user_account", "switch_off_waiting", "bit" }, { "app_role", "head_office_key", "varchar(36)" } };
		for (String[] column : columns) {
			String definition = column[1] + " " + column[2];
			assertTrue(("app_role".equals(column[0]) ? roles : users).contains(" " + definition + ","), definition);
			assertTrue(section().contains("if object_id(n'" + column[0] + "', n'u') is not null and col_length(n'" + column[0] + "', n'"
					+ column[1] + "') is null alter table " + column[0] + " add " + definition + ";"), definition);
		}
	}

	@Test
	@DisplayName("A database that ran the section before the review's corrections gets the column of the switch-off at once and the"
			+ " wider numbers of the passwords, each guarded: the section stays safe to run twice, on a store and on a head office")
	void correctionsOfTheReview() throws Exception {
		String section = section();
		assertTrue(section.contains("if object_id(n'ho_user', n'u') is not null and col_length(n'ho_user', n'off_now') is null"
				+ " alter table ho_user add off_now bit;"));
		assertTrue(section.contains("if exists (select 1 from sys.columns where object_id = object_id(n'ho_user') and name ="
				+ " n'password_number' and system_type_id = type_id(n'int')) alter table ho_user alter column password_number bigint not"
				+ " null;"));
		assertTrue(section.contains("if exists (select 1 from sys.columns where object_id = object_id(n'user_account') and name ="
				+ " n'head_office_password' and system_type_id = type_id(n'int')) alter table user_account alter column"
				+ " head_office_password bigint;"));
		assertTrue(hibernateDdl(HoUser.class).get(0).contains(" off_now bit, ") && hibernateDdl(HoUser.class).get(0)
				.contains(" password_number bigint not null,"), hibernateDdl(HoUser.class).get(0));
	}

	private static String section() throws Exception {
		String whole;
		try (InputStream in = HoStoreUserTablesTest.class.getResourceAsStream("/db/3.13.0/update.sql")) {
			whole = new String(in.readAllBytes(), StandardCharsets.UTF_8);
		}
		return normalised(whole.substring(whole.indexOf("-- >>> section users-from-headoffice"),
				whole.indexOf("-- <<< section users-from-headoffice")).replaceAll("(?m)--.*$", ""));
	}

	private static List<String> hibernateDdl(Class<?>... entities) throws Exception {
		StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
				.applySetting(AvailableSettings.DIALECT, "org.hibernate.dialect.SQLServer2012Dialect")
				.applySetting("hibernate.temp.use_jdbc_metadata_defaults", "false").build();
		Path file = Files.createTempFile("users-from-headoffice-ddl", ".sql");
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
