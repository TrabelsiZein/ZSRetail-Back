package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.service.ZZDataInitializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/** 3.12.0: the first users of an installation, new or of before, by the real sign-in (FactoryAccountsTest, store and head office). */
public final class FactoryAccounts {

	public final SignInPath path;
	private final ConfigurableApplicationContext context;
	private final ObjectMapper json = new ObjectMapper();

	/** The roles of a first start, no user. */
	public FactoryAccounts(ConfigurableApplicationContext context, boolean headOffice, Path folder) {
		this.context = context;
		this.path = SignInPath.withoutUsers(context, headOffice, folder);
		ReflectionTestUtils.invokeMethod(context.getBean(ZZDataInitializer.class), "ensureDefaultRoles");
	}

	/** The first start of an empty database, then the administrator's first sign-in: their token. */
	public String newInstallation() {
		ReflectionTestUtils.invokeMethod(context.getBean(ZZDataInitializer.class), "initUsers");
		assertEquals(Arrays.asList("admin"), path.users.findAll().stream().map(UserAccount::getUsername).collect(Collectors.toList()));
		String admin = choosesFirst("admin", FactoryPasswords.OF_ADMIN, "Own-Pass-1");
		assertEquals(400, path.call("POST /user-account", admin, user("nour", "cashier", "ADMIN")).getStatus(),
				"no user gets a password everybody knows");
		return admin;
	}

	/** The three users a store of before 3.12.0 was given. */
	public void usersOfBefore() {
		String[][] given = { { "admin", "P@ssw0rd", "ADMIN" }, { "responsible", "123.0", "RESPONSIBLE" }, { "cashier", "cashier", "POS_USER" } };
		for (String[] one : given) {
			UserAccount user = new UserAccount();
			user.setUsername(one[0]);
			user.setFullName(one[0]);
			user.setPassword(context.getBean(PasswordEncoder.class).encode(one[1]));
			user.setAppRole(context.getBean(AppRoleRepository.class).findByName(one[2]).get());
			if ("responsible".equals(one[0])) {
				user.setBadgeCode("RESP-0001");
				user.setBadgeRevoked(false);
			}
			path.users.save(user);
		}
	}

	/** Every user as the database has them. */
	public List<String> rows() {
		return path.users.findAll().stream().map(user -> user.getUsername() + " " + user.getPassword() + " " + user.getActive() + " "
				+ user.getAppRole().getId() + " " + user.getBadgeCode()).sorted().collect(Collectors.toList());
	}

	/** signin.reset-admin: admin, switched off, their password forgotten, comes back; each value works once. */
	public void forgottenByAdmin(String own) {
		AdminReset reset = context.getBean(AdminReset.class);
		String before = path.signIn("admin", own);
		UserAccount admin = path.account("admin");
		admin.setActive(false);
		path.users.save(admin);
		List<String> others = rows().stream().filter(row -> !row.startsWith("admin ")).collect(Collectors.toList());
		reset.atStart(); // no line in the file: nothing
		assertEquals("403", path.value(path.signInAnswer("admin", FactoryPasswords.OF_ADMIN), "code"), "an ordinary refusal");

		reset.reset("2026-12-25");
		assertEquals(401, path.call("GET /general-setup", before).getStatus(), "the sign-in of before ends");
		choosesFirst("admin", FactoryPasswords.OF_ADMIN, "Own-Pass-8");
		assertEquals(others, rows().stream().filter(row -> !row.startsWith("admin ")).collect(Collectors.toList()));

		reset.reset("2026-12-25"); // the line left in the file, at the next start
		assertNotNull(path.signIn("admin", "Own-Pass-8"));
		reset.reset("2026-12-26");
		choosesFirst("admin", FactoryPasswords.OF_ADMIN, "Own-Pass-9");
		reset.reset("2026-12-25"); // an older one never works again
		reset.reset(String.join("", java.util.Collections.nCopies(65, "x")));
		assertNotNull(path.signIn("admin", "Own-Pass-9"));
	}

	/** Refused everywhere with the password of the installation, then their own one: the token of the sign-in with it. */
	public String choosesFirst(String login, String given, String own) {
		MockHttpServletResponse refused = path.signInAnswer(login, given);
		assertEquals(403, refused.getStatus());
		assertEquals("PASSWORD_CHANGE_REQUIRED", path.value(refused, "code"));
		assertNull(refused.getHeader(SecurityParams.JWT_HEADER_NAME), "no sign-in is given");
		assertNull(path.value(refused, "token"));

		String[][] tries = { { given, given, "400", "PASSWORD_FACTORY" }, { given, "123.0", "400", "PASSWORD_FACTORY" },
				{ given, "short", "400", "PASSWORD_SHORT" }, { given, null, "400", "PASSWORD_SHORT" }, { "not-it", own, "403", null } };
		for (String[] one : tries) {
			MockHttpServletResponse answer = choose(login, one[0], one[1]);
			assertEquals(Integer.parseInt(one[2]), answer.getStatus(), SignInPath.text(answer));
			assertEquals(one[3], path.value(answer, "code"));
		}
		assertEquals(204, choose(login, given, own).getStatus());
		assertNull(path.signIn(login, given), "the old one is over");
		MockHttpServletResponse again = choose(login, own, "Another-One");
		assertEquals(409, again.getStatus(), "the address changes no other password");
		String token = path.signIn(login, own);
		assertNotNull(token);
		return token;
	}

	private MockHttpServletResponse choose(String login, String password, String own) {
		return path.call("POST /login/password", null, json.createObjectNode().put("username", login).put("password", password)
				.put("newPassword", own).toString());
	}

	/** On the Users page, as the administrator does it; their password is {@link SignInPath#password}. */
	public void create(String admin, String login, String role) {
		MockHttpServletResponse answer = path.call("POST /user-account", admin, user(login, SignInPath.password(login), role));
		assertEquals(201, answer.getStatus(), SignInPath.text(answer));
	}

	private String user(String login, String password, String role) {
		return json.createObjectNode().put("username", login).put("fullName", login).put("password", password)
				.put("appRoleId", context.getBean(AppRoleRepository.class).findByName(role).get().getId()).toString();
	}

	/** Who the Users page shows as still having the password of the installation. */
	public List<String> shown(String admin) {
		try {
			List<String> shown = new ArrayList<>();
			for (JsonNode user : json.readTree(path.call("GET /user-account", admin).getContentAsString())) {
				if (user.path("factoryPassword").asBoolean()) {
					shown.add(user.path("username").asText());
				}
			}
			return shown;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
