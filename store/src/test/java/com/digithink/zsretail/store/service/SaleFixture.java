package com.digithink.zsretail.store.service;

import static com.digithink.zsretail.core.support.InMemoryLoyalty.UNHANDLED;
import static com.digithink.zsretail.core.support.InMemoryLoyalty.proxy;
import static com.digithink.zsretail.core.support.InMemoryStock.set;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.Payment;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.Promotion;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service._BaseService;
import com.digithink.zsretail.core.support.InMemoryItems;
import com.digithink.zsretail.core.support.InMemoryStock;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SplitBillRequestDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.6.0, conventions step 2, part B3: the real sale save (SalesHeaderService: the sale, the held ticket saved, updated
 * and paid, the split payment) over in-memory tables, as SaleDecimalQuantityTest and SplitBillStockTest build it: the
 * real StockService and QuantityPolicy (decimals allowed), the till rights allowing everything, the promotions by id.
 * Shared by the sale golden test and the convention sale check tests. Items priced including VAT (19 %).
 */
class SaleFixture {

	static final long CUSTOMER_ID = 5L;
	static final long CASH_METHOD_ID = 1L;
	static final int VAT = 19;

	final SalesHeaderService sales = new SalesHeaderService();
	final InMemoryItems catalogue = new InMemoryItems(1);
	final InMemoryStock stock;
	final UserAccount cashier = new UserAccount();
	final CashierSession session = new CashierSession();
	final Customer customer = new Customer();
	final PaymentMethod cash = new PaymentMethod();
	final Map<String, String> settings = new HashMap<>();
	final Map<Long, SalesHeader> headers = new HashMap<>();
	final List<SalesLine> savedLines = new ArrayList<>();
	final Map<Long, Promotion> promotions = new HashMap<>();
	/** The calls of the promotion repository, by method (the sale check's "no query" proofs). */
	final Map<String, Integer> promotionCalls = new HashMap<>();
	/** 3.6.0, limits L1: the calls of the sales header repository, in order (the "no query added" proofs). */
	final List<String> headerCalls = new ArrayList<>();
	final SalesHeaderRepository headerRepository;
	private long nextId = 1000;

	SaleFixture() {
		settings.put(QuantityPolicy.SETTING, "true");
		settings.put("ALLOW_NEGATIVE_STOCK", "true");
		settings.put("DEFAULT_LOCATION", "LOC001");
		settings.put("ENABLE_TAX_STAMP", "false");
		cashier.setUsername("cashier");
		session.setId(7L);
		customer.setId(CUSTOMER_ID);
		cash.setId(CASH_METHOD_ID);
		cash.setName("Cash");
		cash.setType(PaymentMethodType.CLIENT_ESPECES);
		stock = new InMemoryStock(catalogue);

		GeneralSetupRepository setup = proxy(GeneralSetupRepository.class, (m, a) -> {
			if (!"findByCode".equals(m)) {
				return UNHANDLED;
			}
			if (!settings.containsKey(a[0])) {
				return Optional.empty();
			}
			GeneralSetup row = new GeneralSetup();
			row.setCode((String) a[0]);
			row.setValeur(settings.get(a[0]));
			return Optional.of(row);
		});
		QuantityPolicy policy = new QuantityPolicy();
		set(policy, QuantityPolicy.class, "generalSetupRepository", setup);
		StockService stockService = stock.stockService();
		set(stockService, StockService.class, "generalSetupService", new GeneralSetupService() {
			@Override
			public String findValueByCode(String code) {
				return settings.get(code);
			}
		});

		set(sales, SalesHeaderService.class, "tillRightsGuard", InMemoryTillRights.allowAll());
		set(sales, _BaseService.class, "currentUserProvider", new CurrentUserProvider() {
			@Override
			public String getCurrentUserName() {
				return "cashier";
			}
		});
		set(sales, SalesHeaderService.class, "quantityPolicy", policy);
		set(sales, SalesHeaderService.class, "generalSetupRepository", setup);
		set(sales, SalesHeaderService.class, "itemRepository", stock.itemRepository());
		set(sales, SalesHeaderService.class, "stockService", stockService);
		set(sales, SalesHeaderService.class, "stockMovementService", stock.stockMovementService());
		set(sales, SalesHeaderService.class, "promotionRepository", proxy(PromotionRepository.class, (m, a) -> {
			promotionCalls.merge(m, 1, Integer::sum);
			return "findById".equals(m) ? Optional.ofNullable(promotions.get(a[0])) : UNHANDLED;
		}));
		headerRepository = proxy(SalesHeaderRepository.class, (m, a) -> {
			headerCalls.add(m);
			switch (m) {
				case "save": {
					SalesHeader h = (SalesHeader) a[0];
					if (h.getId() == null) {
						h.setId(nextId++);
					}
					headers.put(h.getId(), h);
					return h;
				}
				case "findById":
					return Optional.ofNullable(headers.get(a[0]));
				case "countBySalesDateGreaterThanEqual":
					return 0L;
				case "existsByCashierSessionAndNotesAndConventionUse": // limits L1: a part of the split table holds the use
					return headers.values().stream().anyMatch(h -> h.getCashierSession() == a[0]
							&& a[1].equals(h.getNotes()) && a[2].equals(h.getConventionUse()));
				default:
					return UNHANDLED;
			}
		});
		set(sales, SalesHeaderService.class, "salesHeaderRepository", headerRepository);
		// 3.6.0, limits L1: the real ConventionUsage on every fixture (the goldens run with it: a ticket without a card is
		// saved exactly as before); its other repositories are never asked at a save
		set(sales, SalesHeaderService.class, "conventionUsage", new ConventionUsage(headerRepository,
				proxy(SalesLineRepository.class, (m, a) -> UNHANDLED),
				proxy(com.digithink.zsretail.core.repository.ReturnHeaderRepository.class, (m, a) -> UNHANDLED),
				proxy(com.digithink.zsretail.core.repository.ReturnLineRepository.class, (m, a) -> UNHANDLED)));
		set(sales, SalesHeaderService.class, "salesLineRepository", proxy(SalesLineRepository.class, (m, a) -> {
			switch (m) {
				case "deleteBySalesHeader":
					savedLines.removeIf(line -> line.getSalesHeader() == a[0]);
					return null;
				case "findBySalesHeader":
					return linesOf((SalesHeader) a[0]);
				case "delete":
					savedLines.removeIf(line -> line == a[0]);
					return null;
				default:
					return UNHANDLED;
			}
		}));
		set(sales, SalesHeaderService.class, "customerRepository", proxy(CustomerRepository.class, (m, a) ->
				"findById".equals(m) ? (CUSTOMER_ID == (Long) a[0] ? Optional.of(customer) : Optional.empty()) : UNHANDLED));
		set(sales, SalesHeaderService.class, "paymentMethodRepository", proxy(PaymentMethodRepository.class, (m, a) ->
				"findById".equals(m) ? (CASH_METHOD_ID == (Long) a[0] ? Optional.of(cash) : Optional.empty()) : UNHANDLED));
		set(sales, SalesHeaderService.class, "cashierSessionRepository", proxy(CashierSessionRepository.class, (m, a) ->
				"findByCashierAndStatus".equals(m) ? Optional.of(session) : UNHANDLED));
		set(sales, SalesHeaderService.class, "salesLineService", new SalesLineService() {
			@Override
			public SalesLine save(SalesLine line) {
				if (line.getId() == null) {
					line.setId(nextId++);
				}
				if (savedLines.stream().noneMatch(l -> l == line)) {
					savedLines.add(line);
				}
				return line;
			}
		});
		set(sales, SalesHeaderService.class, "paymentService", new PaymentService() {
			@Override
			public Payment save(Payment payment) {
				if (payment.getId() == null) {
					payment.setId(nextId++);
				}
				return payment;
			}
		});
		set(sales, SalesHeaderService.class, "pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item i, Customer c, BigDecimal quantity, String responsibilityCenter) {
				PricingResult r = new PricingResult();
				r.setUnitPrice(i.getUnitPrice());
				r.setPriceIncludesVat(true);
				r.setSource("BASE_PRICE");
				return r;
			}
		});
		set(sales, SalesHeaderService.class, "sessionExportService",
				new SessionExportService(null, null, null, null, null, null, null, null, null, null) {
					@Override
					public void createPaymentHeadersAndLinesAsync(List<Payment> payments, SalesHeader salesHeader) {
						// no ERP here
					}
				});
	}

	// ─── Data ──────────────────────────────────────────────────────

	/** An item priced including VAT (19 %), 100 in stock. */
	Item item(String code, double priceTtc) {
		Item item = catalogue.item(code, priceTtc, null);
		item.setDefaultVAT(VAT);
		item.setStockQuantity(BigDecimal.valueOf(100));
		return item;
	}

	Promotion promotion(long id, String code) {
		Promotion p = new Promotion();
		p.setId(id);
		p.setCode(code);
		p.setName(code);
		p.setActive(true);
		promotions.put(id, p);
		return p;
	}

	List<SalesLine> linesOf(SalesHeader sale) {
		return savedLines.stream().filter(line -> line.getSalesHeader() == sale).collect(Collectors.toList());
	}

	// ─── Requests ──────────────────────────────────────────────────

	/** A line as the till sends it: this item and quantity, its price before VAT, the till's own totals. */
	static ProcessSaleRequestDTO.SaleLineDTO line(Item item, String quantity) {
		double unitTtc = item.getUnitPrice();
		double unitHt = unitTtc / (1.0 + VAT / 100.0);
		BigDecimal qty = new BigDecimal(quantity);
		double ttc = unitTtc * qty.doubleValue();
		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(item.getId());
		line.setQuantity(qty);
		line.setUnitPrice(unitHt);
		line.setVatPercent(VAT);
		line.setLineTotal(ttc / (1.0 + VAT / 100.0));
		line.setVatAmount(ttc - ttc / (1.0 + VAT / 100.0));
		line.setUnitPriceIncludingVat(unitTtc);
		line.setLineTotalIncludingVat(ttc);
		return line;
	}

	/** A line with a promotion's percentage (source PROMOTION), the till's totals after it. */
	static ProcessSaleRequestDTO.SaleLineDTO promoted(Item item, String quantity, long promotionId, double percentage) {
		ProcessSaleRequestDTO.SaleLineDTO line = line(item, quantity);
		double ttc = line.getLineTotalIncludingVat() * (1 - percentage / 100.0);
		line.setDiscountPercentage(percentage);
		line.setDiscountAmount(line.getLineTotalIncludingVat() - ttc);
		line.setLineTotalIncludingVat(ttc);
		line.setLineTotal(ttc / (1.0 + VAT / 100.0));
		line.setVatAmount(ttc - ttc / (1.0 + VAT / 100.0));
		line.setDiscountSource("PROMOTION");
		line.setPromotionId(promotionId);
		return line;
	}

	ProcessSaleRequestDTO request(ProcessSaleRequestDTO.SaleLineDTO... lines) {
		double total = 0;
		for (ProcessSaleRequestDTO.SaleLineDTO l : lines) {
			total += l.getLineTotalIncludingVat() != null ? l.getLineTotalIncludingVat() : 0;
		}
		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(CASH_METHOD_ID);
		payment.setAmount(total);
		ProcessSaleRequestDTO r = new ProcessSaleRequestDTO();
		r.setSubtotal(total / 1.19);
		r.setTaxAmount(total - total / 1.19);
		r.setTotalAmount(total);
		r.setPaidAmount(total);
		r.setChangeAmount(0.0);
		r.setCustomerId(CUSTOMER_ID);
		r.setLines(new ArrayList<>(java.util.Arrays.asList(lines)));
		r.setPayments(new ArrayList<>(java.util.Collections.singletonList(payment)));
		return r;
	}

	SplitBillRequestDTO split(SalesHeader ticket, SalesLine... paid) {
		List<Long> ids = new ArrayList<>();
		double total = 0;
		for (SalesLine l : paid) {
			ids.add(l.getId());
			total += l.getLineTotalIncludingVat() != null ? l.getLineTotalIncludingVat() : 0;
		}
		SplitBillRequestDTO split = new SplitBillRequestDTO();
		split.setSelectedLineIds(ids);
		split.setSubtotal(total / 1.19);
		split.setTaxAmount(total - total / 1.19);
		split.setTotalAmount(total);
		split.setPaidAmount(total);
		split.setChangeAmount(0.0);
		SplitBillRequestDTO.PaymentDTO payment = new SplitBillRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(CASH_METHOD_ID);
		payment.setAmount(total);
		split.setPayments(new ArrayList<>(java.util.Collections.singletonList(payment)));
		return split;
	}
}
