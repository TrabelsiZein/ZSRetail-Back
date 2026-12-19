package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.controller._BaseController;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.store.controller.SalesHeaderAPI;
import com.digithink.zsretail.store.pendingticket.PendingTickets;
import com.digithink.zsretail.store.pendingticket.PendingTicketsRefusal;

/**
 * 3.9.1: the switch PENDING_TICKETS_ENABLED through the real saves (SaleFixture) and their API: off, no ticket put on hold
 * nor saved again, those already on hold still paid or cancelled; on by default; never off with table management.
 */
class PendingTicketsTest {

	private final MockEnvironment environment = new MockEnvironment();
	private SaleFixture f;
	private Item a;
	private PendingTickets pendingTickets;
	private SalesHeaderAPI api;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 11.9);
		pendingTickets = new PendingTickets(proxy(GeneralSetupRepository.class, (m, args) -> {
			if (!"findByCode".equals(m)) {
				return UNHANDLED;
			}
			if (!f.settings.containsKey(args[0])) {
				return Optional.empty();
			}
			GeneralSetup row = new GeneralSetup();
			row.setValeur(f.settings.get(args[0]));
			return Optional.of(row);
		}), environment);
		set(f.sales, SalesHeaderService.class, "pendingTickets", pendingTickets);
		api = new SalesHeaderAPI();
		set(api, _BaseController.class, "service", f.sales);
		set(api, SalesHeaderAPI.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public UserAccount getCurrentUser() {
				return f.cashier;
			}
		});
	}

	private SalesHeader held() throws Exception {
		return f.sales.savePendingSale(f.request(line(a, "2")), f.cashier);
	}

	private void turnOff() {
		f.settings.put(AppConfigAPI.PENDING_TICKETS_ENABLED, "false");
	}

	@SuppressWarnings("unchecked")
	private static void refused(ResponseEntity<?> answer) {
		assertEquals(409, answer.getStatusCodeValue());
		Map<String, Object> body = (Map<String, Object>) answer.getBody();
		assertEquals("PENDING_TICKETS_OFF", body.get("code"));
		assertTrue(String.valueOf(body.get("error")).contains("turned off"), String.valueOf(body));
	}

	@Test
	@DisplayName("By default (no row) a ticket is put on hold and saved again, as before")
	void onByDefault() throws Exception {
		assertTrue(pendingTickets.on());
		SalesHeader ticket = held();
		f.sales.updatePendingSale(ticket.getId(), f.request(line(a, "1")), f.cashier);
		assertEquals(TransactionStatus.PENDING, ticket.getStatus());
	}

	@Test
	@DisplayName("Off: save-pending and update-pending refused 409 PENDING_TICKETS_OFF, nothing written")
	void refusedWhenOff() throws Exception {
		SalesHeader ticket = held();
		turnOff();
		int headers = f.headers.size();
		refused(api.savePendingSale(f.request(line(a, "1"))));
		refused(api.updatePendingSale(ticket.getId(), f.request(line(a, "1"))));
		assertEquals(headers, f.headers.size());
		assertEquals(0, new BigDecimal("2").compareTo(f.linesOf(ticket).get(0).getQuantity()), "its line unchanged");
	}

	@Test
	@DisplayName("Off: a ticket already on hold is still paid, with the lines of the till, or cancelled")
	void heldTicketsFinished() throws Exception {
		SalesHeader paid = held();
		SalesHeader cancelled = held();
		turnOff();
		f.sales.completePendingSale(paid.getId(), f.request(line(a, "1")), f.cashier);
		f.sales.cancelPendingSale(cancelled.getId(), f.cashier);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertEquals(TransactionStatus.CANCELLED, cancelled.getStatus());
	}

	@Test
	@DisplayName("Table management: the switch is not turned off, and one already off reads as on")
	void tableManagement() throws Exception {
		assertDoesNotThrow(() -> pendingTickets.check(AppConfigAPI.PENDING_TICKETS_ENABLED, "false"), "no tables");
		turnOff();
		assertFalse(pendingTickets.on());
		environment.setProperty("pos.table-management.enabled", "true");
		assertTrue(pendingTickets.on());
		assertEquals(TransactionStatus.PENDING, held().getStatus());
		PendingTicketsRefusal refusal = assertThrows(PendingTicketsRefusal.class,
				() -> pendingTickets.check(AppConfigAPI.PENDING_TICKETS_ENABLED, "false"));
		assertEquals("PENDING_TICKETS_NEEDED_BY_TABLES", refusal.getCode());
		assertDoesNotThrow(() -> pendingTickets.check(AppConfigAPI.PENDING_TICKETS_ENABLED, "true"));
		assertDoesNotThrow(() -> pendingTickets.check("OTHER", "false"));
	}
}
