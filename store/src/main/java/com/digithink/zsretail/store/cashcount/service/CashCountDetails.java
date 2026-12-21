package com.digithink.zsretail.store.cashcount.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.store.cashcount.CashCountRefusal;
import com.digithink.zsretail.store.cashcount.dto.CountedDenominationDTO;
import com.digithink.zsretail.store.cashcount.model.CashCountDetail;
import com.digithink.zsretail.store.cashcount.model.CashCountStep;
import com.digithink.zsretail.store.cashcount.model.DenominationType;
import com.digithink.zsretail.store.cashcount.repository.CashCountDetailRepository;
import com.digithink.zsretail.store.cashierchange.dto.SessionCashiersDTO;
import com.digithink.zsretail.store.cashierchange.model.CashierChange;

/**
 * 3.11.0 (docs/modules/cash-count.md): the notes and coins of a cash count. The amount counted is sent and kept as before;
 * the detail comes beside it, is checked to add up to it to the millime ({@link #check}, before anything is written) and
 * saved in the caller's transaction. No detail (a till not reloaded), or the store counting a total: nothing here.
 */
@Service
public class CashCountDetails {

	public static final String INVALID = "CASH_COUNT_DETAIL_INVALID";
	public static final String TOTAL_DIFFERS = "CASH_COUNT_DETAIL_TOTAL_DIFFERS";

	/** In the session's details: {closing, finalClosing}, each absent without a detail; the whole absent without either. */
	public static final String SHOWN = "cashCountDetail";

	private static final int MAX_QUANTITY = 999_999;

	/** A detail checked, ready to be saved. */
	public static final class Checked {
		private final List<Object[]> lines = new ArrayList<>(); // {type, value, quantity}
	}

	private final CashCountDetailRepository details;
	private final CashDenominations denominations;

	public CashCountDetails(CashCountDetailRepository details, CashDenominations denominations) {
		this.details = details;
		this.denominations = denominations;
	}

	/**
	 * The detail as the request gave it, [{type: NOTE | COIN, value, quantity}], against the cash counted; null when there is
	 * none to keep: nothing sent, or the store counts a total (what was sent is then not read). Refused:
	 * CASH_COUNT_DETAIL_INVALID (not such a list, a note or coin the store never had, one twice, a quantity that is not a
	 * whole number from 0), CASH_COUNT_DETAIL_TOTAL_DIFFERS. A line of 0 is accepted and not kept.
	 */
	public Checked check(Object raw, double counted) {
		if (raw == null || raw instanceof List && ((List<?>) raw).isEmpty() || !denominations.inUse()) {
			return null;
		}
		if (!(raw instanceof List)) {
			throw invalid("a list is expected");
		}
		Checked checked = new Checked();
		Set<String> seen = new HashSet<>();
		long total = 0;
		for (Object entry : (List<?>) raw) {
			Map<?, ?> line = entry instanceof Map ? (Map<?, ?>) entry : java.util.Collections.emptyMap();
			DenominationType type = CashDenominations.type(line.get("type"));
			BigDecimal value = Millimes.value(line.get("value"));
			if (type == null || value == null || !denominations.knows(type, value)) {
				throw invalid("not a note or coin of this store: " + line.get("type") + " " + line.get("value"));
			}
			if (!seen.add(type + ":" + value)) {
				throw invalid(type + " " + value.toPlainString() + " is there twice");
			}
			int quantity = quantity(line.get("quantity"));
			if (quantity > 0) {
				checked.lines.add(new Object[] { type, value, quantity });
				total += Millimes.of(value) * quantity;
			}
		}
		if (total != Millimes.of(counted)) {
			String detail = BigDecimal.valueOf(total, 3).toPlainString();
			String cash = BigDecimal.valueOf(Millimes.of(counted), 3).toPlainString();
			throw new CashCountRefusal(TOTAL_DIFFERS, "The notes and coins add up to " + detail + ", the cash counted is " + cash
					+ ".", "detail", detail, "counted", cash);
		}
		return checked;
	}

	/** Saves what was counted at this change of cashier, its line just written; nothing for null. */
	public void saveChange(CashierChange change, Checked checked) {
		if (checked != null) {
			checked.lines.forEach(line -> details.save(CashCountDetail.change(change, (DenominationType) line[0],
					(BigDecimal) line[1], (Integer) line[2])));
		}
	}

	/** Saves what the cashier counted at the closing; nothing for null. */
	public void saveClosing(CashierSession session, Checked checked) {
		if (checked != null) {
			checked.lines.forEach(line -> details.save(CashCountDetail.closing(session, (DenominationType) line[0],
					(BigDecimal) line[1], (Integer) line[2])));
		}
	}

	/** Saves what the responsible counted at the final closing; nothing for null. */
	public void saveFinalClosing(CashierSession session, Checked checked) {
		if (checked != null) {
			checked.lines.forEach(line -> details.save(CashCountDetail.finalClosing(session, (DenominationType) line[0],
					(BigDecimal) line[1], (Integer) line[2])));
		}
	}

	/**
	 * The session's details: the notes and coins of the closing and of the final closing ({@link #SHOWN}), and those of each
	 * change on its line. With every amount: SessionAmounts takes them off for who may not see them. A count without a detail
	 * adds nothing.
	 */
	public void show(Map<String, Object> response, Long sessionId, SessionCashiersDTO cashiers) {
		Map<String, List<CountedDenominationDTO>> closings = new LinkedHashMap<>();
		Map<Long, List<CountedDenominationDTO>> changes = new LinkedHashMap<>();
		for (CashCountDetail line : details.findBySessionIdOrderByIdAsc(sessionId)) {
			(line.getStep() == CashCountStep.CHANGE
					? changes.computeIfAbsent(line.getCashierChange().getId(), id -> new ArrayList<>())
					: closings.computeIfAbsent(line.getStep() == CashCountStep.CLOSING ? "closing" : "finalClosing",
							step -> new ArrayList<>())).add(new CountedDenominationDTO(line));
		}
		if (!closings.isEmpty()) {
			response.put(SHOWN, closings);
		}
		if (cashiers != null && cashiers.getChanges() != null) {
			cashiers.getChanges().forEach(change -> change.setCashCountDetail(changes.get(change.getId())));
		}
	}

	private static int quantity(Object raw) {
		BigDecimal number = Millimes.number(raw);
		if (number == null || number.signum() < 0 || number.compareTo(BigDecimal.valueOf(MAX_QUANTITY)) > 0
				|| number.stripTrailingZeros().scale() > 0) {
			throw invalid("the quantity " + raw + " is not a whole number from 0 to " + MAX_QUANTITY);
		}
		return number.intValueExact();
	}

	private static CashCountRefusal invalid(String why) {
		return new CashCountRefusal(INVALID, "The notes and coins of the count cannot be read: " + why + ".");
	}
}
