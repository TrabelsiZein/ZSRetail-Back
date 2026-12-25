package com.digithink.zsretail.store;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.mock.web.MockHttpServletResponse;

import com.digithink.zsretail.core.config.PosPageNumber;
import com.digithink.zsretail.core.eventlog.repository.EventLogEntryRepository;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.security.FactoryAccounts;
import com.digithink.zsretail.core.security.SecurityParams;
import com.digithink.zsretail.core.security.SignInPath;
import com.digithink.zsretail.core.support.WholeContext;
import com.digithink.zsretail.store.posmachine.model.PosMachine;
import com.digithink.zsretail.store.posmachine.repository.PosMachineRepository;

/**
 * 3.12.0, the factory accounts by the real path on a store: an empty database has the administrator alone, who chooses their
 * password then creates the others; a database of before keeps its three users, and the cashier sells without being stopped.
 */
class FactoryAccountsTest {

	@TempDir
	Path folder;

	private interface Check {
		void on(FactoryAccounts accounts, ConfigurableApplicationContext context) throws Exception;
	}

	private void store(Check check, String... more) {
		String[] lines = { "ownership.catalogue=LOCAL", "ownership.supply=LOCAL", "ownership.promotions=LOCAL",
				"ownership.loyalty=LOCAL", "storeorders.enabled=false", "sales.upstream=", "eventlog.enabled=true" };
		String[] all = Arrays.copyOf(lines, lines.length + more.length);
		System.arraycopy(more, 0, all, lines.length, more.length);
		WholeContext.of(StoreApplication.class, "store", "zen-store.properties", folder, context -> {
			try {
				FactoryAccounts accounts = new FactoryAccounts(context, false, folder);
				accounts.path.headers.put(PosPageNumber.HEADER, "99");
				check.on(accounts, context);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		}, all);
	}

	@Test
	@DisplayName("An empty database: only admin, a new password first, then a responsible and a cashier are created, and the cashier sells")
	void emptyDatabase() {
		store((accounts, context) -> {
			String admin = accounts.newInstallation();
			accounts.create(admin, "sami", "RESPONSIBLE");
			accounts.create(admin, "amel", "POS_USER");
			assertNotNull(accounts.path.signIn("sami", SignInPath.password("sami")));
			sells(accounts.path, context, accounts.path.signIn("amel", SignInPath.password("amel")));
			accounts.forgottenByAdmin("Own-Pass-1");
			List<String> journal = context.getBean(EventLogEntryRepository.class).findAll().stream()
					.filter(event -> event.getDetails() != null && event.getDetails().contains("signin.reset-admin"))
					.map(event -> event.getCode() + " " + event.getSubjectLabel() + " " + event.getUserLogin()).collect(Collectors.toList());
			assertEquals(Arrays.asList("PASSWORD_CHANGED admin null", "PASSWORD_CHANGED admin null"), journal);
		});
	}

	@Test
	@DisplayName("A database of before: admin and responsible choose their password, the cashier sells and is only shown; nobody is changed")
	void databaseOfBefore() {
		store((accounts, context) -> {
			SignInPath path = accounts.path;
			accounts.usersOfBefore();
			List<String> before = accounts.rows();
			path.setting("POS_MANAGEMENT_FOR_CASHIERS", "true");
			path.setting("POS_MANAGEMENT_BADGE", "true");
			PosMachine machine = new PosMachine();
			machine.setName("Caisse 1");
			machine.setIpAddress("127.0.0.1");
			context.getBean(PosMachineRepository.class).save(machine);

			String cashier = path.signIn("cashier", "cashier");
			assertNotNull(cashier, "several people may share it: never stopped");
			sells(path, context, cashier);
			path.setting("CASH_DRAWER_OWNER", "POS_MACHINE");
			path.setting("CASHIER_CHANGE", "WITHOUT_COUNT");

			// at the till: the responsible's badge is accepted, the password of the installation is not
			String byPassword = "{\"mode\":\"PASSWORD\",\"username\":\"responsible\",\"password\":\"%s\"}";
			MockHttpServletResponse visit = path.call("POST /pos-access", cashier, String.format(byPassword, "123.0"));
			assertEquals(403, visit.getStatus());
			assertEquals("PASSWORD_CHANGE_REQUIRED", path.value(visit, "code"));
			assertNull(path.value(visit, "token"));
			assertEquals(200, path.call("POST /pos-access", cashier, "{\"mode\":\"BADGE\",\"badgeCode\":\"RESP-0001\"}").getStatus());
			MockHttpServletResponse drawer = path.call("POST /cashier-session/drawer/take", cashier, String.format(byPassword, "123.0"));
			assertEquals("PASSWORD_CHANGE_REQUIRED", path.value(drawer, "code"), SignInPath.text(drawer));

			assertEquals(before, accounts.rows(), "nobody was changed");
			accounts.choosesFirst("responsible", "123.0", "Own-Pass-2");
			assertEquals(200, path.call("POST /pos-access", cashier, String.format(byPassword, "Own-Pass-2")).getStatus());
			String admin = accounts.choosesFirst("admin", "P@ssw0rd", "Own-Pass-1");
			assertEquals(200, path.call("GET /general-setup", cashier).getStatus(), "the cashier goes on");

			// shown to the administrator, until they give a new one
			assertEquals(Arrays.asList("cashier"), accounts.shown(admin));
			UserAccount row = path.account("cashier");
			assertEquals(400, path.call("PUT /user-account/" + row.getId(), admin, "{\"password\":\"Cashier@123\"}").getStatus());
			assertEquals(200, path.call("PUT /user-account/" + row.getId(), admin, "{\"password\":\"Caisse-77\"}").getStatus());
			assertEquals(Arrays.asList(), accounts.shown(admin));
			assertNull(path.signIn("cashier", "cashier"));
			assertNotNull(path.signIn("cashier", "Caisse-77"));
		});
	}

	@Test
	@DisplayName("signin.factory-passwords=true (a developer's machine): nobody is asked, nobody is shown")
	void keptOnADevelopersMachine() {
		store((accounts, context) -> {
			accounts.usersOfBefore();
			String admin = accounts.path.signIn("admin", "P@ssw0rd");
			assertNotNull(admin);
			assertNotNull(accounts.path.signIn("responsible", "123.0"));
			assertEquals(Arrays.asList(), accounts.shown(admin));
		}, "signin.factory-passwords=true");
	}

	private static void sells(SignInPath path, ConfigurableApplicationContext context, String token) {
		assertTrue(token.startsWith(SecurityParams.HEADER_PREFIX));
		path.setting("PASSENGER_CUSTOMER", "PASS");
		path.setting("DEFAULT_LOCATION", "MAG");
		Customer passenger = new Customer();
		passenger.setCustomerCode("PASS");
		passenger.setName("Passager");
		passenger.setPhone("0");
		context.getBean(CustomerRepository.class).save(passenger);
		Item item = new Item();
		item.setItemCode("A1");
		item.setName("Article");
		item.setUnitPrice(100.0);
		item.setDefaultVAT(19);
		item.setStockQuantity(new BigDecimal(5));
		long id = context.getBean(ItemRepository.class).save(item).getId();
		PaymentMethod cash = new PaymentMethod();
		cash.setCode("CASH");
		cash.setName("Espèces");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);
		long method = context.getBean(PaymentMethodRepository.class).save(cash).getId();

		MockHttpServletResponse open = path.call("POST /cashier-session/open", token, "{\"openingCash\":50}");
		assertEquals(200, open.getStatus(), SignInPath.text(open));
		MockHttpServletResponse sale = path.call("POST /sales-header/process-sale", token, ("{'subtotal':100,'taxAmount':19,"
				+ "'totalAmount':119,'paidAmount':119,'changeAmount':0,'lines':[{'itemId':" + id + ",'quantity':1,'unitPrice':100,"
				+ "'lineTotal':100,'vatPercent':19,'vatAmount':19,'unitPriceIncludingVat':119,'lineTotalIncludingVat':119}],"
				+ "'payments':[{'paymentMethodId':" + method + ",'amount':119}]}").replace('\'', '"'));
		assertEquals(200, sale.getStatus(), SignInPath.text(sale));
		assertFalse(path.value(sale, "salesNumber").isEmpty());
	}
}
