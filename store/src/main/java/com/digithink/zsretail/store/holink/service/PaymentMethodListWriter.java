package com.digithink.zsretail.store.holink.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.beans.BeanUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.ConventionPaymentMethods;
import com.digithink.zsretail.core.convention.service.ConventionMethodCodes;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Method;
import com.digithink.zsretail.core.link.dto.PaymentMethodListDTO.Ticket;
import com.digithink.zsretail.core.model.AcceptedTicket;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.repository.AcceptedTicketRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.PaymentMethodOldCodes;
import com.digithink.zsretail.core.service.PaymentMethodService;
import com.digithink.zsretail.core.service.PaymentMethodUses;
import com.digithink.zsretail.core.service.PromotionService;

/**
 * 3.12.0 (ZEN): the head office's list of payment methods written on a store that already sells
 * (docs/modules/payment-methods-head-office.md, "What the store does"). In the caller's transaction, all or nothing:
 * <ul>
 * <li>a fixed method is found by its type (its code may differ), another one by its code, else (3.14.0) by a code it had before at
 * the head office; the row stays the same, so the past payments keep their method;</li>
 * <li>nothing is ever deleted: a method the list does not have is switched off and its accepted tickets stay exactly as they are;
 * a method of the list takes the head office's tickets, a ticket the list does not have there is switched off;</li>
 * <li>a method used here with another behaviour refuses the list (BEHAVIOUR_USED), unless the head office switched it off: the
 * row then keeps the store's behaviour and is switched off;</li>
 * <li>the settings of the cards and the codes named by the conventions follow.</li>
 * </ul>
 * Everything is read and checked first; only what differs is written, and what it replaces is told ({@link PaymentMethodListTrace}).
 */
@Component
@ConditionalOnInstallation(Installation.PAYMENT_METHODS_FROM_HEAD_OFFICE)
public class PaymentMethodListWriter {

	static final String USER = PromotionService.HEAD_OFFICE_USER;

	/**
	 * The table locked until the list is saved (SQL Server; H2 ignores the hint): a sale that reads a method waits a fraction of a
	 * second instead of meeting half a list, or a deadlock.
	 */
	static final String LOCK = "select max(id) from payment_method with (tablockx)";

	private final PaymentMethodRepository methods;
	private final AcceptedTicketRepository tickets;
	private final PaymentMethodUses uses;
	private final GeneralSetupService settings;
	private final ConventionMethodCodes conventions;
	private final JdbcTemplate jdbc;

	public PaymentMethodListWriter(PaymentMethodRepository methods, AcceptedTicketRepository tickets, PaymentMethodUses uses,
			GeneralSetupService settings, ConventionMethodCodes conventions, JdbcTemplate jdbc) {
		this.methods = methods;
		this.tickets = tickets;
		this.uses = uses;
		this.settings = settings;
		this.conventions = conventions;
		this.jdbc = jdbc;
	}

	/** One method of the list and the store's row for it; row null: a new one. */
	private static final class Match {
		private Method method;
		private PaymentMethod row;

		private Match(Method method, PaymentMethod row) {
			this.method = method;
			this.row = row;
		}

		private boolean renamed() {
			return row != null && !row.getCode().equals(method.getCode());
		}
	}

	/** Writes the list; false: the store already had it as it is. Throws {@link PaymentMethodListRefused}, nothing written. */
	public boolean write(PaymentMethodListDTO list) {
		return apply(list) != null;
	}

	/**
	 * The code of each fixed method of this store, by type (the first row of a type, as the list's match): told to the head
	 * office, which shows the codes its list replaces. A few rows of a small table.
	 */
	public Map<String, String> fixedCodes() {
		Map<String, String> codes = new LinkedHashMap<>();
		methods.findAll().stream().filter(row -> row.getType() != null).sorted(Comparator.comparing(PaymentMethod::getId))
				.forEach(row -> codes.putIfAbsent(row.getType().name(), row.getCode()));
		return codes;
	}

	/**
	 * Writes the list and says what it replaced, before and after; null: the store already had it as it is, nothing written.
	 * Throws {@link PaymentMethodListRefused}, nothing written.
	 */
	public PaymentMethodListTrace apply(PaymentMethodListDTO list) {
		check(list);
		List<PaymentMethod> stored = methods.findAll();
		List<Match> matches = match(list, stored);

		Set<Long> matched = matches.stream().filter(m -> m.row != null).map(m -> m.row.getId()).collect(Collectors.toSet());
		List<PaymentMethod> off = stored.stream().filter(row -> !matched.contains(row.getId()))
				.filter(row -> !Boolean.FALSE.equals(row.getActive())).collect(Collectors.toList());
		List<Match> changed = matches.stream()
				.filter(m -> m.row == null || !itsOwnValues(m.method).equals(PaymentMethodListDTO.copy(m.row, new ArrayList<>())))
				.collect(Collectors.toList());

		List<AcceptedTicket> lines = tickets.findAll();
		Map<String, AcceptedTicket> lineByKey = new LinkedHashMap<>();
		lines.forEach(line -> lineByKey.put(key(line.getPaymentMethodId(), PaymentMethodListDTO.copy(line)), line));
		Set<Long> kept = new HashSet<>();
		for (Match match : matches) {
			for (Ticket ticket : match.method.getTickets()) {
				AcceptedTicket line = match.row == null ? null : lineByKey.get(key(match.row.getId(), ticket));
				if (line != null) {
					kept.add(line.getId());
				}
			}
		}
		// Only under a method of the list: the tickets of a method it does not have are left alone, for the day the store is LOCAL again
		List<AcceptedTicket> linesOff = lines.stream().filter(line -> matched.contains(line.getPaymentMethodId()))
				.filter(line -> !kept.contains(line.getId()) && !Boolean.FALSE.equals(line.getActive()))
				.collect(Collectors.toList());
		boolean ticketsChanged = matches.stream().anyMatch(match -> match.method.getTickets().stream().anyMatch(ticket -> {
			AcceptedTicket line = match.row == null ? null : lineByKey.get(key(match.row.getId(), ticket));
			return line == null || !PaymentMethodListDTO.copy(line).equals(ticket);
		}));
		Map<String, String> newSettings = newSettings(list);
		if (off.isEmpty() && changed.isEmpty() && linesOff.isEmpty() && !ticketsChanged && newSettings.isEmpty()) {
			return null;
		}
		// What is replaced, read before anything is written
		PaymentMethodListTrace trace = new PaymentMethodListTrace();
		off.forEach(row -> trace.switchedOff(row.getCode(), row.getName()));
		for (Match match : changed) {
			if (match.row == null) {
				trace.created(match.method);
			} else {
				trace.changed(PaymentMethodListDTO.copy(match.row, new ArrayList<>()), match.method);
			}
		}
		int linesWritten = (int) matches.stream().flatMap(match -> match.method.getTickets().stream().filter(ticket -> {
			AcceptedTicket line = match.row == null ? null : lineByKey.get(key(match.row.getId(), ticket));
			return line == null || !PaymentMethodListDTO.copy(line).equals(ticket);
		})).count();
		trace.tickets(linesWritten, linesOff.size());
		newSettings.forEach((code, value) -> trace.setting(code, settings.findValueByCode(code), value));

		jdbc.queryForObject(LOCK, Long.class);
		LocalDateTime now = LocalDateTime.now();
		Map<String, String> renamed = new LinkedHashMap<>();
		matches.stream().filter(Match::renamed).forEach(m -> renamed.put(m.row.getCode(), m.method.getCode()));

		off.forEach(row -> {
			row.setActive(false);
			touch(row, now);
		});
		methods.saveAll(off);
		freeTheCodes(matches, stored);
		for (Match match : changed) {
			if (match.row != null) {
				copy(match.method, match.row);
				touch(match.row, now);
				methods.save(match.row);
			}
		}
		linesOff.forEach(line -> {
			line.setActive(false);
			touch(line, now);
		});
		tickets.saveAll(linesOff);
		methods.flush(); // before the new rows: a code freed above may be theirs
		for (Match match : matches) {
			if (match.row == null) {
				PaymentMethod row = new PaymentMethod();
				copy(match.method, row);
				row.setCreatedAt(now);
				row.setCreatedBy(USER);
				match.row = methods.save(row);
			}
			writeTickets(match, lineByKey, now);
		}
		newSettings.forEach(settings::updateValue);
		trace.conventions(conventions.follow(renamed, list.getMethods().stream().map(Method::getCode)
				.collect(Collectors.toList()), USER));
		methods.flush(); // a constraint not respected is known here, the whole list is then undone
		return trace;
	}

	// ─── The checks ──────────────────────────────────────────────────

	private static void check(PaymentMethodListDTO list) {
		Set<String> codes = new HashSet<>();
		Set<String> types = new HashSet<>();
		for (Method method : list.getMethods()) {
			if (ConventionPaymentMethods.key(method.getCode()) == null || method.getName() == null) {
				throw unreadable("a payment method without a code or a name");
			}
			if (method.getType() != null) {
				read(PaymentMethodType.class, method.getType());
			}
			read(PaymentMethodBehaviour.class, method.getBehaviour());
			if (!codes.add(ConventionPaymentMethods.key(method.getCode()))
					|| method.getType() != null && !types.add(method.getType())) {
				throw new PaymentMethodListRefused("DUPLICATE", "Twice the payment method " + method.getCode()
						+ " or its type in the list.", "code", method.getCode());
			}
			for (Ticket ticket : method.getTickets()) {
				if (ticket.getTicketCode() == null || ticket.getIssuerName() == null || ticket.getLayout() == null
						|| !String.valueOf(ticket.getDeductionPercent()).matches("\\d{1,3}(\\.\\d{1,2})?")) {
					throw unreadable("an accepted ticket of " + method.getCode());
				}
			}
		}
		for (PaymentMethodType type : new PaymentMethodType[] { PaymentMethodType.CLIENT_ESPECES,
				PaymentMethodType.RETURN_VOUCHER }) {
			if (list.getMethods().stream().noneMatch(method -> type.name().equals(method.getType()) && method.isActive())) {
				throw new PaymentMethodListRefused("REQUIRED_METHOD", "The list has no active payment method of the type " + type
						+ ".", "type", type.name());
			}
		}
	}

	private static <E extends Enum<E>> E read(Class<E> type, String value) {
		try {
			return Enum.valueOf(type, String.valueOf(value));
		} catch (IllegalArgumentException e) {
			throw unreadable(String.valueOf(value));
		}
	}

	static PaymentMethodListRefused unreadable(String value) {
		return new PaymentMethodListRefused("UNREADABLE", "This version of the store does not know: " + value + ".", "value",
				value);
	}

	private List<Match> match(PaymentMethodListDTO list, List<PaymentMethod> stored) {
		List<Match> matches = new ArrayList<>();
		for (Method method : list.getMethods()) {
			matches.add(new Match(method, stored.stream()
					.filter(row -> method.getType() != null ? row.getType() != null && row.getType().name().equals(method.getType())
							: row.getType() == null && sameCode(row, method))
					.findFirst().orElse(null)));
		}
		matches.stream().filter(match -> match.row == null && match.method.getType() == null)
				.forEach(match -> match.row = byOldCode(match.method, matches, stored));
		for (Match match : matches) {
			for (PaymentMethod row : stored) {
				// A row that gets another code from the list frees this one
				if (sameCode(row, match.method) && matches.stream().noneMatch(other -> other.row == row)) {
					throw new PaymentMethodListRefused("CODE_OTHER_TYPE", "The code " + row.getCode() + " is another payment method"
							+ " in this store (" + row.getName() + ").", "code", row.getCode(), "storeName", row.getName(), "storeType",
							row.getType() == null ? "" : row.getType().name(), "headOfficeType", match.method.getType());
				}
			}
			if (match.row != null) {
				PaymentMethodBehaviour here = PaymentMethodService.behaviour(match.row);
				if (!here.name().equals(match.method.getBehaviour()) && uses.ofMethod(match.row) > 0) {
					if (match.method.isActive()) {
						throw new PaymentMethodListRefused("BEHAVIOUR_USED", "The payment method " + match.row.getCode()
								+ " is already used in this store with another behaviour.", "code", match.row.getCode(), "storeBehaviour",
								here.name(), "headOfficeBehaviour", match.method.getBehaviour());
					}
					// Switched off at the head office: nobody pays with it any more, so its behaviour there does not matter. The
					// store's row keeps its own (its past payments read with it) and is switched off: the head office's way
					// out of this refusal, now that it never deletes a method its stores may know
					match.method = withTheBehaviour(match.method, here);
				}
			}
		}
		return matches;
	}

	/**
	 * 3.14.0: the store's row that still has a code this method had before, null: none. Only a row without a type that no method
	 * of the list has. The last old code first: a store before 3.14.0 that made a second method for it sells with that one.
	 */
	private static PaymentMethod byOldCode(Method method, List<Match> matches, List<PaymentMethod> stored) {
		List<String> oldCodes = method.getOldCodes() == null ? new ArrayList<>() : method.getOldCodes();
		for (int i = oldCodes.size() - 1; i >= 0; i--) {
			String old = oldCodes.get(i);
			PaymentMethod found = stored.stream().filter(row -> row.getType() == null && PaymentMethodOldCodes.same(row.getCode(), old))
					.filter(row -> matches.stream().noneMatch(other -> other.row == row)).findFirst().orElse(null);
			if (found != null) {
				return found;
			}
		}
		return null;
	}

	/** The method of the list with the store's behaviour, and the accepted tickets only where that is scanned tickets. */
	private static Method withTheBehaviour(Method method, PaymentMethodBehaviour here) {
		Method kept = new Method();
		BeanUtils.copyProperties(method, kept);
		kept.setBehaviour(here.name());
		if (here != PaymentMethodBehaviour.SCANNED_TICKETS) {
			kept.setTickets(new ArrayList<>());
		}
		return kept;
	}

	private static boolean sameCode(PaymentMethod row, Method method) {
		return Objects.equals(ConventionPaymentMethods.key(row.getCode()), ConventionPaymentMethods.key(method.getCode()));
	}

	// ─── The writes ──────────────────────────────────────────────────

	/** Two codes exchanged, or a code taken by a row that gets another: every renamed row first leaves its code. */
	private void freeTheCodes(List<Match> matches, List<PaymentMethod> stored) {
		List<Match> renamed = matches.stream().filter(Match::renamed).collect(Collectors.toList());
		boolean taken = matches.stream().anyMatch(match -> stored.stream()
				.anyMatch(row -> row != match.row && sameCode(row, match.method)));
		if (taken) {
			renamed.forEach(match -> {
				match.row.setCode("~" + match.row.getId());
				methods.save(match.row);
			});
			methods.flush();
		}
	}

	/** Without its tickets, compared apart, and its old codes, which the store does not keep: they are no difference. */
	private static Method itsOwnValues(Method method) {
		Method alone = new Method();
		BeanUtils.copyProperties(method, alone);
		alone.setTickets(new ArrayList<>());
		alone.setOldCodes(null);
		return alone;
	}

	private static void copy(Method from, PaymentMethod to) {
		to.setCode(from.getCode());
		to.setName(from.getName());
		to.setDescription(from.getDescription());
		to.setType(from.getType() == null ? null : PaymentMethodType.valueOf(from.getType()));
		to.setBehaviour(PaymentMethodBehaviour.valueOf(from.getBehaviour()));
		to.setDisplayOrder(from.getDisplayOrder());
		to.setActive(from.isActive());
		to.setSendToErp(from.isSendToErp());
		to.setGivesLoyaltyPoints(from.isGivesLoyaltyPoints());
		to.setShowSystemAmountAtCount(from.isShowSystemAmountAtCount() ? true : null);
		to.setRequiresConfirmation(from.isRequiresConfirmation());
		to.setTitleNumberLength(from.getTitleNumberLength());
		to.setAskTitleNumber(from.isAskTitleNumber());
		to.setRequireTitleNumber(from.isRequireTitleNumber());
		to.setRequireDueDate(from.isRequireDueDate());
		to.setRequireDrawerName(from.isRequireDrawerName());
		to.setRequireIssuingBank(from.isRequireIssuingBank());
	}

	private void writeTickets(Match match, Map<String, AcceptedTicket> lineByKey, LocalDateTime now) {
		for (Ticket ticket : match.method.getTickets()) {
			AcceptedTicket line = lineByKey.get(key(match.row.getId(), ticket));
			if (line != null && PaymentMethodListDTO.copy(line).equals(ticket)) {
				continue;
			}
			if (line == null) {
				line = new AcceptedTicket();
				line.setPaymentMethod(match.row);
				line.setCreatedAt(now);
				line.setCreatedBy(USER);
			} else {
				touch(line, now);
			}
			line.setTicketCode(ticket.getTicketCode());
			line.setIssuerName(ticket.getIssuerName());
			line.setDeductionPercent(new BigDecimal(ticket.getDeductionPercent()));
			line.setValidityMonths(ticket.getValidityMonths());
			line.setActive(ticket.isActive());
			line.setLayout(ticket.getLayout());
			tickets.save(line);
		}
	}

	private static String key(Long methodId, Ticket ticket) {
		return methodId + "|" + ticket.getTicketCode() + "|" + ticket.getLayout().getBarcodeLength();
	}

	/** The settings of the cards whose value differs; a row this store does not have is ignored. */
	private Map<String, String> newSettings(PaymentMethodListDTO list) {
		Map<String, String> changes = new LinkedHashMap<>();
		for (String code : PaymentMethodService.settingCodes()) {
			String sent = list.getSettings().get(code);
			if (sent != null && settings.findByCode(code) != null) {
				String here = settings.findValueByCode(code);
				if (!sent.trim().equals(here == null ? "" : here.trim())) {
					changes.put(code, sent.trim());
				}
			}
		}
		return changes;
	}

	private static void touch(_BaseEntity row, LocalDateTime now) {
		row.setUpdatedAt(now);
		row.setUpdatedBy(USER);
	}
}
