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
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.TestModes;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.seller.SellerRefusal;
import com.digithink.zsretail.store.seller.model.Seller;
import com.digithink.zsretail.store.seller.repository.SellerRepository;
import com.digithink.zsretail.store.seller.service.SellerLines;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.7.0, sellers B4 (docs/modules/sellers.md): the seller of each ticket line at every save (the sale, the held ticket saved,
 * changed and paid, the split payment), its free line, the unknown id, SELLER_MODE MANDATORY at payment (never at a hold,
 * never for the tax stamp line), the module off. Runs the real SalesHeaderService over in-memory stubs
 * (CustomerSelectionSaleTest's bed, the customer selection on).
 */
class SellerSaleTest {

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
		selection("true"); // the cashier picks the customer: not under test here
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

	// ─── 3.7.0, sellers B4 ───────────────────────────────────────────

	private static final long SAMI = 3L;
	private static final long AMEL_INACTIVE = 4L;

	/** The module on (a SellerLines bean) with SELLER_MODE as given (null: no row, OPTIONAL). */
	private void sellers(String mode) throws Exception {
		ItemRepository itemRepository = proxy(ItemRepository.class, (m, a) ->
				"findById".equals(m) ? Optional.ofNullable(items.get(a[0])) : UNHANDLED);
		SellerRepository repository = proxy(SellerRepository.class, (m, a) -> {
			if (!"findByIdIn".equals(m)) return UNHANDLED;
			List<Seller> found = new ArrayList<>();
			for (Object id : (java.util.Collection<?>) a[0]) {
				if (Long.valueOf(SAMI).equals(id) || Long.valueOf(AMEL_INACTIVE).equals(id)) {
					Seller s = new Seller();
					s.setId((Long) id);
					s.setCode("S" + id);
					s.setName("Vendeur " + id);
					s.setActive(SAMI == (Long) id);
					found.add(s);
				}
			}
			return found;
		});
		GeneralSetupService setup = new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return SellerSettings.MODE.equals(code) ? mode : null;
			}
		};
		inject(sales, SalesHeaderService.class, "sellerLines", new SellerLines(repository, setup, itemRepository));
	}

	private static ProcessSaleRequestDTO withSellers(ProcessSaleRequestDTO request, Long... sellerIds) {
		for (int i = 0; i < sellerIds.length; i++) {
			request.getLines().get(i).setSellerId(sellerIds[i]);
		}
		return request;
	}

	private static SellerRefusal refused(String code, int status, org.junit.jupiter.api.function.Executable save) {
		SellerRefusal e = assertThrows(SellerRefusal.class, save);
		assertEquals(code, e.getCode(), e.getMessage());
		assertEquals(status, e.getStatus());
		return e;
	}

	private List<Long> sellersOf(SalesHeader header) {
		return linesOf(header).stream().map(SalesLine::getSellerId).collect(Collectors.toList());
	}

	@Test
	@DisplayName("Module off (no SellerLines): a line's sellerId is ignored, nothing checked, no seller stored")
	void offIgnored() throws Exception {
		SalesHeader sale = sales.processCompleteSale(withSellers(request(null, soup, wine), 99L, null), cashier);
		assertEquals(java.util.Arrays.asList(null, null), sellersOf(sale));
	}

	@Test
	@DisplayName("OPTIONAL: each line keeps its seller or none (sale, hold, change, payment); the free line takes its"
			+ " paid line's; an inactive seller passes")
	void optional() throws Exception {
		sellers(null);
		ProcessSaleRequestDTO free = withSellers(request(null, soup, wine), SAMI, null);
		free.getLines().get(0).setFreeQuantity(1);
		SalesHeader sale = sales.processCompleteSale(free, cashier);
		assertEquals(java.util.Arrays.asList(SAMI, SAMI, null), sellersOf(sale), "the free line after its paid line");

		SalesHeader held = sales.savePendingSale(withSellers(request(null, soup, wine), null, AMEL_INACTIVE), cashier);
		assertEquals(java.util.Arrays.asList(null, AMEL_INACTIVE), sellersOf(held));
		sales.updatePendingSale(held.getId(), withSellers(request(null, soup, wine), SAMI, AMEL_INACTIVE), cashier);
		assertEquals(java.util.Arrays.asList(SAMI, AMEL_INACTIVE), sellersOf(held));
		SalesHeader paid = sales.completePendingSale(held.getId(), withSellers(request(null, soup), SAMI), cashier);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
		assertEquals(Collections.singletonList(SAMI), sellersOf(paid));
	}

	@Test
	@DisplayName("An id no seller has: 400 SELLER_UNKNOWN at every save, the hold included, nothing written")
	void unknownSeller() throws Exception {
		sellers("MANDATORY");
		SellerRefusal e = refused(SellerRefusal.UNKNOWN, 400,
				() -> sales.processCompleteSale(withSellers(request(null, soup, wine), SAMI, 99L), cashier));
		assertEquals(99L, e.getParams().get("sellerId"));
		refused(SellerRefusal.UNKNOWN, 400, () -> sales.savePendingSale(withSellers(request(null, soup), 99L), cashier));
		assertTrue(headers.isEmpty(), "no ticket");
		assertTrue(savedLines.isEmpty(), "no line");
		assertTrue(stockOut.isEmpty(), "no stock out");
	}

	@Test
	@DisplayName("MANDATORY (decision 4): a payment with a line without a seller is refused, 409 SELLER_REQUIRED with its"
			+ " positions, nothing written; a hold passes; the tax stamp line needs none")
	void mandatory() throws Exception {
		sellers("mandatory");
		SellerRefusal e = refused(SellerRefusal.REQUIRED, 409,
				() -> sales.processCompleteSale(withSellers(request(null, soup, wine, soup)), cashier));
		assertEquals(java.util.Arrays.asList(1, 2, 3), e.getParams().get("lines"));
		e = refused(SellerRefusal.REQUIRED, 409,
				() -> sales.processCompleteSale(withSellers(request(null, soup, wine), SAMI), cashier));
		assertEquals(Collections.singletonList(2), e.getParams().get("lines"));
		assertTrue(headers.isEmpty() && savedLines.isEmpty() && stockOut.isEmpty(), "nothing written");

		Item stamp = item(20L);
		stamp.setItemCode(com.digithink.zsretail.core.service.TaxStampRule.ITEM_CODE);
		SalesHeader sale = sales.processCompleteSale(withSellers(request(null, soup, stamp), SAMI, null), cashier);
		assertEquals(java.util.Arrays.asList(SAMI, null), sellersOf(sale), "the stamp line without a seller");

		SalesHeader held = sales.savePendingSale(request(null, soup, wine), cashier);
		assertEquals(TransactionStatus.PENDING, held.getStatus(), "a hold needs no seller");
		sales.updatePendingSale(held.getId(), withSellers(request(null, soup, wine), SAMI), cashier);
		int lines = linesOf(held).size();
		refused(SellerRefusal.REQUIRED, 409,
				() -> sales.completePendingSale(held.getId(), withSellers(request(null, soup, wine), SAMI), cashier));
		assertEquals(TransactionStatus.PENDING, held.getStatus(), "still held");
		assertEquals(lines, linesOf(held).size(), "its lines kept");
		SalesHeader paid = sales.completePendingSale(held.getId(),
				withSellers(request(null, soup, wine), SAMI, AMEL_INACTIVE), cashier);
		assertEquals(TransactionStatus.COMPLETED, paid.getStatus());
	}

	@Test
	@DisplayName("The split payment copies each held line's seller; MANDATORY, a paid line without one is refused")
	void split() throws Exception {
		sellers("OPTIONAL");
		SalesHeader table = sales.savePendingSale(withSellers(request(null, soup, wine), SAMI, null), cashier);
		SalesHeader part = sales.splitAndPay(table.getId(), split(table, null, soup), cashier);
		assertEquals(Collections.singletonList(SAMI), sellersOf(part));

		sellers("MANDATORY");
		SellerRefusal e = refused(SellerRefusal.REQUIRED, 409,
				() -> sales.splitAndPay(table.getId(), split(table, null, wine), cashier));
		assertEquals(Collections.singletonList(1), e.getParams().get("lines"));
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
