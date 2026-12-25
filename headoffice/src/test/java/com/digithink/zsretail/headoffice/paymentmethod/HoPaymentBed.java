package com.digithink.zsretail.headoffice.paymentmethod;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Map;

import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AcceptedTicketAPI;
import com.digithink.zsretail.core.controller.PaymentMethodAPI;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.repository.ConventionRepository;
import com.digithink.zsretail.core.convention.service.ConventionMethodCodes;
import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.AcceptedTicketService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.support.JpaContext;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.StoreRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.HoConventionService;
import com.digithink.zsretail.headoffice.service.HoPaymentMethodUses;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;

/** A head office's payment methods on a real database (H2): the API of the page, its rules, the changes for the stores. */
public final class HoPaymentBed implements AutoCloseable {

	public final AnnotationConfigApplicationContext context;
	public final PaymentMethodAPI api;
	public final AcceptedTicketAPI tickets;
	public final HoPaymentMethodListAPI list;
	public final HoPaymentMethodLists lists;
	public final PaymentMethodRepository methods;
	public final ConventionRepository conventions;
	public final GeneralSetupRepository settings;
	public final JdbcTemplate jdbc;
	public final CopiesDownFeed feed;
	public final MockHttpServletRequest request = new MockHttpServletRequest();
	public final CurrentUserProvider users = mock(CurrentUserProvider.class);

	public HoPaymentBed(String name) {
		when(users.getCurrentUserName()).thenReturn("zen");
		when(users.currentUserHasPermission(PaymentMethodService.WRITE_PERMISSION)).thenReturn(true);
		Map<String, Object> file = new HashMap<>();
		file.put("node.type", "HEAD_OFFICE");
		file.put("paymentmethod.enabled", "true");
		context = JpaContext.start(name, "headoffice", file,
				new ObjectMapper().registerModule(new JavaTimeModule()), request, users, mock(ApplicationModeService.class),
				GeneralSetupService.class, PaymentMethodService.class, AcceptedTicketService.class, HoPaymentMethodUses.class,
				ConventionMethodCodes.class, HoConventionService.class, CopiesDownFeed.class, HoPaymentMethods.class, HoPaymentMethodHistory.class,
				HoPaymentMethodLists.class, HoReceivedPaymentCodes.class, HoPaymentMethodListAPI.class,
				PaymentMethodAPI.class, AcceptedTicketAPI.class);
		list = context.getBean(HoPaymentMethodListAPI.class);
		lists = context.getBean(HoPaymentMethodLists.class);
		api = context.getBean(PaymentMethodAPI.class);
		tickets = context.getBean(AcceptedTicketAPI.class);
		methods = context.getBean(PaymentMethodRepository.class);
		conventions = context.getBean(ConventionRepository.class);
		settings = context.getBean(GeneralSetupRepository.class);
		jdbc = context.getBean(JdbcTemplate.class);
		feed = context.getBean(CopiesDownFeed.class);
	}

	@Override
	public void close() {
		context.close();
	}

	/** The cash, the return voucher, the cheque and a scanned-tickets method, and the four settings of the cards. */
	public HoPaymentBed usual() {
		method("CLIENT_ESPECES", "Espèces", PaymentMethodType.CLIENT_ESPECES, null);
		method("CLIENT_CHEQUE", "Chèque", PaymentMethodType.CLIENT_CHEQUE, null);
		method("RETURN_VOUCHER", "Bon de retour", PaymentMethodType.RETURN_VOUCHER, null);
		method("TR", "Ticket restaurant", null, PaymentMethodBehaviour.SCANNED_TICKETS);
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

	public void setting(String code, String value, ConfigType type) {
		GeneralSetup row = new GeneralSetup();
		row.setCode(code);
		row.setValeur(value);
		row.setConfigType(type);
		settings.save(row);
	}

	public void convention(String code, String... accepted) {
		Convention convention = new Convention();
		convention.setCode(code);
		convention.setName(code);
		convention.setOrganisation(code);
		convention.setStartDate(java.time.LocalDate.now());
		convention.setAcceptedPaymentMethodCodes(new LinkedHashSet<>(Arrays.asList(accepted)));
		conventions.save(convention);
	}

	/** The body the page sends back for a method: its present fields. */
	public PaymentMethod sent(String code) {
		return methods.findByCode(code).get();
	}

	public ResponseEntity<?> update(PaymentMethod sent) {
		return api.update(sent.getId(), sent);
	}

	/** Renames a fixed method, confirmed. */
	public ResponseEntity<?> rename(String code, String newCode) {
		PaymentMethod sent = sent(code);
		sent.setCode(newCode);
		request.setParameter("confirmCodeChange", "true");
		try {
			return update(sent);
		} finally {
			request.removeParameter("confirmCodeChange");
		}
	}

	public ResponseEntity<?> ticket(String method, String issuer, String code) throws Exception {
		AcceptedTicket line = new AcceptedTicket();
		line.setIssuerName(issuer);
		line.setTicketCode(code);
		return tickets.add(sent(method).getId(), line);
	}

	/** A ticket received from a store, paid with this code. */
	public void received(String code, String name, String day) {
		jdbc.update("insert into ho_ticket (store_id, sales_number) values (?, ?)", store("S1").getId(),
				"T" + System.nanoTime());
		jdbc.update("insert into ho_ticket_payment (ticket_id, line_no, payment_method_code, payment_method_name, amount,"
				+ " payment_date) values ((select max(id) from ho_ticket), 1, ?, ?, 10, ?)", code, name,
				java.sql.Timestamp.valueOf(day + " 10:00:00"));
	}

	/** A store of the head office, created once. */
	public Store store(String code) {
		StoreRepository stores = context.getBean(StoreRepository.class);
		return stores.findByCodeIgnoreCase(code).orElseGet(() -> {
			Store store = new Store();
			store.setCode(code);
			store.setName("Store " + code);
			store.setApiKeyHash("hash-" + code);
			return stores.save(store);
		});
	}

	public static Object reason(ResponseEntity<?> answer) {
		return answer.getBody() instanceof Map ? ((Map<?, ?>) answer.getBody()).get("reason") : null;
	}
}
