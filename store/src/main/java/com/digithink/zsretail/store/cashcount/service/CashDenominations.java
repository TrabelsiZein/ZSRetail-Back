package com.digithink.zsretail.store.cashcount.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.dto.CashDenominationDTO;
import com.digithink.zsretail.core.eventlog.EventCode;
import com.digithink.zsretail.core.eventlog.service.EventLog;
import com.digithink.zsretail.core.eventlog.service.NewEvent;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.service.ActiveCashDenominations;
import com.digithink.zsretail.erp.api.GeneralSetupValueCheck;
import com.digithink.zsretail.store.cashcount.CashCountRefusal;
import com.digithink.zsretail.store.cashcount.model.CashDenomination;
import com.digithink.zsretail.store.cashcount.model.DenominationType;
import com.digithink.zsretail.store.cashcount.repository.CashDenominationRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.11.0 (docs/modules/cash-count.md): the store's notes and coins, and the General setup row CASH_COUNT_INPUT ("Saisie
 * des espèces": TOTAL, the default, or NOTES_AND_COINS), read at each use. NOTES_AND_COINS always has at least one active
 * line: it is not turned on without one, and the last one is not switched off while it is on.
 */
@Service
@Log4j2
public class CashDenominations implements ActiveCashDenominations, GeneralSetupValueCheck {

	public static final String INPUT_INVALID = "CASH_COUNT_INPUT_INVALID";
	public static final String NONE_ACTIVE = "CASH_COUNT_NO_ACTIVE_DENOMINATION";
	public static final String LINE_INVALID = "CASH_DENOMINATION_INVALID";
	public static final String LINE_TWICE = "CASH_DENOMINATION_TWICE";

	/** The list of a new store: {type, value, active}, in its order. */
	private static final Object[][] DEFAULTS = {
			{ DenominationType.NOTE, "50.000", true }, { DenominationType.NOTE, "20.000", true },
			{ DenominationType.NOTE, "10.000", true }, { DenominationType.NOTE, "5.000", true },
			{ DenominationType.COIN, "5.000", true }, { DenominationType.COIN, "2.000", true },
			{ DenominationType.COIN, "1.000", true }, { DenominationType.COIN, "0.500", true },
			{ DenominationType.COIN, "0.200", true }, { DenominationType.COIN, "0.100", true },
			{ DenominationType.COIN, "0.050", true }, { DenominationType.COIN, "0.020", false },
			{ DenominationType.COIN, "0.010", false } };

	/** A line as the list's page sends it, and as it reads it. */
	public static final class Line {
		public String type;
		public BigDecimal value;
		public Boolean active;

		public Line() {
		}

		public Line(String type, BigDecimal value, Boolean active) {
			this.type = type;
			this.value = value;
			this.active = active;
		}
	}

	private final CashDenominationRepository lines;
	private final GeneralSetupRepository setups;

	/** Absent in a test built by hand: no event. */
	@Autowired(required = false)
	private EventLog eventLog;

	public CashDenominations(CashDenominationRepository lines, GeneralSetupRepository setups) {
		this.lines = lines;
		this.setups = setups;
	}

	/** At the start: the default list, only when the table is empty (a list changed by the store is never touched). */
	@EventListener(ApplicationReadyEvent.class)
	@Transactional
	public void fillWhenEmpty() {
		if (lines.count() > 0) {
			return;
		}
		int order = 0;
		for (Object[] line : DEFAULTS) {
			lines.save(new CashDenomination((DenominationType) line[0], new BigDecimal((String) line[1]), (Boolean) line[2],
					++order));
		}
		log.info("Cash count: the default list of notes and coins written ({} lines)", order);
	}

	/** Whether the cash is counted by notes and coins. */
	public boolean inUse() {
		return AppConfigAPI.CASH_COUNT_BY_DENOMINATION.equals(AppConfigAPI.cashCountInput(
				setups.findByCode(AppConfigAPI.CASH_COUNT_INPUT).map(GeneralSetup::getValeur).orElse(null)));
	}

	/** The whole list, the lines switched off too. */
	public List<Line> list() {
		return stored().stream().map(line -> new Line(line.getType().name(), line.getFaceValue(), isActive(line)))
				.collect(Collectors.toList());
	}

	@Override
	public List<CashDenominationDTO> activeDenominations() {
		return stored().stream().filter(CashDenominations::isActive)
				.map(line -> new CashDenominationDTO(line.getType().name(), line.getFaceValue())).collect(Collectors.toList());
	}

	/** Whether this note or coin is, or was, in the list (switched off too: it may have been a moment ago). */
	boolean knows(DenominationType type, BigDecimal value) {
		return stored().stream().anyMatch(line -> line.getType() == type && line.getFaceValue().compareTo(value) == 0);
	}

	/**
	 * The list as the page sends it, in its new order. A line is known by its type and value: one that exists is switched on
	 * or off (active absent: unchanged), a new one is added. A line of the store the page does not send stays as it is,
	 * after the others: nothing is deleted. One event for the whole change, none when nothing changed.
	 */
	@Transactional
	public List<Line> change(List<Line> wanted, String user) {
		Map<String, CashDenomination> before = new LinkedHashMap<>();
		stored().forEach(line -> before.put(key(line.getType(), line.getFaceValue()), line));
		String activeBefore = activeText(before.values());
		String orderBefore = String.join(" ", before.keySet());

		List<String> changes = new ArrayList<>();
		Map<String, CashDenomination> after = new LinkedHashMap<>();
		Map<String, Boolean> switched = new LinkedHashMap<>(); // set only once everything is accepted
		for (Line line : wanted == null ? new ArrayList<Line>() : wanted) {
			DenominationType type = type(line == null ? null : line.type);
			BigDecimal value = line == null ? null : Millimes.value(line.value);
			if (type == null || value == null) {
				throw new CashCountRefusal(LINE_INVALID, "A line of the list is a NOTE or a COIN with a value above 0, 3 decimals"
						+ " at most.", "value", line == null || line.value == null ? "" : line.value.toPlainString());
			}
			String key = key(type, value);
			if (after.containsKey(key)) {
				throw new CashCountRefusal(LINE_TWICE, "The same note or coin is twice in the list: " + key + ".", "value",
						value.toPlainString(), "type", type.name());
			}
			CashDenomination existing = before.get(key);
			if (existing == null) {
				existing = new CashDenomination(type, value, !Boolean.FALSE.equals(line.active), 0);
				existing.setCreatedBy(user);
				changes.add(name(existing) + word(existing, " ajouté") + (isActive(existing) ? "" : word(existing, ", désactivé")));
			} else if (line.active != null && line.active != isActive(existing)) {
				switched.put(key, line.active);
				changes.add(name(existing) + word(existing, line.active ? " activé" : " désactivé"));
			}
			after.put(key, existing);
		}
		before.forEach(after::putIfAbsent);
		if (inUse() && after.entrySet().stream()
				.noneMatch(line -> switched.getOrDefault(line.getKey(), isActive(line.getValue())))) {
			throw noneActive();
		}
		// the order of the lines that were there (an added line alone is not a change of order)
		if (!orderBefore.equals(after.keySet().stream().filter(before::containsKey).collect(Collectors.joining(" ")))) {
			changes.add("ordre changé");
		}
		if (changes.isEmpty()) {
			return list();
		}
		switched.forEach((key, active) -> {
			after.get(key).setActive(active);
			after.get(key).setUpdatedBy(user);
		});
		int order = 0;
		for (CashDenomination line : after.values()) {
			line.setDisplayOrder(++order);
			lines.save(line);
		}
		event(activeBefore, activeText(after.values()), changes);
		return after.values().stream().map(line -> new Line(line.getType().name(), line.getFaceValue(), isActive(line)))
				.collect(Collectors.toList());
	}

	/** General setup: one of the two choices, and NOTES_AND_COINS only with an active line. */
	@Override
	public void check(String code, String value) {
		if (!AppConfigAPI.CASH_COUNT_INPUT.equals(code)) {
			return;
		}
		String wanted = value == null ? "" : value.trim();
		if (!AppConfigAPI.cashCountInput(wanted).equalsIgnoreCase(wanted)) {
			throw new CashCountRefusal(INPUT_INVALID, "'" + wanted + "' is not a choice: "
					+ AppConfigAPI.CASH_COUNT_INPUT_OPTIONS.replace(",", ", ") + ".", "value", wanted);
		}
		if (AppConfigAPI.CASH_COUNT_BY_DENOMINATION.equalsIgnoreCase(wanted) && activeDenominations().isEmpty()) {
			throw noneActive();
		}
	}

	static DenominationType type(Object raw) {
		for (DenominationType type : DenominationType.values()) {
			if (raw != null && type.name().equalsIgnoreCase(raw.toString().trim())) {
				return type;
			}
		}
		return null;
	}

	private static CashCountRefusal noneActive() {
		return new CashCountRefusal(NONE_ACTIVE, "Counting by notes and coins needs at least one active note or coin.");
	}

	private List<CashDenomination> stored() {
		return lines.findAllByOrderByDisplayOrderAscIdAsc();
	}

	private static boolean isActive(CashDenomination line) {
		return !Boolean.FALSE.equals(line.getActive());
	}

	private static String key(DenominationType type, BigDecimal value) {
		return type + ":" + value.setScale(3).toPlainString();
	}

	private static String name(CashDenomination line) {
		return (line.getType() == DenominationType.NOTE ? "Billet " : "Pièce ") + amount(line.getFaceValue());
	}

	/** Un billet désactivé, une pièce désactivée. */
	private static String word(CashDenomination line, String masculine) {
		return line.getType() == DenominationType.NOTE ? masculine : masculine + "e";
	}

	/** 50 as "50", 0.050 as "0,050". */
	private static String amount(BigDecimal value) {
		BigDecimal plain = value.stripTrailingZeros();
		return plain.scale() <= 0 ? plain.toPlainString()
				: String.format(Locale.ROOT, "%.3f", value).replace('.', ',');
	}

	/** The active lines: "Billets 50, 20 ; pièces 5, 0,500". */
	private static String activeText(java.util.Collection<CashDenomination> list) {
		return "Billets " + activeValues(list, DenominationType.NOTE) + " ; pièces "
				+ activeValues(list, DenominationType.COIN);
	}

	private static String activeValues(java.util.Collection<CashDenomination> list, DenominationType type) {
		String values = list.stream().filter(line -> line.getType() == type && isActive(line))
				.map(line -> amount(line.getFaceValue())).collect(Collectors.joining(", "));
		return values.isEmpty() ? "aucun" + (type == DenominationType.COIN ? "e" : "") : values;
	}

	/** Nothing when the event log is off; a mistake is one WARN, never the change's failure. */
	private void event(String before, String after, List<String> changes) {
		if (eventLog == null || !eventLog.stores(EventCode.CASH_DENOMINATIONS_CHANGED)) {
			return;
		}
		try {
			eventLog.write(NewEvent.of(EventCode.CASH_DENOMINATIONS_CHANGED).subject(null, "Billets et pièces")
					.change(before, after).details("Billets et pièces : " + String.join(" ; ", changes) + "."));
		} catch (RuntimeException e) {
			log.warn("Event log: {} not written ({})", EventCode.CASH_DENOMINATIONS_CHANGED, e.toString());
		}
	}
}
