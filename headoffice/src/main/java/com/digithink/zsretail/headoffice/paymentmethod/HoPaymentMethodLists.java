package com.digithink.zsretail.headoffice.paymentmethod;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Supplier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.enumeration.DataDomain;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.AcceptedTicketRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodService.Refusal;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.paymentmethod.model.HoPaymentMethodList;
import com.digithink.zsretail.headoffice.paymentmethod.repository.HoPaymentMethodListRepository;
import com.digithink.zsretail.headoffice.service.CopiesDownFeed;
import com.digithink.zsretail.headoffice.service.DownDomainProvider;
import com.digithink.zsretail.headoffice.service.StoreTargets;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * 3.12.0 (ZEN): the list of payment methods for the stores, on the copies down PAYMENT_METHODS: one record, the whole list.
 * Nothing leaves before a user validated the list once ({@link #validate}): a head office has the default methods from its first
 * start, and a store that received them would send the ERP codes it does not know. Then every change of a method, of an accepted
 * ticket or of a setting of the cards makes a new version ({@link #publish}), told to the stores in their heartbeat.
 */
@Service
@ConditionalOnInstallation(Installation.PAYMENT_METHOD)
public class HoPaymentMethodLists implements DownDomainProvider {

	private static final Logger log = LoggerFactory.getLogger(HoPaymentMethodLists.class);
	private static final ObjectMapper MAPPER = new ObjectMapper();

	private final PaymentMethodRepository methods;
	private final AcceptedTicketRepository tickets;
	private final GeneralSetupRepository settings;
	private final HoPaymentMethodListRepository lists;
	private final HoPaymentMethodHistory history;
	private final TransactionTemplate transaction;
	/** Looked up at the call: the feed itself collects the providers, this one included. */
	private final Supplier<CopiesDownFeed> stores;

	public HoPaymentMethodLists(PaymentMethodRepository methods, AcceptedTicketRepository tickets,
			GeneralSetupRepository settings, HoPaymentMethodListRepository lists, HoPaymentMethodHistory history,
			ObjectProvider<CopiesDownFeed> stores, PlatformTransactionManager transactions) {
		this.history = history;
		this.methods = methods;
		this.tickets = tickets;
		this.settings = settings;
		this.lists = lists;
		this.stores = stores::getObject;
		this.transaction = new TransactionTemplate(transactions);
	}

	/** The list as the tables hold it now. */
	public PaymentMethodListDTO content() {
		Map<String, String> values = new HashMap<>();
		for (String code : PaymentMethodService.settingCodes()) {
			settings.findByCode(code).ifPresent(row -> values.put(code, row.getValeur()));
		}
		return PaymentMethodListDTO.of(methods.findAll(), tickets.findAll(), values);
	}

	/** What is sent; empty: the list was never validated. */
	public Optional<HoPaymentMethodList> validated() {
		List<HoPaymentMethodList> rows = lists.findAll();
		return rows.isEmpty() ? Optional.empty() : Optional.of(rows.get(0));
	}

	/** The version to announce to a store, null while the list is not validated. */
	public String version() {
		return validated().map(HoPaymentMethodList::getVersion).orElse(null);
	}

	/** One change of the list at a time, in the caller's transaction: what it reads after this is the last list. */
	void lock() {
		stores.get().lockSequence(DataDomain.PAYMENT_METHODS);
	}

	/** A user says the list is ready for the stores; once: a second call changes nothing. */
	public HoPaymentMethodList validate(String user) {
		return transaction.execute(status -> {
			lock();
			Optional<HoPaymentMethodList> present = validated();
			if (present.isPresent()) {
				return present.get();
			}
			for (PaymentMethodType type : new PaymentMethodType[] { PaymentMethodType.CLIENT_ESPECES,
					PaymentMethodType.RETURN_VOUCHER }) {
				Optional<PaymentMethod> method = methods.findByType(type);
				if (!method.isPresent() || !Boolean.TRUE.equals(method.get().getActive())) {
					throw new Refusal("REQUIRED_METHOD", "The list needs an active payment method of the type " + type
							+ ": no store can sell without it.", Collections.singletonMap("type", type.name()));
				}
			}
			HoPaymentMethodList row = new HoPaymentMethodList();
			row.setValidatedAt(LocalDateTime.now());
			row.setValidatedBy(user);
			history.validated(user);
			return announce(row, content().getVersion());
		});
	}

	/**
	 * After a change, in its transaction, once {@link #lock} was taken: the stores are told the new version, when there is one
	 * and the list is validated.
	 */
	void publish() {
		validated().ifPresent(row -> {
			String version = content().getVersion();
			if (!version.equals(row.getVersion())) {
				announce(row, version);
			}
		});
	}

	private HoPaymentMethodList announce(HoPaymentMethodList row, String version) {
		row.setVersion(version);
		row.setChangedAt(LocalDateTime.now());
		stores.get().recordChange(DataDomain.PAYMENT_METHODS, PaymentMethodListDTO.CODE, StoreTargets.all());
		return lists.save(row);
	}

	/** A table changed without the application (a script), or a list of an older version of it: told to the stores. */
	@EventListener(ApplicationReadyEvent.class)
	public void initialise() {
		try {
			transaction.executeWithoutResult(status -> {
				if (validated().isPresent()) {
					lock();
					publish();
				}
			});
		} catch (RuntimeException e) {
			log.warn("The list of payment methods for the stores was not checked at the start ({})", e.getMessage());
		}
	}

	// ─── Copies down ─────────────────────────────────────────────────

	@Override
	public DataDomain getDomain() {
		return DataDomain.PAYMENT_METHODS;
	}

	@Override
	public Map<String, JsonNode> load(Store store, List<String> codes) {
		return codes.contains(PaymentMethodListDTO.CODE) && validated().isPresent()
				? Collections.singletonMap(PaymentMethodListDTO.CODE, MAPPER.valueToTree(content()))
				: Collections.emptyMap();
	}

	@Override
	public Map<String, StoreTargets> currentTargets() {
		return validated().isPresent() ? Collections.singletonMap(PaymentMethodListDTO.CODE, StoreTargets.all())
				: Collections.emptyMap();
	}
}
