package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;
import static com.digithink.zsretail.store.service.SaleFixture.line;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.support.InMemoryEventLog;
import com.digithink.zsretail.store.cashierchange.service.CashierChangeSetting;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.posmachine.service.CashDrawerSetting;

/**
 * 3.9.0, "passation de caisse" step 4b: a held ticket becomes the one of who pays it or cancels it while the change of
 * cashier is on, through the real save (SaleFixture); who put it on hold stays in the event. Off, it keeps its first user.
 */
class HeldTicketUserTest {

	private final InMemoryEventLog log = new InMemoryEventLog();
	private final UserAccount amira = user(1L, "amira", "Amira B");
	private final UserAccount sami = user(2L, "sami", "Sami T");
	private SaleFixture f;
	private Item a;

	@BeforeEach
	void setUp() {
		f = new SaleFixture();
		a = f.item("A", 11.9);
		GeneralSetupRepository setups = proxy(GeneralSetupRepository.class, (m, args) -> {
			if (!"findByCode".equals(m)) {
				return UNHANDLED;
			}
			GeneralSetup row = new GeneralSetup();
			row.setValeur(f.settings.get(args[0]));
			return Optional.of(row);
		});
		set(f.sales, SalesHeaderService.class, "cashierChangeSetting",
				new CashierChangeSetting(setups, new CashDrawerSetting(setups)));
		set(f.sales, SalesHeaderService.class, "tillEvents", new TillEvents(log.eventLog()));
		f.settings.put(AppConfigAPI.CASH_DRAWER_OWNER, "POS_MACHINE");
		f.settings.put(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
	}

	private static UserAccount user(Long id, String login, String name) {
		UserAccount user = new UserAccount();
		user.setId(id);
		user.setUsername(login);
		user.setFullName(name);
		return user;
	}

	private SalesHeader held() throws Exception {
		return f.sales.savePendingSale(f.request(line(a, "2")), amira);
	}

	@Test
	@DisplayName("Paid by the next cashier: the ticket is theirs, the event says who had put it on hold")
	void paid() throws Exception {
		SalesHeader ticket = held();
		f.sales.updatePendingSale(ticket.getId(), f.request(line(a, "1")), sami);
		assertSame(amira, ticket.getCreatedByUser(), "saved again on hold: not paid, still hers");
		SalesHeader paid = f.sales.completePendingSale(ticket.getId(), f.request(line(a, "1")), sami);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertSame(sami, paid.getCreatedByUser());
		String text = log.only("SALE_VALIDATED").getDetails();
		assertEquals(true, text.contains("(repris d'un ticket en attente, mis en attente par Amira B)"), text);
	}

	@Test
	@DisplayName("Cancelled by the next cashier: theirs too, the event says who had put it on hold")
	void cancelled() throws Exception {
		SalesHeader ticket = held();
		f.sales.cancelPendingSale(ticket.getId(), sami);
		assertEquals(TransactionStatus.CANCELLED, ticket.getStatus());
		assertSame(sami, ticket.getCreatedByUser());
		String text = log.only("PENDING_DELETED").getDetails();
		assertEquals(true, text.endsWith("Il avait été mis en attente par Amira B."), text);
	}

	@Test
	@DisplayName("Paid by who put it on hold: nothing more is said")
	void sameUser() throws Exception {
		SalesHeader ticket = held();
		assertSame(amira, f.sales.completePendingSale(ticket.getId(), f.request(line(a, "2")), amira).getCreatedByUser());
		assertFalse(log.only("SALE_VALIDATED").getDetails().contains("mis en attente par"));
	}

	@Test
	@DisplayName("The setting off, or the drawer the cashier's: the ticket keeps its first user, the events of before")
	void off() throws Exception {
		for (String[] row : new String[][] { { AppConfigAPI.CASHIER_CHANGE, "OFF" },
				{ AppConfigAPI.CASH_DRAWER_OWNER, "CASHIER" } }) {
			f.settings.put(row[0], row[1]);
			SalesHeader paid = held();
			SalesHeader cancelled = held();
			f.sales.completePendingSale(paid.getId(), f.request(line(a, "2")), sami);
			f.sales.cancelPendingSale(cancelled.getId(), sami);
			assertSame(amira, paid.getCreatedByUser(), row[0]);
			assertSame(amira, cancelled.getCreatedByUser(), row[0]);
			f.settings.put(AppConfigAPI.CASHIER_CHANGE, "WITHOUT_COUNT");
		}
		assertFalse(log.rows.stream().anyMatch(event -> event.getDetails().contains("mis en attente par")));
	}
}
