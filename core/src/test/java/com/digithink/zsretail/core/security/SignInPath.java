package com.digithink.zsretail.core.security;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.imageio.ImageIO;
import javax.servlet.Filter;

import org.mockito.Mockito;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

import com.auth0.jwt.JWT;
import com.auth0.jwt.algorithms.Algorithm;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.LicenseStatus;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.service.LicenseService;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0, the rights of the API, steps 1 and 2, by the real path: a whole application (WholeContext), its security filters,
 * its database and its real login, with a cashier, a responsible and an administrator holding the rights the application gives
 * their roles. Used by SignInPathTest of the store and of the head office, once per kind of installation.
 */
public final class SignInPath {

	public static final String CASHIER = "cash1", RESPONSIBLE = "resp1", ADMIN = "admin1";

	/** Every address closed at step 2: no page, no job, no application asked for it (docs/modules/sign-in.md). */
	private static final String[] CLOSED = {
			// the three generic reads, wherever they were
			"GET /item/findByField", "GET /item/1/exists", "GET /item/count", "GET /customer/count", "GET /location/count",
			"GET /payment-method/findByField", "GET /admin/headoffice/stores/findByField", "GET /admin/headoffice/stores/count",
			// a document is written through its own addresses only
			"GET /sales-header", "GET /sales-header/1", "POST /sales-header", "PUT /sales-header/1", "DELETE /sales-header/1",
			"GET /sales-header/table-status", "GET /sales-line", "GET /sales-line/1", "POST /sales-line", "PUT /sales-line/1",
			"DELETE /sales-line/1", "GET /payment", "GET /payment/1", "POST /payment", "PUT /payment/1", "DELETE /payment/1",
			"GET /return-header", "GET /return-header/1", "POST /return-header", "PUT /return-header/1", "DELETE /return-header/1",
			"GET /return-voucher", "GET /return-voucher/1", "POST /return-voucher", "PUT /return-voucher/1",
			"DELETE /return-voucher/1", "GET /purchase-header", "GET /purchase-header/1", "POST /purchase-header",
			"PUT /purchase-header/1", "DELETE /purchase-header/1", "GET /cashier-session", "GET /cashier-session/1",
			"POST /cashier-session", "PUT /cashier-session/1", "DELETE /cashier-session/1", "POST /cashier-session/1/close",
			// prices, discounts, the item card's rows
			"GET /sales-price", "GET /sales-price/1", "POST /sales-price", "PUT /sales-price/1", "DELETE /sales-price/1",
			"GET /sales-discount", "GET /sales-discount/1", "POST /sales-discount", "PUT /sales-discount/1",
			"DELETE /sales-discount/1", "GET /item-barcode/1", "PUT /item-barcode/1", "GET /item-composition",
			"GET /item-composition/1", "PUT /item-composition/1",
			// settings, users, roles, cards
			"GET /general-setup/1", "POST /general-setup", "DELETE /general-setup/1", "PUT /user-account/1/toggle-status",
			"GET /app-roles/permissions", "GET /app-roles/1", "DELETE /customer/1", "DELETE /vendor/1",
			"PUT /loyalty/member/1/link-customer",
			// whole lists and reads no page asks for
			"GET /item", "GET /customer", "GET /promotion", "GET /item/by-family/1", "GET /item/1/calculate-price",
			"GET /item/1/images", "GET /badge/B1/scan-history", "GET /warranty/1" };

	/** Still open to who is signed in: the pages and the till read them. */
	private static final String[] OPEN = { "/general-setup", "/item-family", "/item-sub-family", "/location", "/payment-method",
			"/vendor", "/member-function", "/app-roles", "/user-account/cashiers", "/item/search?q=a" };

	private final ObjectMapper json = new ObjectMapper();
	private final ConfigurableApplicationContext context;
	private final boolean headOffice;
	private final Path images;
	public final MockMvc mvc;
	public final UserAccountRepository users;
	/** Sent with every call, as a page does (the POS page's number). */
	public final java.util.Map<String, String> headers = new java.util.HashMap<>();
	private final PasswordEncoder encoder;
	private final JwtTokens tokens;

	/** With the three users, their passwords their own. */
	public SignInPath(ConfigurableApplicationContext context, boolean headOffice, Path images) {
		this(context, headOffice, images, true);
	}

	/** An empty database: no role, no user. */
	static SignInPath withoutUsers(ConfigurableApplicationContext context, boolean headOffice, Path images) {
		return new SignInPath(context, headOffice, images, false);
	}

	private SignInPath(ConfigurableApplicationContext context, boolean headOffice, Path images, boolean withUsers) {
		this.context = context;
		this.headOffice = headOffice;
		this.images = images;
		this.users = context.getBean(UserAccountRepository.class);
		this.encoder = context.getBean(PasswordEncoder.class);
		this.tokens = context.getBean(JwtTokens.class);
		LicenseService valid = Mockito.mock(LicenseService.class);
		Mockito.when(valid.getStatus()).thenReturn(LicenseStatus.VALID);
		ReflectionTestUtils.setField(context.getBean(LicenseFilter.class), "licenseService", valid);
		this.mvc = MockMvcBuilders.webAppContextSetup((WebApplicationContext) context)
				.addFilters(context.getBean("springSecurityFilterChain", Filter.class)).build();
		if (!withUsers) {
			return;
		}
		user(CASHIER, role("POS_USER", true, "POS_PERMISSIONS"));
		user(RESPONSIBLE, role("RESPONSIBLE", false, "RESPONSIBLE_PERMISSIONS"));
		user(ADMIN, headOffice ? role("ADMIN", false, "HEAD_OFFICE_ADMIN_PERMISSIONS", "API_CHECKED_ADMIN_PERMISSIONS")
				: role("ADMIN", false, "ADMIN_PERMISSIONS", "API_CHECKED_ADMIN_PERMISSIONS"));
	}

	@SuppressWarnings("unchecked")
	private AppRole role(String name, boolean till, String... sets) {
		Set<String> rights = new HashSet<>();
		try {
			for (String set : sets) {
				Field f = Class.forName("com.digithink.zsretail.core.service.ZZDataInitializer").getDeclaredField(set);
				f.setAccessible(true);
				rights.addAll((Set<String>) f.get(null));
			}
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
		AppRole role = new AppRole();
		role.setName(name);
		role.setLabel(name);
		role.setIsPosRole(till);
		role.setPermissions(rights);
		return context.getBean(AppRoleRepository.class).save(role);
	}

	private void user(String login, AppRole role) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setFullName(login);
		user.setPassword(encoder.encode(password(login)));
		user.setAppRole(role);
		users.save(user);
	}

	public static String password(String login) {
		return login + "-Pass1";
	}

	public UserAccount account(String login) {
		return users.findByUsername(login).get();
	}

	public void setting(String code, String value) {
		GeneralSetup row = new GeneralSetup();
		row.setCode(code);
		row.setValeur(value);
		context.getBean(GeneralSetupRepository.class).save(row);
	}

	// ─── The calls ───────────────────────────────────────────────────

	/** Signs in at the login page: the token given, or null when refused. */
	public String signIn(String login, String password) {
		MockHttpServletResponse answer = signInAnswer(login, password);
		return answer.getStatus() == 200 ? answer.getHeader(SecurityParams.JWT_HEADER_NAME) : null;
	}

	public MockHttpServletResponse signInAnswer(String login, String password) {
		return send(
				MockMvcRequestBuilders.post("/login").servletPath("/login").header("username", login).header("password", password));
	}

	/** "GET /item/1", signed in with {@code token} (null: without a sign-in), a JSON body when it is a write. */
	public MockHttpServletResponse call(String address, String token, String body) {
		String[] parts = address.split(" ");
		MockHttpServletRequestBuilder request = MockMvcRequestBuilders.request(HttpMethod.valueOf(parts[0]), parts[1]);
		if (!"GET".equals(parts[0])) {
			request.contentType(MediaType.APPLICATION_JSON).content(body == null ? "{}" : body);
		}
		headers.forEach(request::header);
		return send(token == null ? request : request.header(SecurityParams.JWT_HEADER_NAME, token));
	}

	public MockHttpServletResponse call(String address, String token) {
		return call(address, token, null);
	}

	private MockHttpServletResponse send(MockHttpServletRequestBuilder request) {
		try {
			return mvc.perform(request).andReturn().getResponse();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}

	public static String text(MockHttpServletResponse answer) {
		try {
			return answer.getStatus() + " " + answer.getContentAsString();
		} catch (java.io.UnsupportedEncodingException e) {
			throw new IllegalStateException(e);
		}
	}

	public String value(MockHttpServletResponse answer, String name) {
		try {
			return json.readTree(answer.getContentAsString()).path(name).asText(null);
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Refused at the door: 401 with its code, and the text the login page may show. */
	public void refused(MockHttpServletResponse answer, SignInRefusal why) {
		assertEquals(401, answer.getStatus(), text(answer));
		assertEquals(why.name(), value(answer, "code"));
		assertNotNull(value(answer, "error"));
		assertNull(answer.getHeader(SecurityParams.RENEWED_HEADER), "a refused sign-in is never renewed");
	}

	// ─── The checks ──────────────────────────────────────────────────

	/** Everything steps 1 and 2 promise that holds on every kind of installation. */
	public void checkAll() {
		assertAll(this::signIns, this::renewal, this::oldKey, this::closedAddresses, this::pictures,
				this::switchedOffAndPasswordChanged);
	}

	private String signedIn(String login) {
		if (headOffice && CASHIER.equals(login)) {
			// a head office gives no sign-in to a till's role; the token shows that its rights refuse all the same
			return SecurityParams.HEADER_PREFIX + tokens.login("test", account(login)).getToken();
		}
		String token = signIn(login, password(login));
		assertNotNull(token, login + " signs in");
		return token;
	}

	private void signIns() {
		assertNull(signIn(CASHIER, "wrong"));
		if (headOffice) {
			assertNull(signIn(CASHIER, password(CASHIER)), "no till's role on a head office");
		}
		for (String login : new String[] { CASHIER, RESPONSIBLE, ADMIN }) {
			String token = signedIn(login);
			List<String> refused = new ArrayList<>();
			for (String address : OPEN) {
				MockHttpServletResponse answer = call("GET " + address, token);
				if (answer.getStatus() != 200) {
					refused.add(address + " -> " + text(answer));
				}
				assertNull(answer.getHeader(SecurityParams.RENEWED_HEADER), "a fresh sign-in is not given again");
			}
			assertTrue(refused.isEmpty(), login + ": " + refused);
		}
		assertEquals(401, call("GET /general-setup", null).getStatus());
		assertEquals(200, call("GET /config", null).getStatus());
	}

	private void renewal() {
		long now = System.currentTimeMillis();
		UserAccount cashier = account(CASHIER);
		String old = SecurityParams.HEADER_PREFIX + tokens.login("test", cashier, new Date(now - 20 * 60_000L)).getToken();
		MockHttpServletResponse answer = call("GET /general-setup", old);
		assertEquals(200, answer.getStatus());
		String renewed = answer.getHeader(SecurityParams.RENEWED_HEADER);
		assertNotNull(renewed, "a sign-in of twenty minutes is given again");
		assertEquals(200, call("GET /general-setup", SecurityParams.HEADER_PREFIX + renewed).getStatus());
		// even a refused or unknown address renews it: the user works
		assertNotNull(call("GET /no-such-address", old).getHeader(SecurityParams.RENEWED_HEADER));
		String late = SecurityParams.HEADER_PREFIX + tokens
				.login("test", cashier, new Date(now - (JwtTokens.DEFAULT_HOURS * 60 + 1) * 60_000L)).getToken();
		refused(call("GET /general-setup", late), SignInRefusal.SIGN_IN_EXPIRED);
	}

	/** A sign-in made before the update, or with any other key: refused, but the public addresses still answer it. */
	private void oldKey() {
		String foreign = SecurityParams.HEADER_PREFIX + JWT.create().withSubject(ADMIN)
				.withExpiresAt(new Date(System.currentTimeMillis() + 100L * 24 * 3600_000)).sign(Algorithm.HMAC256("another key"));
		refused(call("GET /general-setup", foreign), SignInRefusal.SIGN_IN_AGAIN);
		refused(call("GET /general-setup", "Bearer not-a-token"), SignInRefusal.SIGN_IN_AGAIN);
		assertEquals(200, call("GET /config", foreign).getStatus());
		assertEquals(200, send(MockMvcRequestBuilders.post("/login").servletPath("/login").header("username", ADMIN)
				.header("password", password(ADMIN)).header(SecurityParams.JWT_HEADER_NAME, foreign)).getStatus());
	}

	private void closedAddresses() {
		String admin = signedIn(ADMIN), cashier = signedIn(CASHIER);
		List<String> open = new ArrayList<>();
		for (String address : CLOSED) {
			assertEquals(401, call(address, null).getStatus(), address + " without a sign-in");
			for (String token : new String[] { admin, cashier }) {
				MockHttpServletResponse answer = call(address, token);
				int status = answer.getStatus();
				// 400: "GET /item/count" now reads as GET /item/{id} with an id that is not a number
				boolean word = status == 400 && address.matches("GET .*/(findByField|count)");
				if (status != 403 && status != 404 && status != 405 && !word) {
					open.add(address + " -> " + text(answer));
				}
			}
		}
		assertTrue(open.isEmpty(), "still open: " + open);
	}

	private void pictures() throws Exception {
		ItemFamily family = new ItemFamily();
		family.setCode("PIC");
		family.setName("Pictures");
		ItemFamilyRepository families = context.getBean(ItemFamilyRepository.class);
		long id = families.save(family).getId();
		Path file = images.resolve("family").resolve(id + ".jpg");
		String url = "/item-image/family/" + id;
		String admin = signedIn(ADMIN), cashier = signedIn(CASHIER);

		assertEquals(401, picture(url, null).getStatus());
		assertEquals(403, picture(url, cashier).getStatus());
		assertFalse(Files.exists(file));
		assertEquals(404, call("GET " + url, null).getStatus());

		assertEquals(400, picture("/item-image/elsewhere/" + id, admin).getStatus());
		assertFalse(Files.exists(images.resolve("elsewhere")), "no folder for an unknown type");
		MockHttpServletResponse sent = picture(url, admin);
		assertEquals(200, sent.getStatus(), text(sent));
		assertTrue(Files.exists(file));
		assertEquals(200, call("GET " + url, null).getStatus(), "read without a sign-in, as today");

		assertEquals(401, call("DELETE " + url, null).getStatus());
		assertEquals(403, call("DELETE " + url, cashier).getStatus());
		assertTrue(Files.exists(file));
		assertEquals(id + ".jpg", families.findById(id).get().getImageFilename());

		// each type asks the right of its own page
		String of = headOffice ? "read:admin-headoffice-item" : "read:admin-item";
		String[][] pages = { { "item", headOffice ? of + "s" : of + "-management" }, { "family", of + "-families" },
				{ "subfamily", of + "-subfamilies" } };
		AppRoleRepository roles = context.getBean(AppRoleRepository.class);
		AppRole responsible = roles.findByName("RESPONSIBLE").get();
		Set<String> before = new HashSet<>(responsible.getPermissions());
		String token = signedIn(RESPONSIBLE);
		for (String[] held : pages) {
			responsible.setPermissions(new HashSet<>(java.util.Collections.singleton(held[1])));
			responsible = roles.save(responsible);
			for (String[] asked : pages) {
				int status = call("DELETE /item-image/" + asked[0] + "/999999", token).getStatus();
				assertEquals(asked == held ? 500 : 403, status, held[1] + " asks " + asked[0]); // 500: no such row, the right passed
			}
		}
		responsible.setPermissions(before);
		roles.save(responsible);

		assertEquals(200, call("DELETE " + url, admin).getStatus());
		assertFalse(Files.exists(file));
	}

	/** A file sent to {@code url}. */
	MockHttpServletResponse picture(String url, String token) throws Exception {
		ByteArrayOutputStream png = new ByteArrayOutputStream();
		ImageIO.write(new BufferedImage(8, 8, BufferedImage.TYPE_INT_RGB), "png", png);
		MockHttpServletRequestBuilder request = MockMvcRequestBuilders.multipart(url)
				.file(new MockMultipartFile("file", "x.png", "image/png", png.toByteArray()));
		return send(token == null ? request : request.header(SecurityParams.JWT_HEADER_NAME, token));
	}

	/** By the addresses of the Users page, as an administrator does it: the next action of the user is refused. */
	private void switchedOffAndPasswordChanged() {
		String admin = signedIn(ADMIN), responsible = signedIn(RESPONSIBLE);
		String address = "/user-account/" + account(RESPONSIBLE).getId();
		assertEquals(200, call("GET /general-setup", responsible).getStatus());

		change(address, admin, "active", false);
		refused(call("GET /general-setup", responsible), SignInRefusal.SIGN_IN_USER_OFF);
		assertNull(signIn(RESPONSIBLE, password(RESPONSIBLE)), "no new sign-in either");
		change(address, admin, "active", true);
		assertEquals(200, call("GET /general-setup", responsible).getStatus(), "back on: the same sign-in goes on");

		change(address, admin, "password", "Another-Pass2");
		refused(call("GET /general-setup", responsible), SignInRefusal.SIGN_IN_PASSWORD_CHANGED);
		assertNull(signIn(RESPONSIBLE, password(RESPONSIBLE)));
		String again = signIn(RESPONSIBLE, "Another-Pass2");
		assertEquals(200, call("GET /general-setup", again).getStatus());
		change(address, admin, "fullName", "A new name");
		assertEquals(200, call("GET /general-setup", again).getStatus(), "another change signs nobody out");
		assertEquals(200, call("GET /general-setup", admin).getStatus(), "nor does it the administrator");
		change(address, admin, "password", password(RESPONSIBLE));
	}

	private void change(String address, String admin, String field, Object value) {
		try {
			java.util.Map<String, Object> body = json.readValue(call("GET " + address, admin).getContentAsString(),
					new com.fasterxml.jackson.core.type.TypeReference<java.util.Map<String, Object>>() {
					});
			body.put(field, value);
			MockHttpServletResponse answer = call("PUT " + address, admin, json.writeValueAsString(body));
			assertEquals(200, answer.getStatus(), text(answer));
		} catch (java.io.IOException e) {
			throw new IllegalStateException(e);
		}
	}
}
