package com.digithink.zsretail.store.storeuser;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;

import com.digithink.zsretail.core.config.PosPageNumber;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.security.FactoryAccounts;
import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.store.StoreApplication;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;

/**
 * 3.13.0 (docs/modules/store-users.md): a whole store whose users are the head office's, by its real addresses: the first password at
 * the login page, in "Gestion" and at the drawer; the users and the roles of the head office read only, its own old ones not; a user
 * switched off who had a session. The list itself: StoreUsersRoundTripTest.
 */
class StoreFollowsUsersTest {

	@TempDir
	Path folder;

	private interface Check {
		void on(FactoryAccounts accounts, ConfigurableApplicationContext context) throws Exception;
	}

	private void store(String owner, Check check) {
		WholeContext.of(StoreApplication.class, "store", "zen-store.properties", folder, context -> {
			try {
				FactoryAccounts accounts = new FactoryAccounts(context, false, folder);
				accounts.path.headers.put(PosPageNumber.HEADER, "99");
				check.on(accounts, context);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, "eventlog.enabled=true", "ownership.users=" + owner);
	}

	/** An empty database's administrator, once they chose their password: their token. */
	private static String administrator(FactoryAccounts accounts, ConfigurableApplicationContext context) {
		org.springframework.test.util.ReflectionTestUtils.invokeMethod(
				context.getBean(com.digithink.zsretail.core.service.ZZDataInitializer.class), "initUsers");
		return accounts.choosesFirst("admin", com.digithink.zsretail.core.security.FactoryPasswords.OF_ADMIN, "Own-Pass-1");
	}

	/** As the list writes them: {@code given} is the first password. */
	private static UserAccount fromTheHeadOffice(ConfigurableApplicationContext context, SignInPath path, String login, String role,
			String given) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setFullName(login);
		user.setPassword(context.getBean(PasswordEncoder.class).encode(given));
		user.setPasswordToChoose(true);
		user.setHeadOfficeKey("key-" + login);
		user.setHeadOfficePassword(1);
		user.setHeadOfficeBadge(1);
		user.setBadgeCode("BADGE-" + login);
		user.setBadgeRevoked(false);
		user.setAppRole(context.getBean(AppRoleRepository.class).findByName(role).get());
		return path.users.save(user);
	}

	private static void refused(int status, String code, SignInPath path, MockHttpServletResponse answer) {
		assertEquals(status + " " + code, answer.getStatus() + " " + path.value(answer, "code"), SignInPath.text(answer));
	}

	@Test
	@DisplayName("The first password: refused at the login page, in \"Gestion\" and at the drawer until the user chose their own, which"
			+ " cannot be the same; the badge is not a password; the journal says who, never what")
	void firstPassword() {
		store("HEAD_OFFICE", (accounts, context) -> {
			SignInPath path = accounts.path;
			administrator(accounts, context);
			fromTheHeadOffice(context, path, "amel", "POS_USER", "Premier-1");
			fromTheHeadOffice(context, path, "salma", "RESPONSIBLE", "Premier-2");
			path.setting("POS_MANAGEMENT_FOR_CASHIERS", "true");
			path.setting("POS_MANAGEMENT_BADGE", "true");
			PosMachine machine = new PosMachine();
			machine.setName("Caisse 1");
			machine.setIpAddress("127.0.0.1");
			context.getBean(PosMachineRepository.class).save(machine);

			refused(403, "PASSWORD_CHANGE_REQUIRED", path, path.signInAnswer("amel", "Premier-1"));
			refused(400, "PASSWORD_SAME", path, choose(path, "amel", "Premier-1", "Premier-1"));
			refused(400, "PASSWORD_SHORT", path, choose(path, "amel", "Premier-1", "abc"));
			assertEquals(403, choose(path, "amel", "not-it-1", "Amel-Own-1").getStatus());
			assertEquals(204, choose(path, "amel", "Premier-1", "Amel-Own-1").getStatus());
			assertNull(path.account("amel").getPasswordToChoose());
			String amel = path.signIn("amel", "Amel-Own-1");
			assertNotNull(amel);
			assertNull(path.signIn("amel", "Premier-1"));
			MockHttpServletResponse open = path.call("POST /cashier-session/open", amel, "{\"openingCash\":50}");
			assertEquals(200, open.getStatus(), SignInPath.text(open));
			path.setting("CASH_DRAWER_OWNER", "POS_MACHINE");
			path.setting("CASHIER_CHANGE", "WITHOUT_COUNT");

			String byPassword = "{\"mode\":\"PASSWORD\",\"username\":\"salma\",\"password\":\"%s\"}";
			refused(403, "PASSWORD_CHANGE_REQUIRED", path, path.call("POST /pos-access", amel, String.format(byPassword, "Premier-2")));
			refused(403, "PASSWORD_CHANGE_REQUIRED", path,
					path.call("POST /cashier-session/drawer/take", amel, String.format(byPassword, "Premier-2")));
			assertEquals(200, path.call("POST /pos-access", amel, "{\"mode\":\"BADGE\",\"badgeCode\":\"BADGE-salma\"}").getStatus());
			assertEquals(204, choose(path, "salma", "Premier-2", "Salma-Own-1").getStatus());
			assertEquals(200, path.call("POST /pos-access", amel, String.format(byPassword, "Salma-Own-1")).getStatus());
			String events = String.valueOf(context.getBean(com.digithink.zsretail.core.eventlog.repository.EventLogEntryRepository.class)
					.findAll().stream().map(event -> event.getDetails()).collect(java.util.stream.Collectors.toList()));
			assertTrue(events.contains("à la place de celui donné par le headoffice"), events);
			for (String secret : new String[] { "Premier-", "Own-1", "$2a$", "BADGE-" }) {
				assertFalse(events.contains(secret), secret + " in " + events);
			}
		});
	}

	private static MockHttpServletResponse choose(SignInPath path, String login, String given, String own) {
		return path.call("POST /login/password", null, "{\"username\":\"" + login + "\",\"password\":\"" + given
				+ "\",\"newPassword\":\"" + own + "\"}");
	}

	@Test
	@DisplayName("Read only here: no new user nor role, none of the head office's changed, deleted nor given a badge; the store's own old"
			+ " user still changed and switched off, its own role too, and the administrator still theirs")
	void readOnly() {
		store("HEAD_OFFICE", (accounts, context) -> {
			SignInPath path = accounts.path;
			String admin = administrator(accounts, context);
			UserAccount amel = fromTheHeadOffice(context, path, "amel", "POS_USER", "Premier-1");
			UserAccount own = fromTheHeadOffice(context, path, "own", "POS_USER", "Premier-2");
			own.setHeadOfficeKey(null);
			own = path.users.save(own);
			AppRoleRepository roles = context.getBean(AppRoleRepository.class);
			AppRole cashier = roles.findByName("POS_USER").get();
			cashier.setHeadOfficeKey("key-role");
			roles.save(cashier);
			String user = "STORE_USER_HEAD_OFFICE_DECIDES", role = "STORE_ROLE_HEAD_OFFICE_DECIDES";

			refused(409, user, path, path.call("POST /user-account", admin, "{\"username\":\"nour\",\"password\":\"Nour-1234\",\"fullName\":"
					+ "\"Nour\",\"appRoleId\":" + cashier.getId() + "}"));
			String row = "/user-account/" + amel.getId();
			refused(409, user, path, path.call("PUT " + row, admin, "{\"fullName\":\"X\"}"));
			refused(409, user, path, path.call("PUT " + row, admin, "{\"active\":false}"));
			refused(409, user, path, path.call("POST " + row + "/badge/generate", admin, "{}"));
			refused(409, user, path, path.call("POST " + row + "/badge/revoke", admin, "{\"reason\":\"perdu\"}"));
			refused(409, user, path, path.call("POST " + row + "/badge/reactivate", admin, "{}"));
			refused(409, user, path, path.call("DELETE " + row, admin));
			assertEquals("amel true", path.account("amel").getFullName() + " " + path.account("amel").getActive());

			assertEquals(200, path.call("PUT /user-account/" + own.getId(), admin, "{\"password\":\"Own-Pass-7\"}").getStatus());
			assertNull(path.account("own").getPasswordToChoose(), "the administrator's password is not to be changed");
			assertEquals(200, path.call("PUT /user-account/" + own.getId(), admin, "{\"active\":false}").getStatus());
			assertFalse(path.account("own").getActive());
			assertEquals(200, path.call("PUT /user-account/" + path.account("admin").getId(), admin, "{\"fullName\":\"Zein\"}").getStatus());

			String body = "{\"name\":\"STOCK\",\"label\":\"Stock\",\"isPosRole\":false,\"permissions\":[\"read:home\"]}";
			refused(409, role, path, path.call("POST /app-roles", admin, body));
			refused(409, role, path, path.call("PUT /app-roles/" + cashier.getId(), admin, body));
			refused(409, role, path, path.call("DELETE /app-roles/" + cashier.getId(), admin));
			assertEquals(200, path.call("PUT /app-roles/" + roles.findByName("RESPONSIBLE").get().getId(), admin, body).getStatus());

			String page = SignInPath.text(path.call("GET /user-account", admin));
			assertTrue(page.contains("\"headOffice\":true") && page.contains("\"passwordToChoose\":true"), page);
			assertFalse(page.contains("key-amel") || page.contains("$2a$"), page);
			MockHttpServletResponse state = path.call("GET /user-account/head-office-state", admin);
			assertEquals("200 WAITING", state.getStatus() + " " + path.value(state, "state"));
		});
	}

	@Test
	@DisplayName("Switched off by the head office with an open session: they go on until it is closed; after it no other session, no"
			+ " \"Gestion\", and they become inactive")
	void switchedOff() {
		store("HEAD_OFFICE", (accounts, context) -> {
			SignInPath path = accounts.path;
			administrator(accounts, context);
			fromTheHeadOffice(context, path, "amel", "POS_USER", "Premier-1");
			choose(path, "amel", "Premier-1", "Amel-Own-1");
			String amel = path.signIn("amel", "Amel-Own-1");
			MockHttpServletResponse open = path.call("POST /cashier-session/open", amel, "{\"openingCash\":50}");
			assertEquals(200, open.getStatus(), SignInPath.text(open));
			UserAccount row = path.account("amel");
			row.setSwitchOffWaiting(true);
			path.users.save(row);
			UserSwitchOff switchOff = context.getBean(UserSwitchOff.class);
			assertFalse(switchOff.refuses(row));
			switchOff.sweep();
			assertEquals(Boolean.TRUE, path.account("amel").getActive());
			assertEquals(200, path.call("GET /general-setup", amel).getStatus());

			context.getBean(org.springframework.jdbc.core.JdbcTemplate.class).update("update cashier_session set status = 'CLOSED'");
			assertTrue(switchOff.refuses(row));
			refused(409, "USER_SWITCHED_OFF", path, path.call("POST /cashier-session/open", amel, "{\"openingCash\":50}"));
		});
	}

	@Test
	@DisplayName("ownership.users=LOCAL (or no line): the users the head office gave before are the store's to change, and nothing of it"
			+ " answers")
	void local() {
		store("LOCAL", (accounts, context) -> {
			SignInPath path = accounts.path;
			String admin = administrator(accounts, context);
			UserAccount amel = fromTheHeadOffice(context, path, "amel", "POS_USER", "Premier-1");
			assertEquals(200, path.call("PUT /user-account/" + amel.getId(), admin,
					"{\"badgeCode\":\"BADGE-NEW-1\",\"password\":\"Amel-Pass-1\"}").getStatus());
			UserAccount now = path.account("amel");
			assertEquals("BADGE-NEW-1 null null", now.getBadgeCode() + " " + now.getHeadOfficeBadge() + " " + now.getPasswordToChoose());
			assertNotNull(path.signIn("amel", "Amel-Pass-1"));
			accounts.create(admin, "nour", "POS_USER");
			assertEquals(0, context.getBeanNamesForType(UserSwitchOff.class).length);
		});
	}
}
