package com.digithink.zsretail.store.paymentmethod;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.core.ResolvableType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AcceptedTicketAPI;
import com.digithink.zsretail.core.controller.PaymentMethodAPI;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.convention.service.ConventionMethodCodes;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Ticket;
import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.BarcodeLayout;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.AcceptedTicketRepository;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.AcceptedTicketService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.store.dto.CloseSessionRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.dto.SessionReportTicketDTO;
import com.digithink.zsretail.store.erp.service.SessionExportService;
import com.digithink.zsretail.store.holink.service.DownRecordLog;
import com.digithink.zsretail.store.holink.service.PaymentMethodListWriter;
import com.digithink.zsretail.store.holink.service.PaymentMethodsDownHandler;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.service.CashierSessionService;
import com.digithink.zsretail.store.service.PaymentService;
import com.digithink.zsretail.store.service.SalesHeaderService;
import com.digithink.zsretail.store.service.SalesLineService;
import com.digithink.zsretail.store.service.ScannedTicketService;
import com.digithink.zsretail.store.service.SessionCashCountService;
import com.digithink.zsretail.store.service.SessionReportService;
import com.digithink.zsretail.store.service.StorePaymentMethodUses;
import com.digithink.zsretail.store.support.InMemoryExpectedCash;
import com.digithink.zsretail.store.support.InMemoryRfid;
import com.digithink.zsretail.store.support.InMemoryTillRights;

/**
 * 3.12.0: a store whose payment methods are the head office's, on a real database (H2): the handler and the writer of the list,
 * and the store's own sale, closing and ticket Z on the same tables.
 */
public final class StorePaymentBed implements AutoCloseable {

	public final AnnotationConfigApplicationContext context;
	public final PaymentMethodsDownHandler handler;
	public final PaymentMethodListWriter writer;
	public final PaymentMethodRepository methods;
	public final AcceptedTicketRepository tickets;
	public final ConventionRepository conventions;
	public final GeneralSetupRepository settings;
	public final JdbcTemplate jdbc;
	/** The page's own calls, on a store that is LOCAL (again): the ApplicationModeService of this bed says so. */
	public final PaymentMethodAPI page;
	public final AcceptedTicketAPI ticketsPage;
	public final SalesHeaderService sales = new SalesHeaderService();
	public final ScannedTicketService scannedTickets;
	public final CashierSessionService sessions = new CashierSessionService();
	public final SessionReportService reports = new SessionReportService();
	private final TransactionTemplate transaction;
	private UserAccount cashier;
	private Item item;
	private Customer customer;

	public StorePaymentBed(String name) throws Exception {
		CurrentUserProvider users = mock(CurrentUserProvider.class);
		when(users.getCurrentUserName()).thenReturn("amira");
		when(users.currentUserHasPermission(anyString())).thenReturn(true);
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "STORE");
		file.put("headoffice.url", "http://ho/api");
		file.put("headoffice.api-key", "k");
		for (String domain : new String[] { "catalogue", "customers", "promotions", "loyalty", "supply" }) {
			file.put("ownership." + domain, "LOCAL");
		}
		file.put("ownership.payment-methods", "HEAD_OFFICE");
		context = JpaContext.start(name, "store", file, users, mock(ApplicationModeService.class), GeneralSetupService.class,
				ConventionMethodCodes.class, ScannedTicketService.class, PaymentService.class, SalesLineService.class,
				SessionCashCountService.class, StorePaymentMethodUses.class, DownRecordLog.class, PaymentMethodListWriter.class,
				PaymentMethodsDownHandler.class, PaymentMethodService.class, AcceptedTicketService.class, PaymentMethodAPI.class,
				AcceptedTicketAPI.class, TaxStampRule.class);
		page = context.getBean(PaymentMethodAPI.class);
		ticketsPage = context.getBean(AcceptedTicketAPI.class);
		handler = context.getBean(PaymentMethodsDownHandler.class);
		writer = context.getBean(PaymentMethodListWriter.class);
		methods = context.getBean(PaymentMethodRepository.class);
		tickets = context.getBean(AcceptedTicketRepository.class);
		conventions = context.getBean(ConventionRepository.class);
		settings = context.getBean(GeneralSetupRepository.class);
		jdbc = context.getBean(JdbcTemplate.class);
		scannedTickets = context.getBean(ScannedTicketService.class);
		transaction = new TransactionTemplate(context.getBean(PlatformTransactionManager.class));

		wire(sales);
		set(sales, "tillRightsGuard", InMemoryTillRights.allowAll());
		set(sales, "stockService", mock(StockService.class));
		set(sales, "stockMovementService", mock(StockMovementService.class));
		set(sales, "sessionExportService", mock(SessionExportService.class));
		set(sales, "pricingService", new PricingService() {
			@Override
			public PricingResult calculateItemPrice(Item i, Customer c, BigDecimal quantity, String responsibilityCenter) {
				PricingResult result = new PricingResult();
				result.setUnitPrice(i.getUnitPrice());
				result.setPriceIncludesVat(true);
				result.setSource("BASE_PRICE");
				return result;
			}
		});
		wire(sessions);
		set(sessions, "tillRightsGuard", InMemoryTillRights.allowAll());
		set(sessions, "sessionPosMachineService", new InMemoryRfid().sessionMachineService);
		set(sessions, "expectedCashSums", InMemoryExpectedCash.over(field(sessions, "salesHeaderRepository"),
				field(sessions, "paymentRepository"), field(sessions, "returnHeaderRepository")));
		wire(reports);
		set(reports, "cashierSessionService", sessions);
		set(reports, "sessionPosMachineService", new InMemoryRfid().sessionMachineService);
	}

	@Override
	public void close() {
		context.close();
	}

	// ─── A service by hand: its fields from the context, the others left empty as in the unit tests ───

	private void wire(Object service) throws Exception {
		for (Class<?> type = service.getClass(); type != Object.class; type = type.getSuperclass()) {
			for (Field field : type.getDeclaredFields()) {
				if (field.isAnnotationPresent(Autowired.class)) {
					field.setAccessible(true);
					field.set(service, context.getBeanProvider(ResolvableType.forField(field)).getIfUnique());
				}
			}
		}
	}

	private static Field declared(Object target, String name) throws Exception {
		Field field = target.getClass().getDeclaredField(name);
		field.setAccessible(true);
		return field;
	}

	private static void set(Object target, String name, Object value) throws Exception {
		declared(target, name).set(target, value);
	}

	@SuppressWarnings("unchecked")
	private static <T> T field(Object target, String name) throws Exception {
		return (T) declared(target, name).get(target);
	}

	// ─── The store before the list ───────────────────────────────────

	/** The cash, the cheque and the return voucher as every store has them, meal tickets of its own, the four settings. */
	public StorePaymentBed usual() {
		method("CLIENT_ESPECES", "Espèces", PaymentMethodType.CLIENT_ESPECES, null);
		method("CLIENT_CHEQUE", "Chèque", PaymentMethodType.CLIENT_CHEQUE, null);
		method("RETURN_VOUCHER", "Bon de retour", PaymentMethodType.RETURN_VOUCHER, null);
		ticket(method("TR", "Ticket restaurant", null, PaymentMethodBehaviour.SCANNED_TICKETS), "031", "Servimax");
		setting("PLAFOND_ESPECE", "3000", ConfigType.STRING);
		setting("AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE", "true", ConfigType.BOOLEAN);
		setting("ENABLE_CASH_DISCREPANCY_CHECK", "false", ConfigType.BOOLEAN);
		setting("RETURN_VOUCHER_VALIDITY_DAYS", "90", ConfigType.NUMBER);
		return this;
	}

	public PaymentMethod method(String code, String name, PaymentMethodType type, PaymentMethodBehaviour behaviour) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(code);
		method.setName(name);
		method.setType(type);
		method.setBehaviour(behaviour == null ? PaymentMethodBehaviour.AMOUNT : behaviour);
		return methods.save(method);
	}

	public AcceptedTicket ticket(PaymentMethod method, String code, String issuer) {
		AcceptedTicket line = new AcceptedTicket();
		line.setPaymentMethod(method);
		line.setTicketCode(code);
		line.setIssuerName(issuer);
		line.setDeductionPercent(BigDecimal.ZERO);
		line.setValidityMonths(1);
		line.setLayout(BarcodeLayout.standard());
		return tickets.save(line);
	}

	public void setting(String code, String value, ConfigType type) {
		GeneralSetup row = new GeneralSetup();
		row.setCode(code);
		row.setValeur(value);
		row.setConfigType(type);
		settings.save(row);
	}

	public String setting(String code) {
		return settings.findByCode(code).get().getValeur();
	}

	public void convention(String code, String... accepted) {
		Convention convention = new Convention();
		convention.setCode(code);
		convention.setName(code);
		convention.setOrganisation(code);
		convention.setStartDate(LocalDate.now());
		convention.setAcceptedPaymentMethodCodes(new LinkedHashSet<>(Arrays.asList(accepted)));
		conventions.save(convention);
	}

	public String accepted(String convention) {
		return conventions.findAll().stream().filter(row -> row.getCode().equals(convention)).findFirst().get()
				.getAcceptedPaymentMethodCodes().stream().sorted().collect(Collectors.joining(","));
	}

	// ─── What the store has ──────────────────────────────────────────

	/** The methods by id: "code name" and " off" for one switched off. */
	public List<String> shown() {
		return methods.findAll().stream().sorted((a, b) -> a.getId().compareTo(b.getId()))
				.map(method -> method.getCode() + " " + method.getName() + (method.getActive() ? "" : " off"))
				.collect(Collectors.toList());
	}

	/** The list a head office with this store's methods, tickets and settings would send. */
	public PaymentMethodListDTO list() {
		Map<String, String> values = new HashMap<>();
		PaymentMethodService.settingCodes().forEach(code -> settings.findByCode(code)
				.ifPresent(row -> values.put(code, row.getValeur())));
		return PaymentMethodListDTO.of(methods.findAll(), tickets.findAll(), values);
	}

	public static Method in(PaymentMethodListDTO list, String code) {
		return list.getMethods().stream().filter(method -> method.getCode().equals(code)).findFirst().get();
	}

	/** A method the head office added. */
	public static Method added(PaymentMethodListDTO list, String code, PaymentMethodBehaviour behaviour, Ticket... tickets) {
		Method method = new Method();
		method.setCode(code);
		method.setName(code);
		method.setBehaviour(behaviour.name());
		method.setActive(true);
		method.setTickets(new ArrayList<>(Arrays.asList(tickets)));
		list.getMethods().add(method);
		return method;
	}

	/** The list applied as the handler does it, in one transaction. */
	public boolean write(PaymentMethodListDTO list) {
		return transaction.execute(status -> writer.write(list));
	}

	// ─── The till ────────────────────────────────────────────────────

	/** A session opened with 100 of cash. */
	public Long open(String number) {
		if (cashier == null) {
			cashier = new UserAccount();
			cashier.setUsername("amira");
			cashier.setFullName("Amira Ben Salem");
			cashier.setPassword("-");
			cashier = context.getBean(UserAccountRepository.class).save(cashier);
			item = new Item();
			item.setItemCode("ART");
			item.setName("Article");
			item.setDefaultVAT(0);
			item.setUnitPrice(10.0);
			item = context.getBean(ItemRepository.class).save(item);
			customer = new Customer();
			customer.setCustomerCode("PASSAGER");
			customer.setName("Passager");
			customer.setPhone("-");
			customer = context.getBean(CustomerRepository.class).save(customer);
			setting("PASSENGER_CUSTOMER", "PASSAGER", ConfigType.STRING);
		}
		CashierSession session = new CashierSession();
		session.setSessionNumber(number);
		session.setCashier(cashier);
		session.setOpenedAt(LocalDateTime.now());
		session.setOpeningCash(100.0);
		return context.getBean(CashierSessionRepository.class).save(session).getId();
	}

	/** One article at 10.000, paid whole by this method: an amount, or the barcodes scanned. */
	public SalesHeader sell(Long methodId, String... barcodes) {
		return sell(methodId, 0.0, null, barcodes);
	}

	/** The same with the fiscal stamp of the till's page in its total; {@code sent}: the stamp it tells, null: a till of before. */
	public SalesHeader sellWithStamp(Long methodId, double inTheTotal, Double sent) {
		return sell(methodId, inTheTotal, sent);
	}

	/** The same ticket put on hold, with this stamp in its total. */
	public Long hold(double inTheTotal, Double sent) {
		ProcessSaleRequestDTO request = request(null, inTheTotal, sent);
		request.setPayments(new ArrayList<>());
		return done(() -> sales.savePendingSale(request, cashier)).getId();
	}

	/** A held ticket paid, perhaps at another till. */
	public SalesHeader payHeld(Long id, Long methodId, double inTheTotal, Double sent) {
		return done(() -> sales.completePendingSale(id, request(methodId, inTheTotal, sent), cashier));
	}

	/** A setting changed on the General setup page. */
	public void change(String code, String value) {
		GeneralSetup row = settings.findByCode(code).get();
		GeneralSetup typed = new GeneralSetup();
		typed.setValeur(value);
		typed.setDescription(row.getDescription());
		done(() -> context.getBean(GeneralSetupService.class).updateFromAdmin(row.getId(), typed, null));
	}

	private SalesHeader sell(Long methodId, double stamp, Double sent, String... barcodes) {
		return done(() -> sales.processCompleteSale(request(methodId, stamp, sent, barcodes), cashier));
	}

	private <T> T done(java.util.concurrent.Callable<T> call) {
		return transaction.execute(status -> {
			try {
				return call.call();
			} catch (RuntimeException e) {
				throw e;
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	private ProcessSaleRequestDTO request(Long methodId, double stamp, Double sent, String... barcodes) {
		ProcessSaleRequestDTO.SaleLineDTO line = new ProcessSaleRequestDTO.SaleLineDTO();
		line.setItemId(item.getId());
		line.setQuantity(BigDecimal.ONE);
		line.setUnitPrice(10.0);
		line.setLineTotal(10.0);
		line.setVatPercent(0);
		line.setVatAmount(0.0);
		line.setUnitPriceIncludingVat(10.0);
		line.setLineTotalIncludingVat(10.0);
		ProcessSaleRequestDTO.PaymentDTO payment = new ProcessSaleRequestDTO.PaymentDTO();
		payment.setPaymentMethodId(methodId);
		if (barcodes.length > 0) {
			payment.setBarcodes(Arrays.asList(barcodes));
		} else {
			payment.setAmount(10.0 + stamp);
		}
		ProcessSaleRequestDTO request = new ProcessSaleRequestDTO();
		request.setTaxStampAmount(sent);
		request.setSubtotal(10.0 + stamp);
		request.setTaxAmount(0.0);
		request.setTotalAmount(10.0 + stamp);
		request.setCustomerId(customer.getId());
		request.setLines(new ArrayList<>(Arrays.asList(line)));
		request.setPayments(new ArrayList<>(Arrays.asList(payment)));
		return request;
	}

	/** The codes and names of the methods the closing counts for this session, switched off or not. */
	public List<String> toCount(Long sessionId) {
		return transaction.execute(status -> sessions.sessionPaymentMethods(context.getBean(CashierSessionRepository.class)
				.findById(sessionId).get()).stream().map(PaymentMethod::getCode).sorted().collect(Collectors.toList()));
	}

	/** The closing with this counted for each method, then its ticket Z. */
	public SessionReportTicketDTO close(Long sessionId, Map<Long, Double> counted) {
		CloseSessionRequestDTO request = new CloseSessionRequestDTO();
		List<CloseSessionRequestDTO.CashCountLineDTO> lines = new ArrayList<>();
		counted.forEach((methodId, amount) -> {
			CloseSessionRequestDTO.CashCountLineDTO line = new CloseSessionRequestDTO.CashCountLineDTO();
			line.setPaymentMethodId(methodId);
			line.setDenominationValue(amount);
			line.setQuantity(1);
			lines.add(line);
		});
		request.setCashCountLines(lines);
		return transaction.execute(status -> {
			try {
				sessions.closeSessionWithCashCount(sessionId, request);
				context.getBean(SessionCashCountRepository.class).flush();
				return reports.build(sessionId);
			} catch (Exception e) {
				throw new IllegalStateException(e);
			}
		});
	}

	/** Every payment: "method id: amount". */
	public List<String> payments() {
		return jdbc.query("select payment_method_id, total_amount from payment order by id",
				(row, i) -> row.getLong(1) + ": " + row.getDouble(2));
	}
}
