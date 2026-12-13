package com.digithink.zsretail.store.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.7.0, exchange step 3, parts 3d + 3e: the hook of the vouchers between stores in the sale paths. A voucher of another
 * store is not looked up nor debited here; the sale's voucher payments are held at the head office as the last step of
 * the sale method (after the lines, the payments, the stock; before the ERP export and the till event): a direct sale
 * (processCompleteSale), an exchange's ticket (processExchangeSale, its own credit voucher named so it is never sent) and
 * a parked ticket completed (completePendingSale). A refused hold refuses the sale. Without the bean (switch off or not
 * linked), the sale is as before (the existing sale tests).
 */
class SaleVoucherHoldPathsTest {

	private static final long ITEM_ID = 10L;
	private static final long CUSTOMER_ID = 5L;
	private static final long CASH_ID = 1L;
	private static final long VOUCHER_ID = 2L;
	private static final String FOREIGN = "VOU-STORE-D-202612-000001";
	private static final String CREDIT = "VOU-STORE-B-202612-000009";

	private SalesHeaderService sales;
	private final UserAccount cashier = new UserAccount();
	private final CashierSession session = new CashierSession();
	private final Customer customer = new Customer();
	private final Item item = new Item();
	private final PaymentMethod cash = new PaymentMethod();
	private final PaymentMethod voucherMethod = new PaymentMethod();
	private final Map<String, String> settings = new HashMap<>();
	private final Map<Long, SalesHeader> headers = new HashMap<>();
	private final List<Long> stockDecremented = new ArrayList<>();
	private final List<SalesHeader> exported = new ArrayList<>();
	private final List<String> localLookups = new ArrayList<>();
	private final Map<String, ReturnVoucher> localVouchers = new HashMap<>();
	private RecordingNetwork network;
	private long nextId;

	/** The hook as the sale sees it: which numbers are another store's, and what is held when. */
	private class RecordingNetwork extends NetworkVouchers {
		final List<String> heldCredits = new ArrayList<>();
		final List<List<Payment>> held = new ArrayList<>();
		final List<SalesHeader> heldSales = new ArrayList<>();
		int stockAtHold = -1;
		int exportsAtHold = -1;
		RuntimeException refuse;

		@Override
		public boolean foreign(String voucherNumber) {
			return FOREIGN.equals(voucherNumber);
		}

		@Override
		public void holdForSale(SalesHeader sale, List<Payment> payments, String exchangeCreditNumber) {
			heldSales.add(sale);
			held.add(new ArrayList<>(payments));
			heldCredits.add(exchangeCreditNumber);
			stockAtHold = stockDecremented.size();
			exportsAtHold = exported.size();
			if (refuse != null) {
				throw refuse;
			}
		}
	}

	@BeforeEach
	void setUp() throws Exception {
		nextId = 1000;
		settings.put("LOYALTY_ENABLED", "false");
		settings.put("ENABLE_TAX_STAMP", "false");
		settings.put("DEFAULT_LOCATION", "STORE-B");
		cashier.setUsername("cashier");
		session.setId(7L);
		customer.setId(CUSTOMER_ID);
		item.setId(ITEM_ID);
		item.setItemCode("ART-10");
		item.setName("Article 10");
		item.setDefaultVAT(0);
		cash.setId(CASH_ID);
		cash.setName("Cash");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);
		voucherMethod.setId(VOUCHER_ID);
		voucherMethod.setName("Bon de retour");
		voucherMethod.setType(PaymentMethodType.RETURN_VOUCHER);
		ReturnVoucher credit = new ReturnVoucher();
		credit.setVoucherNumber(CREDIT);
		credit.setVoucherAmount(40.0);
		credit.setUsedAmount(0.0);
		credit.setExpiryDate(LocalDate.now().plusDays(30));
		localVouchers.put(CREDIT, credit);

		GeneralSetupRepository setupRepository = stub(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) return UNHANDLED;
			if (!settings.containsKey(a[0])) return Optional.empty();
			GeneralSetup setup = new GeneralSetup();
			setup.setCode((String) a[0]);
			setup.setValeur(settings.get(a[0]));
			return Optional.of(setup);
		});
		LoyaltyMemberRepository memberRepository = stub(LoyaltyMemberRepository.class, (m, a) -> UNHANDLED);
		LoyaltyService loyalty = new LoyaltyService();
		inject(loyalty, LoyaltyService.class, "loyaltyMemberRepository", memberRepository);
		inject(loyalty, LoyaltyService.class, "generalSetupRepository", setupRepository);

		sales = new SalesHeaderService();
		inject(sales, SalesHeaderService.class, "tillRightsGuard", InMemoryTillRights.allowAll());
		inject(sales, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "cashier";
			}
		});
		inject(sales, SalesHeaderService.class, "loyaltyService", loyalty);
		inject(sales, SalesHeaderService.class, "loyaltyMemberRepository", memberRepository);
		inject(sales, SalesHeaderService.class, "generalSetupRepository", setupRepository);
		inject(sales, SalesHeaderService.class, "salesHeaderRepository", stub(SalesHeaderRepository.class, (m, a) -> {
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
		inject(sales, SalesHeaderService.class, "salesLineRepository", stub(SalesLineRepository.class, (m, a) ->
				"deleteBySalesHeader".equals(m) ? null : UNHANDLED));
		inject(sales, SalesHeaderService.class, "itemRepository", stub(ItemRepository.class, (m, a) -> {
			switch (m) {
				case "findById": return ITEM_ID == (Long) a[0] ? Optional.of(item) : Optional.empty();
				case "findByItemCode": return Optional.empty();
				default: return UNHANDLED;
			}
		}));
		inject(sales, SalesHeaderService.class, "customerRepository", stub(CustomerRepository.class, (m, a) ->
				"findById".equals(m) ? (CUSTOMER_ID == (Long) a[0] ? Optional.of(customer) : Optional.empty()) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "paymentMethodRepository", stub(PaymentMethodRepository.class, (m, a) -> {
			if (!"findById".equals(m)) return UNHANDLED;
			long id = (Long) a[0];
			return Optional.ofNullable(id == CASH_ID ? cash : id == VOUCHER_ID ? voucherMethod : null);
		}));
		inject(sales, SalesHeaderService.class, "cashierSessionRepository", stub(CashierSessionRepository.class, (m, a) ->
				"findByCashierAndStatus".equals(m) ? Optional.of(session) : UNHANDLED));
		inject(sales, SalesHeaderService.class, "salesLineService", new SalesLineService() {
			@Override
			public SalesLine save(SalesLine line) {
				if (line.getId() == null) line.setId(nextId++);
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
		inject(sales, SalesHeaderService.class, "returnVoucherService", new ReturnVoucherService() {
			@Override
			public Optional<ReturnVoucher> findByVoucherNumber(String voucherNumber) {
				localLookups.add(voucherNumber);
				return Optional.ofNullable(localVouchers.get(voucherNumber));
			}

			@Override
			public ReturnVoucher useVoucherAmount(String voucherNumber, double requestedAmount) {
				ReturnVoucher voucher = localVouchers.get(voucherNumber);
				voucher.setUsedAmount(voucher.getUsedAmount() + requestedAmount);
				return voucher;
			}
		});
		inject(sales, SalesHeaderService.class, "stockService", new StockService() {
			@Override
			public void decrementForSale(Long itemId, BigDecimal quantity) {
				stockDecremented.add(itemId);
			}
		});
		inject(sales, SalesHeaderService.class, "stockMovementService", new StockMovementService() {
			@Override
			public void recordSale(Long itemId, BigDecimal quantity, Double unitPriceHt, Integer vatPercent, Double unitPriceTtc,
					Long salesHeaderId, CashierSession cashierSession) {
				// recorded through decrementForSale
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
						exported.add(salesHeader);
					}
				});
		network = new RecordingNetwork();
		inject(sales, SalesHeaderService.class, "networkVouchers", network);
	}

	/** A sale of 50 TND: the voucher payments given (reference, amount), the rest in cash. */
	private ProcessSaleRequestDTO request(Object... voucherPayments) {
		double goods = 50.0;
		item.setUnitPrice(goods);
		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(ITEM_ID);
		line.setQuantity(BigDecimal.ONE);
		line.setUnitPrice(goods);
		line.setLineTotal(goods);
		line.setVatPercent(0);
		line.setVatAmount(0.0);
		line.setUnitPriceIncludingVat(goods);
		line.setLineTotalIncludingVat(goods);
		List<ProcessSaleRequestDTO.PaymentDTO> payments = new ArrayList<>();
		double paid = 0.0;
		for (int i = 0; i + 1 < voucherPayments.length; i += 2) {
			ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
			payment.setPaymentMethodId(VOUCHER_ID);
			payment.setReference((String) voucherPayments[i]);
			payment.setAmount((Double) voucherPayments[i + 1]);
			paid += (Double) voucherPayments[i + 1];
			payments.add(payment);
		}
		if (paid < goods) {
			ProcessSaleRequestDTO.PaymentDTO rest = new ProcessSaleRequestDTO.PaymentDTO();
			rest.setPaymentMethodId(CASH_ID);
			rest.setAmount(goods - paid);
			payments.add(rest);
		}
		ProcessSaleRequestDTO r = new ProcessSaleRequestDTO();
		r.setSubtotal(goods);
		r.setTaxAmount(0.0);
		r.setTotalAmount(goods);
		r.setPaidAmount(goods);
		r.setChangeAmount(0.0);
		r.setCustomerId(CUSTOMER_ID);
		r.setLines(new ArrayList<>(Collections.singletonList(line)));
		r.setPayments(payments);
		return r;
	}

	private Payment voucherPayment(int sale, String reference) {
		return network.held.get(sale).stream().filter(p -> reference.equals(p.getPaymentReference())).findFirst()
				.orElseThrow(() -> new AssertionError("no payment " + reference));
	}

	@Test
	@DisplayName("Direct sale with another store's voucher: not looked up nor debited here, held last (after the stock,"
			+ " before the export)")
	void directSale() throws Exception {
		SalesHeader sale = sales.processCompleteSale(request(FOREIGN, 20.0), cashier);
		assertTrue(localLookups.isEmpty(), "no local lookup: " + localLookups);
		assertEquals(1, network.held.size());
		assertSame(sale, network.heldSales.get(0));
		assertEquals(20.0, voucherPayment(0, FOREIGN).getTotalAmount());
		assertEquals(2, network.held.get(0).size(), "the voucher and the cash");
		assertNull(network.heldCredits.get(0));
		assertEquals(1, network.stockAtHold, "after the stock");
		assertEquals(0, network.exportsAtHold, "before the export");
		assertEquals(1, exported.size());
	}

	@Test
	@DisplayName("A refused hold refuses the sale (its code), nothing exported")
	void refusedHold() {
		network.refuse = new ExchangeRefusal(409, "FOREIGN_VOUCHER_USED_UP", "Nothing is left");
		ExchangeRefusal refusal = assertThrows(ExchangeRefusal.class,
				() -> sales.processCompleteSale(request(FOREIGN, 20.0), cashier));
		assertEquals("FOREIGN_VOUCHER_USED_UP", refusal.getCode());
		assertTrue(exported.isEmpty());
	}

	@Test
	@DisplayName("Exchange ticket: held last, the exchange's own credit voucher named so it is never sent")
	void exchangeSale() throws Exception {
		ReturnHeader returned = new ReturnHeader();
		returned.setId(55L);
		returned.setReturnNumber("RET-202612-000040");
		returned.setReturnVoucher(localVouchers.get(CREDIT));
		SalesHeader original = new SalesHeader();
		original.setCustomer(customer);
		returned.setOriginalSalesHeader(original);
		SalesHeader sale = sales.processExchangeSale(request(CREDIT, 40.0, FOREIGN, 10.0), cashier, returned);
		assertEquals(1, network.held.size());
		assertSame(sale, network.heldSales.get(0));
		assertEquals(CREDIT, network.heldCredits.get(0));
		assertEquals(Collections.singletonList(CREDIT), localLookups, "the credit looked up and debited here, not the other");
		assertEquals(Boolean.TRUE, voucherPayment(0, CREDIT).getExchangeCredit());
		assertEquals(10.0, voucherPayment(0, FOREIGN).getTotalAmount());
		assertEquals(1, network.stockAtHold);
	}

	@Test
	@DisplayName("Parked ticket completed with another store's voucher: held last, after the stock, before the export")
	void pendingSale() throws Exception {
		SalesHeader parked = new SalesHeader();
		parked.setId(nextId++);
		parked.setSalesNumber("STORE-B-PARKED");
		parked.setStatus(TransactionStatus.PENDING);
		parked.setCashierSession(session);
		parked.setCustomer(customer);
		headers.put(parked.getId(), parked);
		SalesHeader sale = sales.completePendingSale(parked.getId(), request(FOREIGN, 50.0), cashier);
		assertEquals(TransactionStatus.COMPLETED, sale.getStatus());
		assertTrue(localLookups.isEmpty());
		assertEquals(1, network.held.size());
		assertEquals("STORE-B-PARKED", network.heldSales.get(0).getSalesNumber());
		assertNull(network.heldCredits.get(0));
		assertEquals(1, network.stockAtHold);
		assertEquals(0, network.exportsAtHold);

		network.refuse = new ExchangeRefusal(409, "FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE", "offline");
		SalesHeader again = new SalesHeader();
		again.setId(nextId++);
		again.setSalesNumber("STORE-B-PARKED-2");
		again.setStatus(TransactionStatus.PENDING);
		again.setCashierSession(session);
		again.setCustomer(customer);
		headers.put(again.getId(), again);
		assertEquals("FOREIGN_VOUCHER_HEAD_OFFICE_OFFLINE", assertThrows(ExchangeRefusal.class,
				() -> sales.completePendingSale(again.getId(), request(FOREIGN, 50.0), cashier)).getCode());
	}

	@Test
	@DisplayName("A number this store has (the hook says not foreign): the local checks and debit as before, then the hold")
	void ownVoucherLocalFirst() throws Exception {
		sales.processCompleteSale(request(CREDIT, 15.0), cashier);
		assertEquals(Collections.singletonList(CREDIT), localLookups);
		assertEquals(15.0, localVouchers.get(CREDIT).getUsedAmount());
		assertEquals(1, network.held.size());
	}

	// ─── Stub plumbing ───────────────────────────────────────────────

	private interface Handler {
		Object handle(String method, Object[] args);
	}

	private static final Object UNHANDLED = new Object();

	@SuppressWarnings("unchecked")
	private static <T> T stub(Class<T> type, Handler handler) {
		return (T) Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, (proxy, method, args) -> {
			switch (method.getName()) {
				case "hashCode": return System.identityHashCode(proxy);
				case "equals": return proxy == args[0];
				case "toString": return type.getSimpleName() + "Stub";
				default: break;
			}
			Object result = handler.handle(method.getName(), args == null ? new Object[0] : args);
			if (result == UNHANDLED) {
				throw new UnsupportedOperationException("Unexpected call: " + type.getSimpleName() + "." + method.getName());
			}
			return result;
		});
	}

	private static void inject(Object target, Class<?> declaringClass, String fieldName, Object value) throws Exception {
		Field field = declaringClass.getDeclaredField(fieldName);
		field.setAccessible(true);
		field.set(target, value);
	}
}
