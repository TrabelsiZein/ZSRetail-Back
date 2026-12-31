package com.digithink.zsretail.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;

import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.security.SecurityParams;
import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.security.SignInRefusal;
import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;

/**
 * 3.12.0, the rights of the API, steps 1 and 2: {@link SignInPath} on a store alone, a store of a head office and a store with
 * an ERP; on the first, the badge at the login page and a responsible's visit ("Gestion") too.
 */
class SignInPathTest {

	private static final String BADGE = "RESPONSABLE-01";

	@TempDir
	Path folder;

	private interface More {
		void check(SignInPath path, ConfigurableApplicationContext context) throws Exception;
	}

	private void check(String file, More more, String... lines) {
		WholeContext.of(StoreApplication.class, "store", file, folder, context -> {
			try {
				SignInPath path = new SignInPath(context, false, folder);
				path.checkAll();
				more.check(path, context);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, lines);
	}

	@Test
	@DisplayName("A store alone; the badge at the login page and a visit from a cashier's POS machine")
	void alone() {
		check("zen-store.properties", this::badgeAndVisit, "ownership.catalogue=LOCAL", "ownership.supply=LOCAL",
				"ownership.promotions=LOCAL", "ownership.loyalty=LOCAL", "storeorders.enabled=false", "sales.upstream=",
				"rfid.enabled=true", "warranty.enabled=true", "eventlog.enabled=true", "convention.enabled=true",
				"seller.enabled=true", "communication.enabled=true", "pos.table-management.enabled=true");
	}

	@Test
	@DisplayName("A store of a head office")
	void ofAHeadOffice() {
		check("zen-store.properties", (path, context) -> { });
	}

	@Test
	@DisplayName("A store with an ERP")
	void withAnErp() {
		check("parafendri-store.properties", (path, context) -> { });
	}

	private static void ok(MockHttpServletResponse answer) {
		assertEquals(200, answer.getStatus(), SignInPath.text(answer));
	}

	private void badgeAndVisit(SignInPath path, ConfigurableApplicationContext context) {
		path.setting("CASH_DRAWER_OWNER", "POS_MACHINE");
		path.setting("CASHIER_CHANGE", "WITHOUT_COUNT");
		path.setting("POS_MANAGEMENT_FOR_CASHIERS", "true");
		path.setting("POS_MANAGEMENT_BADGE", "true");
		PosMachine machine = new PosMachine();
		machine.setName("Caisse 1");
		machine.setIpAddress("127.0.0.1");
		context.getBean(PosMachineRepository.class).save(machine);
		for (String login : new String[] { SignInPath.CASHIER, SignInPath.RESPONSIBLE }) {
			UserAccount user = path.account(login);
			user.setBadgeCode(login.equals(SignInPath.CASHIER) ? "CAISSIER-01" : BADGE);
			user.setBadgeRevoked(false);
			path.users.save(user);
		}

		// the badge at the login page: a sign-in like the others
		MockHttpServletResponse badge = path.call("POST /login/badge", null, "{\"badgeCode\":\"CAISSIER-01\"}");
		assertEquals(200, badge.getStatus(), SignInPath.text(badge));
		String cashier = SecurityParams.HEADER_PREFIX + path.value(badge, "token");
		assertEquals(200, path.call("GET /general-setup", cashier).getStatus());

		// the codes of real printed badges: given on the Users page, saved, then found by every scan of the badge
		String admin = path.signIn(SignInPath.ADMIN, SignInPath.password(SignInPath.ADMIN));
		String cashierRow = "PUT /user-account/" + path.account(SignInPath.CASHIER).getId();
		String responsibleRow = "PUT /user-account/" + path.account(SignInPath.RESPONSIBLE).getId();
		for (String code : new String[] { "KTR7B3&m!wD5", "N8pE%XCkvLqz", "a47tYJ9H#K#U", "sLDD3f!B$y8R",
				"7", "\u00E9\u00E0&\u00E9'(-\u00E8_\u00E7", "Amira B\u00E9ji 12" }) { // 3.13.1: short, accents, spaces inside
			String given = "{\"badgeCode\":\"" + code + "\"}";
			ok(path.call(cashierRow, admin, given));
			assertEquals(code, path.account(SignInPath.CASHIER).getBadgeCode());
			ok(path.call("POST /login/badge", null, given));
			ok(path.call("POST /badge/scan", cashier, "{\"permission\":\"EMPTY_CART\",\"badgeCode\":\"" + code + "\"}"));
			ok(path.call("POST /badge/scan", cashier, "{\"permission\":\"EMPTY_CART\",\"badgeCode\":\" \u00A0" + code + " \"}"));
			MockHttpServletResponse taken = path.call(responsibleRow, admin, given);
			assertEquals(400, taken.getStatus());
			assertEquals("BADGE_CODE_TAKEN", path.value(taken, "code"));
			ok(path.call(cashierRow, admin, "{\"badgeCode\":\"CAISSIER-01\"}"));
			ok(path.call(responsibleRow, admin, given));
			ok(path.call("POST /pos-access", cashier, "{\"mode\":\"BADGE\",\"badgeCode\":\"" + code + "\"}"));
		}
		ok(path.call(responsibleRow, admin, "{\"badgeCode\":\"" + BADGE + "\"}"));

		// a visit by password and by badge: it answers with the visitor's rights, the till's sign-in goes on
		String[] ways = { "{\"mode\":\"PASSWORD\",\"username\":\"" + SignInPath.RESPONSIBLE + "\",\"password\":\""
				+ SignInPath.password(SignInPath.RESPONSIBLE) + "\"}", "{\"mode\":\"BADGE\",\"badgeCode\":\"" + BADGE + "\"}" };
		for (String way : ways) {
			MockHttpServletResponse open = path.call("POST /pos-access", cashier, way);
			assertEquals(200, open.getStatus(), SignInPath.text(open));
			String visit = SecurityParams.HEADER_PREFIX + path.value(open, "token");
			MockHttpServletResponse read = path.call("GET /general-setup", visit);
			assertEquals(200, read.getStatus());
			assertNull(read.getHeader(SecurityParams.RENEWED_HEADER), "a visit is never renewed");

			// its visitor switched off: the visit stops at the next action, the cashier's till does not
			UserAccount responsible = path.account(SignInPath.RESPONSIBLE);
			responsible.setActive(false);
			path.users.save(responsible);
			path.refused(path.call("GET /general-setup", visit), SignInRefusal.SIGN_IN_USER_OFF);
			assertEquals(200, path.call("GET /general-setup", cashier).getStatus());
			responsible = path.account(SignInPath.RESPONSIBLE);
			responsible.setActive(true);
			path.users.save(responsible);
			MockHttpServletResponse end = path.call("POST /pos-access/end", visit, "{}");
			assertEquals(true, end.getStatus() < 300, SignInPath.text(end));
		}
		assertEquals(200, path.call("GET /general-setup", admin).getStatus());

		// a cashier switched off: the till too, at the next action
		UserAccount off = path.account(SignInPath.CASHIER);
		off.setActive(false);
		path.users.save(off);
		path.refused(path.call("GET /general-setup", cashier), SignInRefusal.SIGN_IN_USER_OFF);
	}
}
