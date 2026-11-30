package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.6.0, pos.customer-selection.enabled (docs/modules/customers.md). Off (no line, the default): every ticket of the
 * till ends with the default customer (General setup PASSENGER_CUSTOMER), and a save that ends with another one is
 * refused (IllegalStateException, 409 {error}) before anything is written: the sale, the held ticket saved and updated,
 * its payment, the split payment. A ticket held with a customer before the switch takes the default one when the till
 * sends it. On: the cashier's customer, as before. The default customer missing (no row, blank, unknown code) is a clear
 * refusal, no longer a NoSuchElementException. Runs the real SalesHeaderService over in-memory stubs.
 */
class CustomerSelectionSaleTest {

	private static final long DEFAULT_ID = 1L;
	private static final long CUSTOMER_ID = 5L;
	private static final long CASH_METHOD_ID = 1L;

	private SalesHeaderService sales;
	private final UserAccount cashier = new UserAccount();
	private final CashierSession session = new CashierSession();
	private final Customer passenger = new Customer();
	private final Customer customer = new Customer();
	private final Map<Long, Item> items = new HashMap<>();
	private final PaymentMethod cash = new PaymentMethod();

	private final Map<String, String> settings = new HashMap<>();
	private final Map<Long, SalesHeader> headers = new HashMap<>();
	private final List<SalesLine> savedLines = new ArrayList<>();
	private final List<String> stockOut = new ArrayList<>();
	private long nextId;

	private Item soup;
	private Item wine;

	@BeforeEach
	void setUp() throws Exception {
		nextId = 1000;
		settings.put("ENABLE_TAX_STAMP", "false");
		settings.put("DEFAULT_LOCATION", "LOC001");
		settings.put("PASSENGER_CUSTOMER", "PASSAGER");

		cashier.setUsername("cashier");
		session.setId(7L);
		passenger.setId(DEFAULT_ID);
		passenger.setCustomerCode("PASSAGER");
		passenger.setName("Client passager");
		customer.setId(CUSTOMER_ID);
		customer.setCustomerCode("C0005");
		customer.setName("Client 5");
		soup = item(10L);
		wine = item(12L);
		cash.setId(CASH_METHOD_ID);
		cash.setName("Cash");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);

		sales = new SalesHeaderService();
		selection(null); // the store type file: false
		inject(sales, SalesHeaderService.class, "tillRightsGuard", InMemoryTillRights.allowAll());
		inject(sales, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "cashier";
			}
		});
		inject(sales, SalesHeaderService.class, "generalSetupRepository", proxy(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) return UNHANDLED;
			if (!settings.containsKey(a[0])) return Optional.empty();
			GeneralSetup setup = new GeneralSetup();
			setup.setCode((String) a[0]);
			setup.setValeur(settings.get(a[0]));
			return Optional.of(setup);
		}));
		inject(sales, SalesHeaderService.class, "salesHeaderRepository", proxy(SalesHeaderRepository.class, (m, a) -> {
			switch (m) {
				case "save": {
					SalesHeader h = (SalesHeader) a[0];
					if (h.getId() == null) h.setId(nextId++);
					headers.put(h.getId(), h);
					return h;
				}
				case "findById": return Optional.ofNullable(headers.get(a[0]));
				case "countBySalesDateGreaterThanEqual": return 0L;
				default: return UNHANDLED;
			}
		}));
		inject(sales, SalesHeaderService.class, "salesLineRepository", proxy(SalesLineRepository.class, (m, a) -> {
			switch (m) {
				case "deleteBySalesHeader": savedLines.removeIf(l -> l.getSalesHeader() == a[0]); return null;
				case "findBySalesHeader": return linesOf((SalesHeader) a[0]);
				case "delete": savedLines.removeIf(l -> l == a[0]); return null;
				default: return UNHANDLED;
			}
		}));
		inject(sales, SalesHeaderService.class, "itemRepository", proxy(ItemRepository.class, (m, a) ->
				"findById".equals(m) ? Optional.ofNullable(items.get(a[0])) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "promotionRepository", proxy(PromotionRepository.class, (m, a) ->
				"findById".equals(m) ? Optional.empty() : UNHANDLED));
		inject(sales, SalesHeaderService.class, "customerRepository", proxy(CustomerRepository.class, (m, a) -> {
			switch (m) {
				case "findById":
					return DEFAULT_ID == (Long) a[0] ? Optional.of(passenger)
							: CUSTOMER_ID == (Long) a[0] ? Optional.of(customer) : Optional.empty();
				case "findByCustomerCode":
					return "PASSAGER".equals(a[0]) ? Optional.of(passenger)
							: "C0005".equals(a[0]) ? Optional.of(customer) : Optional.empty();
				default: return UNHANDLED;
			}
		}));
		inject(sales, SalesHeaderService.class, "paymentMethodRepository", proxy(PaymentMethodRepository.class, (m, a) ->
				"findById".equals(m) ? (CASH_METHOD_ID == (Long) a[0] ? Optional.of(cash) : Optional.empty()) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "cashierSessionRepository", proxy(CashierSessionRepository.class, (m, a) ->
				"findByCashierAndStatus".equals(m) ? Optional.of(session) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "salesLineService", new SalesLineService() {
			@Override
			public SalesLine save(SalesLine line) {
				if (line.getId() == null) line.setId(nextId++);
				if (savedLines.stream().noneMatch(l -> l == line)) savedLines.add(line);
				return line;
			}
		});
		inject(sales, SalesHeaderService.class, "paymentService", new PaymentService() {
			@Override
			public Payment save(Payment payment) {
				if (payment.getId() == null) payment.setId(nextId++);
				return payment;
			}
		});
		inject(sales, SalesHeaderService.class, "stockService", new StockService() {
			@Override
			public void decrementForSale(Long itemId, BigDecimal quantity) {
				stockOut.add(itemId + " " + quantity.toPlainString());
			}
		});
		inject(sales, SalesHeaderService.class, "stockMovementService", new StockMovementService() {
			@Override
			public void recordSale(Long itemId, BigDecimal quantity, Double unitPriceHt, Integer vatPercent, Double unitPriceTtc,
					Long salesHeaderId, CashierSession cashierSession) {
				// not under test here
			}
		});
		inject(sales, SalesHeaderService.class, "pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item i, Customer c, BigDecimal quantity, String responsibilityCenter) {
				PricingResult r = new PricingResult();
				r.setUnitPrice(i.getUnitPrice());
				r.setPriceIncludesVat(true);
				r.setSource("BASE_PRICE");
				return r;
			}
		});
		inject(sales, SalesHeaderService.class, "sessionExportService",
				new SessionExportService(null, null, null, null, null, null, null, null, null, null) {
					@Override
					public void createPaymentHeadersAndLinesAsync(List<Payment> payments, SalesHeader salesHeader) {
						// not under test here
					}
				});
	}

	// ─── Off (the default) ───────────────────────────────────────────

	@Test
	@DisplayName("Off: a sale names the default customer, or none: it is the default customer's")
	void offSaleIsTheDefaultCustomers() throws Exception {
		assertSame(passenger, sales.processCompleteSale(request(DEFAULT_ID, soup), cashier).getCustomer());
		assertSame(passenger, sales.processCompleteSale(request(null, soup), cashier).getCustomer());
		assertSame(passenger, sales.savePendingSale(request(null, soup), cashier).getCustomer());
	}

	@Test
	@DisplayName("Off: a sale or a held ticket naming another customer is refused, nothing written")
	void offOtherCustomerRefused() {
		assertRefused(() -> sales.processCompleteSale(request(CUSTOMER_ID, soup), cashier));
		assertRefused(() -> sales.savePendingSale(request(CUSTOMER_ID, soup), cashier));
		assertRefused(() -> sales.processCompleteSale(request(99L, soup), cashier)); // unknown: not the default either
		assertTrue(headers.isEmpty(), "no ticket");
		assertTrue(savedLines.isEmpty(), "no line");
		assertTrue(stockOut.isEmpty(), "no stock out");
	}

	@Test
	@DisplayName("Off: a ticket held with a customer before the switch takes the default one the till sends (update, payment)")
	void offHeldTicketTakesTheDefault() throws Exception {
		SalesHeader held = heldWithCustomer();
		sales.updatePendingSale(held.getId(), request(DEFAULT_ID, soup, wine), cashier);
		assertSame(passenger, held.getCustomer(), "updated");

		SalesHeader other = heldWithCustomer();
		SalesHeader paid = sales.completePendingSale(other.getId(), request(DEFAULT_ID, soup), cashier);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertSame(passenger, paid.getCustomer(), "paid");
	}

	@Test
	@DisplayName("Off: a held ticket that keeps or names another customer is refused, the ticket unchanged")
	void offHeldTicketWithAnotherCustomerRefused() throws Exception {
		SalesHeader held = heldWithCustomer();
		int lines = linesOf(held).size();
		assertRefused(() -> sales.updatePendingSale(held.getId(), request(CUSTOMER_ID, soup), cashier));
		assertRefused(() -> sales.updatePendingSale(held.getId(), request(null, soup), cashier)); // it holds C0005
		assertRefused(() -> sales.completePendingSale(held.getId(), request(null, soup), cashier));
		assertRefused(() -> sales.completePendingSale(held.getId(), request(CUSTOMER_ID, soup), cashier));
		assertEquals(TransactionStatus.PENDING, held.getStatus());
		assertSame(customer, held.getCustomer());
		assertEquals(lines, linesOf(held).size(), "its lines kept");
		assertTrue(stockOut.isEmpty());
	}

	@Test
	@DisplayName("Off: the part of a table paid apart is the default customer's; another customer is refused, nothing moved")
	void offSplit() throws Exception {
		SalesHeader table = heldWithCustomer();
		assertRefused(() -> sales.splitAndPay(table.getId(), split(table, null, soup), cashier)); // the table's C0005
		assertRefused(() -> sales.splitAndPay(table.getId(), split(table, CUSTOMER_ID, soup), cashier));
		assertTrue(stockOut.isEmpty());

		SalesHeader paid = sales.splitAndPay(table.getId(), split(table, DEFAULT_ID, soup), cashier);
		assertSame(passenger, paid.getCustomer());
	}

	// ─── On ──────────────────────────────────────────────────────────

	@Test
	@DisplayName("On: the cashier's customer, as before (sale, held ticket, its payment, the split)")
	void onCashiersCustomer() throws Exception {
		selection("true");
		assertSame(customer, sales.processCompleteSale(request(CUSTOMER_ID, soup), cashier).getCustomer());
		assertSame(passenger, sales.processCompleteSale(request(null, soup), cashier).getCustomer());
		SalesHeader held = sales.savePendingSale(request(CUSTOMER_ID, soup, wine), cashier);
		assertSame(customer, held.getCustomer());
		assertSame(customer, sales.splitAndPay(held.getId(), split(held, null, soup), cashier).getCustomer());
		assertSame(customer, sales.completePendingSale(held.getId(), request(null, wine), cashier).getCustomer());
	}

	// ─── The default customer ────────────────────────────────────────

	@Test
	@DisplayName("PASSENGER_CUSTOMER missing, blank or unknown: a clear refusal (409), on and off")
	void defaultCustomerMissing() throws Exception {
		for (String on : new String[] { null, "true" }) {
			selection(on);
			settings.remove("PASSENGER_CUSTOMER");
			IllegalStateException e = assertThrows(IllegalStateException.class,
					() -> sales.processCompleteSale(request(null, soup), cashier));
			assertTrue(e.getMessage().contains("PASSENGER_CUSTOMER") && e.getMessage().contains("n'existe pas"),
					e.getMessage());
			settings.put("PASSENGER_CUSTOMER", " ");
			e = assertThrows(IllegalStateException.class, () -> sales.savePendingSale(request(null, soup), cashier));
			assertTrue(e.getMessage().contains("est vide"), e.getMessage());
			settings.put("PASSENGER_CUSTOMER", "NOPE");
			e = assertThrows(IllegalStateException.class, () -> sales.processCompleteSale(request(null, soup), cashier));
			assertTrue(e.getMessage().contains("'NOPE'"), e.getMessage());
			settings.put("PASSENGER_CUSTOMER", "PASSAGER");
		}
		assertTrue(headers.isEmpty());
	}

	// ─── Fixtures ────────────────────────────────────────────────────

	/** pos.customer-selection.enabled: null, no line. */
	private void selection(String value) throws Exception {
		MockEnvironment env = new MockEnvironment();
		if (value != null) {
			env.setProperty("pos.customer-selection.enabled", value);
		}
		ApplicationModeService mode = TestModes.of(env);
		inject(sales, SalesHeaderService.class, "applicationModeService", mode);
	}

	/** A ticket held with the customer C0005, the selection on (before the switch), then the selection off again. */
	private SalesHeader heldWithCustomer() throws Exception {
		selection("true");
		SalesHeader held = sales.savePendingSale(request(CUSTOMER_ID, soup, wine), cashier);
		selection(null);
		assertSame(customer, held.getCustomer());
		return held;
	}

	private static void assertRefused(org.junit.jupiter.api.function.Executable save) {
		IllegalStateException e = assertThrows(IllegalStateException.class, save);
		assertEquals(SalesHeaderService.CUSTOMER_SELECTION_OFF, e.getMessage());
	}

	private Item item(long id) {
		Item i = new Item();
		i.setId(id);
		i.setItemCode("ART-" + id);
		i.setName("Article " + id);
		i.setDefaultVAT(0);
		i.setUnitPrice(10.0);
		items.put(id, i);
		return i;
	}

	private SplitBillRequestDTO split(SalesHeader table, Long customerId, Item... paidItems) {
		List<Long> ids = new ArrayList<>();
		for (Item i : paidItems) {
			ids.add(linesOf(table).stream().filter(l -> l.getItem() == i).findFirst()
					.orElseThrow(() -> new AssertionError("no line of " + i.getItemCode())).getId());
		}
		double total = 10.0 * paidItems.length;
		SplitBillRequestDTO split = new SplitBillRequestDTO();
		split.setSelectedLineIds(ids);
		split.setCustomerId(customerId);
		split.setSubtotal(total);
		split.setTaxAmount(0.0);
		split.setTotalAmount(total);
		split.setPaidAmount(total);
		split.setChangeAmount(0.0);
		SplitBillRequestDTO.PaymentDTO payment = new SplitBillRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(CASH_METHOD_ID);
		payment.setAmount(total);
		split.setPayments(new ArrayList<>(Collections.singletonList(payment)));
		return split;
	}

	/** What the till sends: one line of 10 DT per item, VAT 0, for the customer given (null: none). */
	private ProcessSaleRequestDTO request(Long customerId, Item... lineItems) {
		List<ProcessSaleRequestDTO.SaleLineDTO> lines = new ArrayList<>();
		for (Item i : lineItems) {
			ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
			line.setItemId(i.getId());
			line.setQuantity(BigDecimal.ONE);
			line.setUnitPrice(10.0);
			line.setLineTotal(10.0);
			line.setVatPercent(0);
			line.setVatAmount(0.0);
			line.setUnitPriceIncludingVat(10.0);
			line.setLineTotalIncludingVat(10.0);
			lines.add(line);
		}
		double total = 10.0 * lineItems.length;
		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(CASH_METHOD_ID);
		payment.setAmount(total);

		ProcessSaleRequestDTO r = new ProcessSaleRequestDTO();
		r.setSubtotal(total);
		r.setTaxAmount(0.0);
		r.setTotalAmount(total);
		r.setPaidAmount(total);
		r.setChangeAmount(0.0);
		r.setCustomerId(customerId);
		r.setLines(lines);
		r.setPayments(new ArrayList<>(Collections.singletonList(payment)));
		return r;
	}

	private List<SalesLine> linesOf(SalesHeader header) {
		return savedLines.stream().filter(l -> l.getSalesHeader() == header).collect(Collectors.toList());
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
