package com.digithink.zsretail.core.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.service.UserAccountService;

/**
 * 3.4.0 (rows check 2): the badge typed in the Users add popup is saved by POST /user-account, checked as an update
 * checks it (format, a code no other user holds, the date); it was dropped before. The real API, service and badge
 * format check; the repositories mocked.
 */
class UserAccountCreateBadgeTest {

	private final UserAccountRepository accounts = mock(UserAccountRepository.class);
	private final AppRoleRepository roles = mock(AppRoleRepository.class);
	private final CurrentUserProvider current = mock(CurrentUserProvider.class);
	private final AtomicReference<UserAccount> saved = new AtomicReference<>();
	/** 3.4.0, event log step 9: the events the real API and service write. */
	private final com.digithink.zsretail.core.support.InMemoryEventLog log = new com.digithink.zsretail.core.support.InMemoryEventLog();
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		UserAccountService users = new UserAccountService();
		PasswordEncoder encoder = mock(PasswordEncoder.class);
		when(encoder.encode(anyString())).thenReturn("$2a$encoded");
		ReflectionTestUtils.setField(users, "accountRepository", accounts);
		ReflectionTestUtils.setField(users, "appRoleRepository", roles);
		ReflectionTestUtils.setField(users, "passwordEncoder", encoder);
		ReflectionTestUtils.setField(users, "currentUserProvider", current);
		ReflectionTestUtils.setField(users, "adminEvents", new com.digithink.zsretail.core.eventlog.service.AdminEvents(log.eventLog()));

		UserAccountAPI api = new UserAccountAPI();
		ReflectionTestUtils.setField(api, "userAccountService", users);
		ReflectionTestUtils.setField(api, "badgeService", new BadgeService());
		ReflectionTestUtils.setField(api, "currentUserProvider", current);
		ReflectionTestUtils.setField(api, "applicationModeService", mock(ApplicationModeService.class));
		ReflectionTestUtils.setField(api, "accountRepository", accounts);
		mvc = MockMvcBuilders.standaloneSetup(api).build();

		AppRole admin = new AppRole("ADMIN", "ADMIN", false);
		admin.setId(1L);
		AppRole cashier = new AppRole("POS_USER", "POS_USER", true);
		cashier.setId(3L);
		UserAccount actor = new UserAccount();
		actor.setId(1L);
		actor.setUsername("admin");
		actor.setAppRole(admin);
		when(current.getCurrentUser()).thenReturn(actor);
		when(current.getCurrentUserName()).thenReturn("admin");
		when(current.currentUserHasPermission(anyString())).thenReturn(true);
		when(roles.findById(3L)).thenReturn(Optional.of(cashier));
		when(accounts.findByUsername(anyString())).thenReturn(Optional.empty());
		when(accounts.findByBadgeCode(anyString())).thenReturn(Optional.empty());
		when(accounts.save(any())).thenAnswer(call -> {
			UserAccount user = call.getArgument(0);
			user.setId(9L);
			saved.set(user);
			return user;
		});
	}

	private MockHttpServletResponse create(String badge, String expiration) throws Exception {
		String body = "{\"username\":\"caissier_test\",\"password\":\"probe-password\",\"fullName\":\"Caissier Test\","
				+ "\"appRoleId\":3" + (badge == null ? "" : ",\"badgeCode\":\"" + badge + "\"")
				+ (expiration == null ? "" : ",\"badgeExpirationDate\":\"" + expiration + "\"") + "}";
		return mvc.perform(post("/user-account").contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(body)).andReturn()
				.getResponse();
	}

	@Test
	@DisplayName("Created with a badge: the code (trimmed) and its date are saved")
	void createdWithBadge() throws Exception {
		MockHttpServletResponse answer = create(" CAISSIER-TEST-001 ", "2026-12-31T23:59");
		assertEquals(201, answer.getStatus(), answer.getContentAsString());
		assertEquals("CAISSIER-TEST-001", saved.get().getBadgeCode());
		assertEquals(LocalDateTime.of(2026, 12, 31, 23, 59), saved.get().getBadgeExpirationDate());
		assertEquals(java.util.Arrays.asList("USER_CREATED"), log.codes(), "3.4.0: the creation logged");
		assertEquals("Utilisateur créé : Caissier Test (caissier_test), rôle POS_USER, avec un badge.", log.rows.get(0).getDetails());
	}

	@Test
	@DisplayName("Created without a badge (the popup's empty fields): no code, no date")
	void createdWithoutBadge() throws Exception {
		assertEquals(201, create("", "").getStatus());
		assertNull(saved.get().getBadgeCode());
		assertNull(saved.get().getBadgeExpirationDate());
	}

	@Test
	@DisplayName("A badge code another user holds: refused, said, nothing saved")
	void duplicateBadge() throws Exception {
		UserAccount holder = new UserAccount();
		holder.setId(4L);
		holder.setUsername("amira");
		when(accounts.findByBadgeCode("CAISSIER-TEST-001")).thenReturn(Optional.of(holder));
		MockHttpServletResponse answer = create("CAISSIER-TEST-001", null);
		assertEquals(400, answer.getStatus());
		assertTrue(answer.getContentAsString().contains("Badge code already exists"), answer.getContentAsString());
		assertTrue(answer.getContentAsString().contains("\"code\":\"BADGE_CODE_TAKEN\",\"params\":{\"username\":\"amira\"}"),
				answer.getContentAsString());
		verify(accounts, never()).save(any());
		assertTrue(log.rows.isEmpty(), "refused: no event");
	}

	@Test
	@DisplayName("A badge code of a wrong format, or a date unreadable: refused, said, nothing saved")
	void badFormat() throws Exception {
		MockHttpServletResponse answer = create(ARABIC, null);
		assertEquals(400, answer.getStatus());
		assertTrue(answer.getContentAsString().contains("Invalid badge code format"), answer.getContentAsString());
		answer = create("CAISSIER-TEST-001", "31/12/2026");
		assertEquals(400, answer.getStatus());
		assertTrue(answer.getContentAsString().contains("Invalid badge expiration date"), answer.getContentAsString());
		verify(accounts, never()).save(any());
	}

	/** Letters the column cannot keep. */
	private static final String ARABIC = "\u0634\u0627\u0631\u0629 12";

	/** Codes of real printed badges. */
	private static final String[] PRINTED = { "KTR7B3&m!wD5", "N8pE%XCkvLqz", "a47tYJ9H#K#U", "sLDD3f!B$y8R" };

	private MockHttpServletResponse update(UserAccount user, String badge) throws Exception {
		when(accounts.findById(user.getId())).thenReturn(Optional.of(user));
		String body = new com.fasterxml.jackson.databind.ObjectMapper()
				.writeValueAsString(java.util.Collections.singletonMap("badgeCode", badge));
		return mvc.perform(put("/user-account/" + user.getId()).contentType(MediaType.APPLICATION_JSON).accept(MediaType.APPLICATION_JSON).content(body))
				.andReturn().getResponse();
	}

	private static UserAccount user(long id, String badge) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername("user" + id);
		user.setBadgeCode(badge);
		return user;
	}

	@Test
	@DisplayName("The printed badges with signs: given at the creation and by an update, saved as they are")
	void printedBadges() throws Exception {
		for (String code : PRINTED) {
			assertEquals(201, create(code, null).getStatus(), code);
			assertEquals(code, saved.get().getBadgeCode());
			MockHttpServletResponse answer = update(user(9, "OLD-1234"), code);
			assertEquals(200, answer.getStatus(), answer.getContentAsString());
			assertEquals(code, saved.get().getBadgeCode());
		}
	}

	@Test
	@DisplayName("3.13.1, the rule: 1 to 50 characters, every one the column keeps (accents, spaces inside), no other alphabet")
	void rule() {
		BadgeService badges = new BadgeService();
		for (char c = 0; c < 0x180; c++) { // windows-1252, the code page of the columns
			boolean kept = c < 0x80 || c >= 0xA0 && c <= 0xFF || "\u0152\u0153\u0160\u0161\u0178\u017D\u017E".indexOf(c) >= 0;
			assertEquals(kept, badges.validateBadgeCode("ABC" + c + "DEF"), "character " + (int) c);
		}
		String fifty = new String(new char[50]).replace('\0', '\u00E9');
		assertTrue(badges.validateBadgeCode(fifty), "50");
		assertTrue(badges.validateBadgeCode("  " + fifty + " "), "50, the spaces around it apart");
		for (String refused : new String[] { null, "", "      ", "\u00A0", fifty + "#", ARABIC, "\u4E2D" }) {
			assertEquals(false, badges.validateBadgeCode(refused), String.valueOf(refused));
		}
		for (String accepted : new String[] { "7", "A!2$5", "KTR7 B3&m", "\u00E9\u00E0\u00E9'(", "\u20AC1", "CAISSIER-01", "123456" }) {
			assertTrue(badges.validateBadgeCode(accepted), accepted);
		}
	}

	@Test
	@DisplayName("3.13.1: the spaces around a code go, as the front removes them, the no-break space too; those inside stay")
	void spacesAround() throws Exception {
		assertEquals("A  B", BadgeService.trimmed(" \u00A0\tA  B\r\n\uFEFF"));
		assertEquals("", BadgeService.trimmed(null));
		assertEquals("", BadgeService.trimmed(" \u00A0 "));
		assertEquals(200, update(user(9, "OLD-1234"), "\u00A0Amira B\u00E9ji ").getStatus());
		assertEquals("Amira B\u00E9ji", saved.get().getBadgeCode());
		assertEquals(201, create("\u00A0\u00E9 7 ", null).getStatus());
		assertEquals("\u00E9 7", saved.get().getBadgeCode());
	}

	@Test
	@DisplayName("Arabic letters or 51 characters: refused with the rule, at the creation and by an update, nothing saved")
	void refusedWithTheRule() throws Exception {
		for (String wrong : new String[] { ARABIC, new String(new char[51]).replace('\0', 'A') }) {
			for (MockHttpServletResponse answer : new MockHttpServletResponse[] { create(wrong, null), update(user(9, "OLD-1234"), wrong) }) {
				assertEquals(400, answer.getStatus(), wrong);
				assertTrue(answer.getContentAsString().contains("\"code\":\"BADGE_CODE_FORMAT\",\"params\":{\"min\":1,\"max\":50}"),
						answer.getContentAsString());
			}
		}
		verify(accounts, never()).save(any());
	}

	@Test
	@DisplayName("An update: another user's code refused, their name said; their own code, and one stored before, kept")
	void updateKeepsItsOwn() throws Exception {
		UserAccount holder = user(4, "N8pE%XCkvLqz");
		when(accounts.findByBadgeCode("N8pE%XCkvLqz")).thenReturn(Optional.of(holder));
		MockHttpServletResponse answer = update(user(9, null), "N8pE%XCkvLqz");
		assertEquals(400, answer.getStatus());
		assertTrue(answer.getContentAsString().contains("\"code\":\"BADGE_CODE_TAKEN\",\"params\":{\"username\":\"user4\"}"),
				answer.getContentAsString());
		verify(accounts, never()).save(any());

		assertEquals(200, update(holder, "N8pE%XCkvLqz").getStatus());
		assertEquals(200, update(user(9, "????"), "????").getStatus(), "stored before");
		assertEquals("????", saved.get().getBadgeCode());
	}
}
