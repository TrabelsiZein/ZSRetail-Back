package com.digithink.zsretail.store.cashierchange;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.store.cashierchange.dto.SessionCashiersDTO;
import com.digithink.zsretail.store.cashierchange.model.CashierChangeType;
import com.digithink.zsretail.store.cashierchange.service.SessionCashiers;
import com.digithink.zsretail.store.dto.SessionDashboardDTO;
import com.digithink.zsretail.store.support.InMemoryCashierChanges;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.9.0, "passation de caisse" step 5: which sessions are shared, who did what in them, and nothing at all for the others.
 */
class SessionCashiersTest {

	private final InMemoryCashierChanges changes = new InMemoryCashierChanges();
	private final UserAccount karim = user(1L, "Karim");
	private final UserAccount amira = user(2L, "Amira");
	private final UserAccount sami = user(3L, "Sami");
	private final CashierSession session = session(7L);
	private final List<SalesHeader> sales = new ArrayList<>();
	private final List<ReturnHeader> returns = new ArrayList<>();

	private static UserAccount user(Long id, String name) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(name.toLowerCase());
		user.setFullName(name);
		return user;
	}

	private static CashierSession session(Long id) {
		CashierSession session = new CashierSession();
		session.setId(id);
		session.setSessionNumber("S" + id);
		return session;
	}

	private void sale(UserAccount user, double total) {
		SalesHeader sale = new SalesHeader();
		sale.setCreatedByUser(user);
		sale.setTotalAmount(total);
		sales.add(sale);
	}

	private void ret(UserAccount user, double total) {
		ReturnHeader ret = new ReturnHeader();
		ret.setCreatedByUser(user);
		ret.setTotalReturnAmount(total);
		returns.add(ret);
	}

	private InMemoryCashierChanges openedAndTaken() {
		return changes.add(session, CashierChangeType.OPEN, null, null, karim).add(session, CashierChangeType.TAKE, null,
				amira, amira);
	}

	@Test
	@DisplayName("Not shared, so nothing to show: no line (the setting off), one cashier, a cashier who leaves and takes back")
	void notShared() {
		assertNull(changes.cashiers.details(session, sales, returns, null, null), "the setting off: no line");
		openedAndTaken();
		assertNull(changes.cashiers.details(session, sales, returns, null, null), "one cashier");
		changes.add(session, CashierChangeType.LEAVE, amira, null, amira).add(session, CashierChangeType.TAKE, null, amira,
				amira);
		SessionCashiers.Holders holders = changes.cashiers.of(7L);
		assertFalse(holders.isShared());
		assertEquals(0, holders.getPassations(), "back to the same cashier is no passation");
		assertNull(changes.cashiers.figures(session, sales, returns));

		SessionDashboardDTO line = new SessionDashboardDTO();
		line.setCashierId(2L);
		SessionDashboardDTO before = new SessionDashboardDTO();
		before.setCashierId(2L);
		SessionCashiers.fill(line, holders);
		SessionCashiers.fill(line, null);
		assertEquals(before, line);
	}

	@Test
	@DisplayName("Shared: the cashiers in their order, the passations (a direct change, a change after a drawer left), each"
			+ " cashier's tickets, returns and amounts; a document without a user counts for the session's cashier")
	void shared() {
		openedAndTaken().add(session, CashierChangeType.CHANGE, amira, sami, sami)
				.add(session, CashierChangeType.LEAVE, sami, null, sami)
				.add(session, CashierChangeType.TAKE, null, amira, amira);
		changes.add(session(8L), CashierChangeType.TAKE, null, karim, karim); // another session
		session.setCashier(amira);
		sale(amira, 10.1);
		sale(sami, 20.2);
		sale(amira, 0.1);
		sale(null, 5.0);
		ret(sami, 4.0);

		SessionCashiersDTO result = changes.cashiers.details(session, sales, returns, null, null);
		assertEquals(2, result.getPassations());
		assertEquals(Arrays.asList("Amira", "Sami"),
				result.getCashiers().stream().map(SessionCashiersDTO.Figures::getName).collect(Collectors.toList()));
		SessionCashiersDTO.Figures first = result.getCashiers().get(0);
		assertEquals(3, first.getTicketsCount());
		assertEquals(15.2, first.getSalesAmount(), "to the millime");
		assertEquals(0, first.getReturnsCount());
		SessionCashiersDTO.Figures second = result.getCashiers().get(1);
		assertEquals(1, second.getTicketsCount());
		assertEquals(20.2, second.getSalesAmount());
		assertEquals(1, second.getReturnsCount());
		assertEquals(4.0, second.getReturnsAmount());

		assertEquals(Arrays.asList("OPEN null>null Karim", "TAKE null>Amira Amira", "CHANGE Amira>Sami Sami",
				"LEAVE Sami>null Sami", "TAKE null>Amira Amira"),
				result.getChanges().stream()
						.map(c -> c.getType() + " " + c.getFromName() + ">" + c.getToName() + " " + c.getRecordedByName())
						.collect(Collectors.toList()));
		assertNull(changes.cashiers.figures(session, sales, returns).getChanges(), "a ticket does not list them");
	}

	@Test
	@DisplayName("A cashier who took the drawer and sold nothing is there with zeros; a seller who never held it too")
	void everybody() {
		openedAndTaken().add(session, CashierChangeType.CHANGE, amira, sami, sami);
		sale(karim, 3.0);
		List<SessionCashiersDTO.Figures> all = changes.cashiers.figures(session, sales, returns).getCashiers();
		assertEquals(3, all.size());
		assertEquals(0, all.get(1).getTicketsCount());
		assertEquals(0.0, all.get(1).getSalesAmount());
		assertEquals("Karim", all.get(2).getName(), "the amounts still add up to the session's");
	}

	@Test
	@DisplayName("The Sessions list's line: the names of a shared session, the last cashier of a drawer nobody holds")
	void line() {
		openedAndTaken().add(session, CashierChangeType.CHANGE, amira, sami, sami);
		SessionDashboardDTO held = new SessionDashboardDTO();
		held.setCashierId(3L);
		SessionCashiers.fill(held, changes.cashiers.of(Collections.singletonList(7L)).get(7L));
		assertEquals(Arrays.asList("Amira", "Sami"), held.getCashierNames());
		assertNull(held.getLastCashierName(), "the cashier is there");

		changes.add(session, CashierChangeType.LEAVE, sami, null, sami);
		SessionDashboardDTO left = new SessionDashboardDTO();
		SessionCashiers.fill(left, changes.cashiers.of(7L));
		assertEquals("Sami", left.getLastCashierName());
		JsonNode plain = new ObjectMapper().findAndRegisterModules().valueToTree(new SessionDashboardDTO());
		assertFalse(plain.has("cashierNames"), "absent, not null");
		assertFalse(plain.has("lastCashierName"));
	}

	@Test
	@DisplayName("Amounts taken off: the counts stay")
	void hidden() {
		openedAndTaken().add(session, CashierChangeType.CHANGE, amira, sami, sami);
		sale(sami, 20.0);
		SessionCashiersDTO hidden = changes.cashiers.figures(session, sales, returns).hideAmounts();
		assertTrue(hidden.getCashiers().stream().allMatch(c -> c.getSalesAmount() == null && c.getReturnsAmount() == null));
		assertEquals(1, hidden.getCashiers().get(1).getTicketsCount());
	}
}
