package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.store.eventlog.TillEvents;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyType;
import com.digithink.zsretail.store.holink.service.ForeignReturns;
import com.digithink.zsretail.store.holink.service.SalesCopyMapper;
import com.digithink.zsretail.store.holink.service.SalesDocumentSource;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 2, part 2d (docs/roadmap/exchange.md): while the store takes part in the exchanges between stores,
 * it protects its own tickets, which another store may have taken back meanwhile.
 * <ul>
 * <li>Every return or exchange of its own ticket makes call 2 (POST /ho/returns/live) as its last step before the commit
 * ({@link #confirm}): the head office counts what the other stores returned and refuses over what is left; the same call
 * saves this store's return at once. Refused over what is left (FOREIGN_RETURN_OVER): an {@link ExchangeRefusal} (409),
 * everything rolls back. Any other outcome (the head office offline or too slow, another refusal, a copy not accepted):
 * lenient, the return goes on as before 2d, its copy leaves with the scheduled push, and one event RETURN_NOT_CHECKED
 * says so.</li>
 * <li>The return screen's lookup of its own ticket asks call 1 once ({@link #elsewhere}): what the other stores returned
 * of each line. No answer: the local figures only.</li>
 * </ul>
 * Switch off ({@link ForeignReturns#on()}): no call and no query. The calls use the convention question's short timeouts
 * (1 s, 2 s), so the cashier does not wait. Only in a store that copies its sales to the head office (its tickets are
 * there for the other stores to take back).
 */
@Service
@ConditionalOnInstallation(Installation.SALES_TO_HEAD_OFFICE)
@Log4j2
public class OwnReturnGuard {

	/** The head office's refusal over what is left of a line (part 2b), the one that stops a return of an own ticket. */
	public static final String RETURN_OVER = "FOREIGN_RETURN_OVER";

	@Autowired
	private ForeignReturns foreignReturns;

	@Autowired
	private HeadOfficeClient headOfficeClient;

	@Autowired
	private SalesDocumentSource salesDocumentSource;

	@Autowired(required = false)
	private TillEvents tillEvents;

	/** The switch, read at each question (a cached flag, saved from the heartbeat). */
	public boolean on() {
		return foreignReturns.on();
	}

	// ─── Call 2: the return of an own ticket ────────────────────────

	/**
	 * The last step of a return (or an exchange's return) of this store's own ticket, in its transaction: call 2. Refused
	 * over what is left: an {@link ExchangeRefusal} 409 FOREIGN_RETURN_OVER (the stores that returned the line in its
	 * params "stores" when the head office names them), which rolls the return back. Otherwise the return goes on.
	 * Switch off, or a return of another store's ticket (part 2c confirms those): nothing.
	 */
	public void confirm(ReturnHeader returned) {
		if (returned == null || returned.getOriginalSalesHeader() == null || !on()) {
			return;
		}
		LiveAnswer<SalesCopyResultDTO> answer;
		try {
			Object copy = salesDocumentSource.loadCopy(SalesCopyType.RETURN, returned.getId());
			if (!(copy instanceof ReturnCopyDTO)) {
				notChecked(returned, "copie du retour introuvable");
				return;
			}
			answer = headOfficeClient.ownReturn((ReturnCopyDTO) copy);
		} catch (RuntimeException e) {
			log.warn("Return {}: call 2 not made ({})", returned.getReturnNumber(), e.toString());
			notChecked(returned, "appel au siège impossible");
			return;
		}
		if (answer.isOk()) {
			if (answer.getBody().isAccepted()) {
				log.info("Return {} of own ticket {} checked and saved by the head office", returned.getReturnNumber(),
						returned.getOriginalSalesHeader().getSalesNumber());
				return;
			}
			notChecked(returned, "copie non acceptée par le siège"
					+ (answer.getBody().getMessage() == null ? "" : " (" + answer.getBody().getMessage() + ")"));
			return;
		}
		if (answer.isAnswered() && RETURN_OVER.equals(answer.getCode())) {
			throw new ExchangeRefusal(409, RETURN_OVER, answer.getError() == null
					? "Another store already returned part of this ticket" : answer.getError(), answer.getParams());
		}
		notChecked(returned, !answer.isAnswered() ? "le siège ne répond pas"
				: "refus du siège " + (answer.getCode() == null ? String.valueOf(answer.getStatus()) : answer.getCode()));
	}

	private void notChecked(ReturnHeader returned, String reason) {
		log.warn("Return {} of own ticket {} goes on without the head office's check: {}", returned.getReturnNumber(),
				returned.getOriginalSalesHeader().getSalesNumber(), reason);
		if (tillEvents != null) {
			tillEvents.returnNotChecked(returned, reason);
		}
	}

	// ─── Call 1: the lookup of an own ticket ────────────────────────

	/**
	 * What the other stores returned of each line of this store's own ticket, by the line's id: one call 1. Null when the
	 * switch is off (nothing asked, nothing read), when the head office does not answer or refuses, or when the ticket it
	 * answers is not this store's (not pushed yet): the local figures only. A line whose item differs from the head
	 * office's line at its position is left out.
	 */
	public Map<Long, List<ForeignTicketDTO.Returned>> elsewhere(SalesHeader ticket, List<SalesLine> lines) {
		if (ticket == null || !on()) {
			return null;
		}
		LiveAnswer<ForeignTicketDTO> answer = headOfficeClient.ownTicket(ticket.getSalesNumber());
		if (!answer.isOk()) {
			log.info("Ticket {}: the other stores' returns not known ({}), the local figures only", ticket.getSalesNumber(),
					answer.isAnswered() ? answer.getCode() : answer.getMessage());
			return null;
		}
		String own = headOfficeClient.readStoreCode();
		ForeignTicketDTO found = answer.getBody();
		if (own == null || !own.equals(found.getStoreCode())) {
			return null;
		}
		Map<Integer, ForeignTicketDTO.Line> byNo = new HashMap<>();
		for (ForeignTicketDTO.Line line : found.getLines()) {
			if (line.getLineNo() != null) {
				byNo.put(line.getLineNo(), line);
			}
		}
		Map<Long, List<ForeignTicketDTO.Returned>> result = new LinkedHashMap<>();
		Map<Long, SalesLine> byId = new HashMap<>();
		lines.forEach(line -> byId.put(line.getId(), line));
		SalesCopyMapper.linePositions(lines).forEach((id, lineNo) -> {
			ForeignTicketDTO.Line remote = byNo.get(lineNo);
			SalesLine local = byId.get(id);
			if (remote == null || local == null || local.getItem() == null
					|| !local.getItem().getItemCode().equals(remote.getItemCode())) {
				return;
			}
			List<ForeignTicketDTO.Returned> others = new ArrayList<>();
			for (ForeignTicketDTO.Returned by : remote.getReturnedBy()) {
				if (by.getStoreCode() != null && !own.equals(by.getStoreCode()) && by.getQuantity() != null
						&& by.getQuantity().signum() > 0) {
					others.add(by);
				}
			}
			if (!others.isEmpty()) {
				result.put(id, others);
			}
		});
		return result;
	}

	/** The sum of the other stores' quantities of a line. */
	public static BigDecimal total(List<ForeignTicketDTO.Returned> others) {
		BigDecimal sum = BigDecimal.ZERO;
		if (others != null) {
			for (ForeignTicketDTO.Returned by : others) {
				sum = sum.add(by.getQuantity());
			}
		}
		return sum;
	}
}
