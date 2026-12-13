package com.digithink.zsretail.store.holink.repository;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.stereotype.Repository;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.TicketCopyDTO;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.PaymentRepository;
import com.digithink.zsretail.core.repository.ReturnHeaderRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.store.cashmovement.repository.CashMovementRepository;
import com.digithink.zsretail.store.cashmovement.service.CashMovementTotals;
import com.digithink.zsretail.store.holink.dto.SalesDocumentRef;
import com.digithink.zsretail.store.holink.enumeration.SalesCopyType;
import com.digithink.zsretail.store.holink.service.SalesCopyMapper;
import com.digithink.zsretail.store.holink.service.SalesDocumentSource;
import com.digithink.zsretail.store.repository.ScannedTicketPaymentRepository;
import com.digithink.zsretail.store.repository.SessionCashCountRepository;
import com.digithink.zsretail.store.service.ConventionFigures;
import com.digithink.zsretail.store.service.ConventionStatement;
import com.digithink.zsretail.store.service.ScannedTicketsSummary;

/**
 * The store's documents read for the sales copies (tasks 2.1, 2.4): SalesHeader, ReturnHeader, CashierSession and
 * their lines. Read only: the search is a JPQL query through the shared entity manager, the copies are built from the
 * existing repositories' find methods; no selling service and no existing repository is changed. Called in
 * transactions with a timeout (read only for the copies), so a row locked by a long ERP export cannot hold the link
 * thread.
 */
@Repository
@ConditionalOnInstallation(Installation.SALES_TO_HEAD_OFFICE)
public class JpaSalesDocumentSource implements SalesDocumentSource {

	private static final Map<SalesCopyType, String> CHANGED = new EnumMap<>(SalesCopyType.class);

	static {
		CHANGED.put(SalesCopyType.TICKET, changedQuery("SalesHeader", "salesNumber", "salesDate"));
		CHANGED.put(SalesCopyType.RETURN, changedQuery("ReturnHeader", "returnNumber", "returnDate"));
		// Opening date, never empty: a session reopened after it was sent (closing date cleared) is still read
		CHANGED.put(SalesCopyType.SESSION, changedQuery("CashierSession", "sessionNumber", "openedAt"));
	}

	@PersistenceContext
	private EntityManager entityManager;

	private final SalesHeaderRepository salesHeaders;
	private final SalesLineRepository salesLines;
	private final PaymentRepository payments;
	private final ReturnHeaderRepository returnHeaders;
	private final ReturnLineRepository returnLines;
	private final CashierSessionRepository sessions;
	private final SessionCashCountRepository cashCounts;
	private final ScannedTicketPaymentRepository scannedTickets;
	/** 3.2.0, POS machines step 5: the session copy's cash movements in and out. */
	private final CashMovementRepository cashMovements;
	/** 3.6.0, conventions step 6, U1: the names of a ticket's convention card. */
	private final ConventionCardRepository cards;

	/**
	 * 3.7.0, exchange step 2, part 2b: the store's "takes part in the exchanges between stores" switch; on, a return's
	 * copy carries the position of each returned line in its ticket (absent: a store not linked, or tests built by hand).
	 */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.link.ForeignReturnsSwitch foreignReturns;

	/**
	 * 3.7.0, exchange 3c: the store's "accepts the vouchers of the other stores" switch; on, a return's copy carries what
	 * is used of its voucher (absent: a store not linked, or tests built by hand).
	 */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.link.ForeignVouchersSwitch foreignVouchers;

	/** 3.7.0, exchange 2e: the points a return took, for its copy (absent only in tests built by hand). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.repository.LoyaltyTransactionRepository loyaltyTransactions;

	/** 3.7.0, exchange 2e: the member of a return of another store's ticket, by its card (absent in tests built by hand). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.repository.LoyaltyMemberRepository loyaltyMembers;

	/** 3.7.0, sellers B6: the lines' sellers, by code and name, in the copies (absent only in tests built by hand). */
	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.store.seller.service.SellerNames sellerNames;

	public JpaSalesDocumentSource(SalesHeaderRepository salesHeaders, SalesLineRepository salesLines,
			PaymentRepository payments, ReturnHeaderRepository returnHeaders, ReturnLineRepository returnLines,
			CashierSessionRepository sessions, SessionCashCountRepository cashCounts,
			ScannedTicketPaymentRepository scannedTickets, CashMovementRepository cashMovements,
			ConventionCardRepository cards) {
		this.cards = cards;
		this.cashMovements = cashMovements;
		this.salesHeaders = salesHeaders;
		this.salesLines = salesLines;
		this.payments = payments;
		this.returnHeaders = returnHeaders;
		this.returnLines = returnLines;
		this.sessions = sessions;
		this.cashCounts = cashCounts;
		this.scannedTickets = scannedTickets;
	}

	/** Keyset query on (change time, id); the change time is updated_at, or the document date when it is empty. */
	static String changedQuery(String entity, String numberField, String dateField) {
		String changedAt = "coalesce(d.updatedAt, d." + dateField + ")";
		return "select d.id, d." + numberField + ", d." + dateField + ", d.status, " + changedAt + " from " + entity + " d"
				+ " where d." + dateField + " >= :from and " + changedAt + " <= :until"
				+ " and (" + changedAt + " > :afterChangedAt or (" + changedAt + " = :afterChangedAt and d.id > :afterId))"
				+ " order by " + changedAt + ", d.id";
	}

	@Override
	public List<SalesDocumentRef> findChanged(SalesCopyType type, LocalDateTime from, LocalDateTime afterChangedAt,
			long afterId, LocalDateTime until, int limit) {
		List<Object[]> rows = entityManager.createQuery(CHANGED.get(type), Object[].class)
				.setParameter("from", from)
				.setParameter("until", until)
				.setParameter("afterChangedAt", afterChangedAt)
				.setParameter("afterId", afterId)
				.setMaxResults(limit)
				.getResultList();
		List<SalesDocumentRef> refs = new ArrayList<>(rows.size());
		for (Object[] row : rows) {
			Enum<?> status = (Enum<?>) row[3];
			refs.add(new SalesDocumentRef(type, (Long) row[0], (String) row[1], (LocalDateTime) row[2],
					status == null ? null : status.name(), (LocalDateTime) row[4]));
		}
		return refs;
	}

	/**
	 * 3.6.0, conventions step 6, U1: the code and number of a ticket's convention card, read by the card's id (one query
	 * on the primary key, the convention fetched with it); null, and no query, for a ticket without a card. A card is
	 * never deleted (nor its convention while it has cards): not found would be a damaged database, sent without names
	 * rather than holding the ticket back.
	 */
	SalesCopyMapper.CardNames cardNames(SalesHeader ticket) {
		if (ticket == null || ticket.getConventionCardId() == null) {
			return null;
		}
		List<ConventionCard> found = cards.findWithConventionByIdIn(Collections.singleton(ticket.getConventionCardId()));
		if (found.isEmpty()) {
			return new SalesCopyMapper.CardNames(null, null);
		}
		ConventionCard card = found.get(0);
		return new SalesCopyMapper.CardNames(card.getConvention().getCode(), card.getCardNumber());
	}

	/**
	 * 3.6.0, conventions step 5, B2: a ticket's card names with its Relevé figures as sold (ConventionFigures, the
	 * Relevé's own rule, from the lines its copy is built of). Only for a ticket with a benefit (convention_use set): a
	 * ticket without a card, or a card without a benefit, gets no figure (its JSON unchanged). No query of its own.
	 */
	SalesCopyMapper.CardNames ticketCard(SalesHeader ticket, List<SalesLine> lines) {
		SalesCopyMapper.CardNames card = cardNames(ticket);
		if (card == null || ticket.getConventionUse() == null) {
			return card;
		}
		List<ConventionFigures.Line> figuresLines = new ArrayList<>();
		lines.forEach(line -> figuresLines.add(ConventionFigures.line(line)));
		ConventionFigures.Ticket figures = ConventionFigures.of(ticket.getDiscountPercentage(), ticket.getDiscountAmount(),
				figuresLines, Collections.emptyList());
		return card.withFigures(figures.publicAmount, figures.paidAmount);
	}

	/**
	 * B2: a return's card names (its original ticket's) with what it took back of the ticket's Relevé figures: its entry
	 * among the ticket's COMPLETED returns, each the difference of the cumulative amounts to the millime (as the Relevé
	 * nets them). The returns are taken in the order made, so a later return never changes this one's figure (its copy
	 * hash stays). None when the ticket had no benefit or this return took back no counted line (or is not COMPLETED).
	 * Two queries: the original ticket's lines, the returned pieces of its counted lines.
	 */
	SalesCopyMapper.CardNames returnCard(ReturnHeader header) {
		SalesHeader original = header.getOriginalSalesHeader();
		SalesCopyMapper.CardNames card = cardNames(original);
		if (card == null || original.getConventionUse() == null || header.getId() == null) {
			return card;
		}
		List<ConventionFigures.Line> figuresLines = new ArrayList<>();
		List<Long> counted = new ArrayList<>();
		for (SalesLine line : salesLines.findBySalesHeader(original)) {
			ConventionFigures.Line l = ConventionFigures.line(line);
			figuresLines.add(l);
			if (l.counted()) {
				counted.add(line.getId());
			}
		}
		List<ConventionFigures.Piece> pieces = new ArrayList<>();
		for (int i = 0; i < counted.size(); i += ConventionStatement.IDS_PER_QUERY) {
			returnLines.statementReturns(counted.subList(i, Math.min(counted.size(), i + ConventionStatement.IDS_PER_QUERY)),
					TransactionStatus.COMPLETED).forEach(row -> pieces.add(ConventionFigures.piece(row)));
		}
		pieces.sort(Comparator.comparingLong((ConventionFigures.Piece p) -> p.returnId));
		ConventionFigures.Ticket figures = ConventionFigures.of(original.getDiscountPercentage(),
				original.getDiscountAmount(), figuresLines, pieces);
		for (ConventionFigures.Returned returned : figures.returns) {
			if (returned.returnId == header.getId()) {
				return card.withFigures(returned.publicAmount, returned.paidAmount);
			}
		}
		return card;
	}

	/** 3.7.0, sellers B6 (decision 5): the sellers of the return lines' sold lines, filled in one query. */
	private List<ReturnLine> soldSellers(List<ReturnLine> lines) {
		if (sellerNames != null) {
			List<SalesLine> sold = new ArrayList<>();
			lines.forEach(l -> sold.add(l.getOriginalSalesLine()));
			sellerNames.fill(sold);
		}
		return lines;
	}

	/**
	 * 3.7.0, exchange step 2, part 2b: the positions of the original ticket's lines in its copy, only while the store takes
	 * part in the exchanges between stores (one query, the ticket's lines); null otherwise (nothing read, the copy as
	 * before).
	 */
	Map<Long, Integer> positions(ReturnHeader header) {
		if (foreignReturns == null || !foreignReturns.on() || header.getOriginalSalesHeader() == null) {
			return null;
		}
		return SalesCopyMapper.linePositions(salesLines.findBySalesHeader(header.getOriginalSalesHeader()));
	}

	/**
	 * 3.7.0, exchange 2e: the loyalty points the return took (removed, given back), only while the store takes part in
	 * the exchanges between stores and on the return of a ticket with a loyalty card: one query (by the member and the
	 * return; a ticket of another store first finds its member by the card). Otherwise nothing read, the copy as before.
	 */
	void returnPoints(ReturnHeader header, ReturnCopyDTO copy) {
		if (foreignReturns == null || !foreignReturns.on() || loyaltyTransactions == null) {
			return;
		}
		Long memberId = returnMemberId(header);
		if (memberId != null && header.getId() != null) {
			SalesCopyMapper.loyaltyPoints(copy, loyaltyTransactions.pointsOfReturn(memberId, header.getId()));
		}
	}

	/**
	 * 3.7.0, exchange 3c: what is used of the return's voucher now (0 when nothing), only while the store takes part in
	 * the vouchers between stores and on a return with a voucher; otherwise nothing set, the copy as before.
	 */
	void voucherUse(ReturnHeader header, ReturnCopyDTO copy) {
		if (foreignVouchers == null || !foreignVouchers.on() || header.getReturnVoucher() == null) {
			return;
		}
		SalesCopyMapper.voucherUse(copy, header.getReturnVoucher());
	}

	/** The member of the return's ticket: the sale's, or for a ticket of another store the one of its card here. */
	Long returnMemberId(ReturnHeader header) {
		SalesHeader original = header.getOriginalSalesHeader();
		if (original != null) {
			return original.getLoyaltyMember() == null ? null : original.getLoyaltyMember().getId();
		}
		if (header.getOriginalLoyaltyCard() == null || loyaltyMembers == null) {
			return null;
		}
		return loyaltyMembers.findByCardNumber(header.getOriginalLoyaltyCard())
				.map(com.digithink.zsretail.core.model.LoyaltyMember::getId).orElse(null);
	}

	@Override
	public Object loadCopy(SalesCopyType type, Long localId) {
		switch (type) {
			case TICKET:
				return salesHeaders.findById(localId).map(header -> {
					List<SalesLine> lines = salesLines.findBySalesHeader(header);
					if (sellerNames != null) {
						sellerNames.fill(lines); // 3.7.0, sellers B6
					}
					List<com.digithink.zsretail.core.model.Payment> ticketPayments = payments.findBySalesHeader(header);
					TicketCopyDTO copy = SalesCopyMapper.ticket(header, lines, ticketPayments, ticketCard(header, lines));
					// 3.7.0, exchange 3f: the vouchers of its voucher payments (the head office confirms their holds)
					SalesCopyMapper.voucherPayments(copy, ticketPayments, foreignVouchers != null && foreignVouchers.on());
					if (header.getExchangeReturnId() != null) { // 3.7.0, exchange part 1d: the return's number
						copy.setExchangeReturnNumber(returnHeaders.findById(header.getExchangeReturnId())
								.map(ReturnHeader::getReturnNumber).orElse(null));
					}
					return copy;
				}).orElse(null);
			case RETURN:
				return returnHeaders.findById(localId).map(header -> {
					ReturnCopyDTO copy = SalesCopyMapper.returnCopy(header,
							soldSellers(returnLines.findByReturnHeader(header)), returnCard(header), positions(header));
					if (header.getExchangeSalesHeaderId() != null) { // 3.7.0, exchange part 1d: the new ticket's number
						copy.setExchangeSalesNumber(salesHeaders.findById(header.getExchangeSalesHeaderId())
								.map(SalesHeader::getSalesNumber).orElse(null));
					}
					returnPoints(header, copy); // 3.7.0, exchange 2e
					voucherUse(header, copy); // 3.7.0, exchange 3c
					return copy;
				}).orElse(null);
			default:
				return sessions.findById(localId)
						// 3.2.0: with the expected values of its scanned tickets, as the session details read them
						// 3.2.0, step 5: and its cash movements in and out
						.map(session -> SalesCopyMapper.session(session, cashCounts.findByCashierSession(session),
								ScannedTicketsSummary.byMethodCode(scannedTickets.findByCashierSession(session,
										Arrays.asList(TransactionStatus.PENDING, TransactionStatus.CANCELLED))),
								CashMovementTotals.of(cashMovements.findByCashierSessionOrderByMovedAtAsc(session))))
						.orElse(null);
		}
	}
}
