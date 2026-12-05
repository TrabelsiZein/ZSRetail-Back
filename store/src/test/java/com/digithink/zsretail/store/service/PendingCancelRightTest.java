package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.util.Arrays;
import java.util.HashSet;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.GrantedBy;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.exception.TillRightRequiredException.Reason;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.6.0 (screen tests of 2026-12-04): cancelling a pending ticket needs the till right EMPTY_CART, on the server. The
 * real SalesHeaderService (SaleFixture) with the real TillRightsGuard, TillGrantService and BadgeService
 * (InMemoryTillRights): a cashier without the right is refused 403 and the ticket stays pending; the role's right
 * passes (a ROLE row); the grant of a badge scan asked for the request passes once (a BADGE row, the grant used).
 */
class PendingCancelRightTest {

	private static final BadgePermission EMPTY_CART = BadgePermission.EMPTY_CART;

	private SaleFixture f;
	private InMemoryTillRights rights;
	private Item item;
	private final UserAccount responsible = user("responsible", EMPTY_CART);

	@BeforeEach
	void setUp() throws Exception {
		f = new SaleFixture();
		rights = new InMemoryTillRights();
		Field guard = SalesHeaderService.class.getDeclaredField("tillRightsGuard");
		guard.setAccessible(true);
		guard.set(f.sales, rights.guard);
		item = f.item("A", 11.9);
		role(f.cashier); // the fixture's cashier: a role without the right
	}

	private static UserAccount user(String login, BadgePermission... held) {
		UserAccount user = new UserAccount();
		user.setUsername(login);
		user.setId((long) login.hashCode());
		role(user, held);
		return user;
	}

	private static void role(UserAccount user, BadgePermission... held) {
		AppRole role = new AppRole("R-" + user.getUsername(), user.getUsername(), false);
		role.setPermissions(new HashSet<>(Arrays.asList("read:cashier-interface")));
		for (BadgePermission action : held) {
			role.getPermissions().add(action.key());
		}
		user.setAppRole(role);
	}

	private SalesHeader held() throws Exception {
		return f.sales.savePendingSale(f.request(SaleFixture.line(item, "2")), f.cashier);
	}

	@Test
	@DisplayName("A cashier whose role lacks EMPTY_CART, no grant: 403 TILL_RIGHT_REQUIRED EMPTY_CART NO_GRANT, the ticket stays pending, nothing logged")
	void refusedWithoutTheRight() throws Exception {
		SalesHeader ticket = held();
		TillRightRequiredException refused = assertThrows(TillRightRequiredException.class,
				() -> f.sales.cancelPendingSale(ticket.getId(), f.cashier, null));
		assertEquals(EMPTY_CART, refused.getAction());
		assertEquals(Reason.NO_GRANT, refused.getReason());
		assertEquals(403, refused.response().getStatusCodeValue());
		assertEquals(TransactionStatus.PENDING, ticket.getStatus());
		assertTrue(rights.log.isEmpty());

		// the old call without a grant is checked the same way
		assertThrows(TillRightRequiredException.class, () -> f.sales.cancelPendingSale(ticket.getId(), f.cashier));
		assertEquals(TransactionStatus.PENDING, ticket.getStatus());
	}

	@Test
	@DisplayName("The role holds EMPTY_CART: cancelled, one ROLE row of EMPTY_CART in the session")
	void roleRightPasses() throws Exception {
		role(f.cashier, EMPTY_CART);
		SalesHeader ticket = held();
		f.sales.cancelPendingSale(ticket.getId(), f.cashier, null);
		assertEquals(TransactionStatus.CANCELLED, ticket.getStatus());
		assertEquals(1, rights.log.size());
		assertEquals(GrantedBy.ROLE, rights.log.get(0).getGrantedBy());
		assertEquals(EMPTY_CART, rights.log.get(0).getFunctionality());
		assertEquals(Long.valueOf(7L), rights.log.get(0).getSessionId());
	}

	@Test
	@DisplayName("A badge's grant asked for the request: cancelled, one BADGE row naming the badge's owner, the grant used once for \"PENDING CANCEL <number>\"")
	void badgeGrantPassesOnce() throws Exception {
		SalesHeader ticket = held();
		SalesHeader other = held();
		String token = rights.grantForRequest(EMPTY_CART, 7L, f.cashier, responsible);
		assertNotNull(token);

		f.sales.cancelPendingSale(ticket.getId(), f.cashier, token);
		assertEquals(TransactionStatus.CANCELLED, ticket.getStatus());
		assertEquals(1, rights.log.size());
		assertEquals(GrantedBy.BADGE, rights.log.get(0).getGrantedBy());
		assertEquals(EMPTY_CART, rights.log.get(0).getFunctionality());
		assertEquals(responsible, rights.log.get(0).getScannedUser());
		assertEquals("PENDING CANCEL " + ticket.getSalesNumber(), rights.last().getConsumedByRef());

		// one grant, one ticket
		TillRightRequiredException used = assertThrows(TillRightRequiredException.class,
				() -> f.sales.cancelPendingSale(other.getId(), f.cashier, token));
		assertEquals(Reason.GRANT_USED, used.getReason());
		assertEquals(TransactionStatus.PENDING, other.getStatus());
	}

	@Test
	@DisplayName("Grants that do not count: of another action, of another session, unknown; the ticket stays pending")
	void otherGrantsRefused() throws Exception {
		SalesHeader ticket = held();
		UserAccount chief = user("chief", EMPTY_CART, BadgePermission.MAKE_RETURN);
		String returnGrant = rights.grant(BadgePermission.MAKE_RETURN, 7L, f.cashier, chief);
		String otherSession = rights.grantForRequest(EMPTY_CART, 8L, f.cashier, chief);
		assertEquals(Reason.GRANT_OTHER_ACTION, assertThrows(TillRightRequiredException.class,
				() -> f.sales.cancelPendingSale(ticket.getId(), f.cashier, returnGrant)).getReason());
		assertEquals(Reason.GRANT_OTHER_SESSION, assertThrows(TillRightRequiredException.class,
				() -> f.sales.cancelPendingSale(ticket.getId(), f.cashier, otherSession)).getReason());
		assertEquals(Reason.GRANT_UNKNOWN, assertThrows(TillRightRequiredException.class,
				() -> f.sales.cancelPendingSale(ticket.getId(), f.cashier, "made-up")).getReason());
		assertEquals(TransactionStatus.PENDING, ticket.getStatus());
		assertTrue(rights.log.isEmpty());
	}

	@Test
	@DisplayName("The grant of a scan for EMPTY_CART: none for a plain scan (the cart is the browser's), one when asked for a request with an open session; no other unchecked action gets one")
	void grantOnlyWhenAskedForARequest() {
		assertNull(rights.grant(EMPTY_CART, 7L, f.cashier, responsible), "a plain scan: emptying the cart");
		assertNull(rights.grantForRequest(EMPTY_CART, null, f.cashier, responsible), "no open session");
		assertNull(rights.grantForRequest(BadgePermission.REMOVE_LINE, 7L, f.cashier, responsible));
		assertNull(rights.grantForRequest(BadgePermission.CONSULT_CUSTOMER_LIST, 7L, f.cashier, responsible));
		assertNotNull(rights.grantForRequest(EMPTY_CART, 7L, f.cashier, responsible));
		assertNotNull(rights.grantForRequest(BadgePermission.MAKE_RETURN, 7L, f.cashier, responsible), "checked anyway");

		assertTrue(TillGrantService.grantedForRequest(EMPTY_CART, 7L, true));
		assertTrue(!TillGrantService.grantedForRequest(EMPTY_CART, 7L, false));
		assertTrue(!TillGrantService.grantedForRequest(EMPTY_CART, null, true));
		assertTrue(!TillGrantService.grantedForRequest(BadgePermission.REMOVE_LINE, 7L, true));
	}
}
