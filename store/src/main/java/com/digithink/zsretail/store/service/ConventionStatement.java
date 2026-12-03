package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.convention.dto.ConventionStatementRowDTO;
import com.digithink.zsretail.core.convention.dto.ConventionStatementTicketDTO;
import com.digithink.zsretail.core.convention.model.Convention;
import com.digithink.zsretail.core.convention.model.ConventionCard;
import com.digithink.zsretail.core.convention.repository.ConventionCardRepository;
import com.digithink.zsretail.core.convention.service.ConventionStatementPeriod;
import com.digithink.zsretail.core.convention.service.ConventionStatementQuery;
import com.digithink.zsretail.core.convention.service.ConventionStatementSource;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;

/**
 * 3.6.0, conventions step 5, part B1 (docs/modules/conventions.md, "The Relevé (part B1, store)"): a store's statement
 * of a convention, read from its own tickets (no usage table). The same at a store that owns its conventions and at a
 * store whose conventions are the head office's (its own sales only). A plain bean on every store, as ConventionUsage:
 * it does nothing until ConventionAPI (the module on) calls it.
 * <p>
 * The tickets: the convention's (sales_header.convention_id), sold (COMPLETED, REFUNDED), with a benefit
 * (convention_use not null), completed in the period; their lines and the returned pieces of the counted ones, read by
 * ids in blocks of 1,000; the figures by {@link ConventionFigures}; summed, sorted and paged here (a store's period of
 * one convention is small: the head office pages in SQL, part B3). Tickets = the limits' uses (convention_use 1).
 */
@Service
public class ConventionStatement implements ConventionStatementSource {

	public static final int IDS_PER_QUERY = 1000;
	static final int MAX_PAGE_SIZE = 100;

	private final SalesHeaderRepository headers;
	private final SalesLineRepository lines;
	private final ReturnLineRepository returnLines;
	private final ConventionCardRepository cards;

	@Autowired
	public ConventionStatement(SalesHeaderRepository headers, SalesLineRepository lines,
			ReturnLineRepository returnLines, ConventionCardRepository cards) {
		this.headers = headers;
		this.lines = lines;
		this.returnLines = returnLines;
		this.cards = cards;
	}

	// ─── The calls ───────────────────────────────────────────────────

	@Override
	@Transactional(readOnly = true)
	public Map<String, Object> statement(Convention convention, ConventionStatementPeriod period,
			ConventionStatementQuery query) {
		refuseHeadOfficeForms(query);
		int page = query.getPage();
		int size = query.getSize();
		Map<Long, ConventionCard> named = new HashMap<>();
		List<ConventionStatementRowDTO> rows = rows(tickets(convention, 0L, period), query.getSearch(), named);
		ConventionStatementRowDTO totals = sum(rows);
		int p = Math.max(0, page);
		int s = Math.max(1, Math.min(size, MAX_PAGE_SIZE));
		int first = (int) Math.min((long) p * s, rows.size());
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("from", period.getFrom().toString());
		result.put("to", period.getTo().toString());
		result.put("content", new ArrayList<>(rows.subList(first, Math.min(rows.size(), first + s))));
		result.put("totalElements", rows.size());
		result.put("totalPages", (rows.size() + s - 1) / s);
		result.put("number", p);
		result.put("size", s);
		result.put("totals", totals(rows.size(), totals));
		return result;
	}

	@Override
	@Transactional(readOnly = true)
	public Map<String, Object> tickets(Convention convention, ConventionCard card, Long storeId,
			ConventionStatementPeriod period, int page, int size) {
		if (storeId != null) {
			throw ConventionStatementQuery.headOfficeOnly("store");
		}
		// One card's tickets of a period are few: not paged at a store (page and size unused)
		List<ConventionStatementTicketDTO> list = new ArrayList<>();
		ConventionStatementRowDTO totals = new ConventionStatementRowDTO();
		for (Sold t : tickets(convention, card.getId(), period)) {
			add(totals, t);
			list.add(dto(t));
		}
		Map<String, Object> result = new LinkedHashMap<>();
		result.put("from", period.getFrom().toString());
		result.put("to", period.getTo().toString());
		result.put("cardNumber", card.getCardNumber());
		if (card.getHolderName() != null) {
			result.put("holderName", card.getHolderName());
		}
		result.put("tickets", list);
		result.put("totals", totals(null, totals));
		return result;
	}

	/**
	 * Part B4, the Excel file: the period read once (as the page), its rows (the search kept) with the page's totals,
	 * then the tickets of those rows' cards, by card number then date; at most {@code limit} of each.
	 */
	@Override
	@Transactional(readOnly = true)
	public void export(Convention convention, ConventionStatementPeriod period, ConventionStatementQuery query,
			int limit, ExportSink sink) {
		refuseHeadOfficeForms(query);
		List<Sold> sold = tickets(convention, 0L, period);
		Map<Long, ConventionCard> named = new HashMap<>();
		List<ConventionStatementRowDTO> rows = rows(sold, query.getSearch(), named);
		Set<Long> kept = new HashSet<>();
		rows.forEach(r -> kept.add(r.getCardId()));
		List<Sold> behind = new ArrayList<>();
		for (Sold t : sold) {
			if (kept.contains(t.cardId)) {
				behind.add(t);
			}
		}
		Function<Sold, String> number = t -> {
			ConventionCard card = t.cardId == null ? null : named.get(t.cardId);
			return card == null || card.getCardNumber() == null ? "" : card.getCardNumber();
		};
		behind.sort(Comparator.comparing(number).thenComparing(t -> t.completedDate,
				Comparator.nullsFirst(Comparator.naturalOrder())).thenComparingLong(t -> t.id));
		sink.begin(false, null, totals(rows.size(), sum(rows)), rows.size(), behind.size());
		for (int i = 0; i < Math.min(limit, rows.size()); i++) {
			sink.row(rows.get(i));
		}
		for (int i = 0; i < Math.min(limit, behind.size()); i++) {
			Sold t = behind.get(i);
			ConventionStatementTicketDTO dto = dto(t);
			ConventionCard card = t.cardId == null ? null : named.get(t.cardId);
			if (card != null) {
				dto.setCardNumber(card.getCardNumber());
				dto.setHolderName(card.getHolderName());
			}
			sink.ticket(dto);
		}
	}

	/** A store answers its own statement by card only (part B3). */
	private static void refuseHeadOfficeForms(ConventionStatementQuery query) {
		if (query.getView() == ConventionStatementQuery.View.STORE) {
			throw ConventionStatementQuery.headOfficeOnly("view");
		}
		if (query.getStoreId() != null) {
			throw ConventionStatementQuery.headOfficeOnly("store");
		}
	}

	/** One row per card, the search kept, by card number; {@code named} gets the cards read. */
	private List<ConventionStatementRowDTO> rows(List<Sold> tickets, String search, Map<Long, ConventionCard> named) {
		Map<Long, ConventionStatementRowDTO> byCard = new LinkedHashMap<>();
		for (Sold t : tickets) {
			ConventionStatementRowDTO row = byCard.computeIfAbsent(t.cardId, id -> {
				ConventionStatementRowDTO r = new ConventionStatementRowDTO();
				r.setCardId(id);
				return r;
			});
			add(row, t);
		}
		List<Long> cardIds = new ArrayList<>();
		byCard.keySet().forEach(id -> {
			if (id != null) {
				cardIds.add(id);
			}
		});
		for (int i = 0; i < cardIds.size(); i += IDS_PER_QUERY) {
			cards.findAllById(cardIds.subList(i, Math.min(cardIds.size(), i + IDS_PER_QUERY)))
					.forEach(c -> named.put(c.getId(), c));
		}
		String text = search == null ? "" : search.trim().toUpperCase(Locale.ROOT);
		List<ConventionStatementRowDTO> rows = new ArrayList<>();
		for (ConventionStatementRowDTO row : byCard.values()) {
			ConventionCard card = row.getCardId() == null ? null : named.get(row.getCardId());
			if (card != null) {
				row.setCardNumber(card.getCardNumber());
				row.setHolderName(card.getHolderName());
			}
			if (text.isEmpty() || contains(row.getCardNumber(), text) || contains(row.getHolderName(), text)) {
				rows.add(row);
			}
		}
		rows.sort(Comparator.comparing(r -> r.getCardNumber() == null ? "" : r.getCardNumber()));
		return rows;
	}

	/** The totals of every row kept (never of a page). */
	private static ConventionStatementRowDTO sum(List<ConventionStatementRowDTO> rows) {
		ConventionStatementRowDTO totals = new ConventionStatementRowDTO();
		for (ConventionStatementRowDTO row : rows) {
			totals.setTickets(totals.getTickets() + row.getTickets());
			totals.setPublicAmount(totals.getPublicAmount().add(row.getPublicAmount()));
			totals.setPaidAmount(totals.getPaidAmount().add(row.getPaidAmount()));
			totals.setDiscountAmount(totals.getDiscountAmount().add(row.getDiscountAmount()));
		}
		return totals;
	}

	/** A ticket behind a row: its figures, returns and net. */
	private static ConventionStatementTicketDTO dto(Sold t) {
		ConventionStatementTicketDTO dto = new ConventionStatementTicketDTO();
		dto.setSalesNumber(t.salesNumber);
		dto.setCompletedDate(t.completedDate);
		dto.setStatus(t.status);
		dto.setCashier(t.cashier);
		dto.setUse(t.use);
		dto.setReturnedInFull(t.figures.returnedInFull);
		dto.setPublicAmount(t.figures.publicAmount);
		dto.setPaidAmount(t.figures.paidAmount);
		dto.setDiscountAmount(t.figures.discountAmount());
		for (ConventionFigures.Returned r : t.figures.returns) {
			ConventionStatementTicketDTO.Returned returned = new ConventionStatementTicketDTO.Returned();
			returned.setReturnNumber(r.returnNumber);
			returned.setReturnDate(r.returnDate);
			returned.setPublicAmount(r.publicAmount);
			returned.setPaidAmount(r.paidAmount);
			dto.getReturns().add(returned);
		}
		dto.setNetPublicAmount(t.figures.netPublicAmount());
		dto.setNetPaidAmount(t.figures.netPaidAmount());
		dto.setNetDiscountAmount(t.figures.netDiscountAmount());
		return dto;
	}

	// ─── The tickets and their figures ───────────────────────────────

	/** A sold ticket of the statement and its figures. */
	static final class Sold {
		long id;
		Long cardId;
		Boolean use;
		LocalDateTime completedDate;
		Double discountPercentage;
		Double discountAmount;
		String salesNumber;
		String status;
		String cashier;
		List<ConventionFigures.Line> lines = new ArrayList<>();
		ConventionFigures.Ticket figures;
	}

	/** The convention's tickets of the period (one card's when cardId is not 0), with their figures. */
	List<Sold> tickets(Convention convention, long cardId, ConventionStatementPeriod period) {
		Map<Long, Sold> sold = new LinkedHashMap<>();
		for (Object[] r : headers.conventionStatementTickets(convention.getId(), cardId, ConventionUsage.SOLD,
				period.start(), period.end())) {
			Sold t = new Sold();
			t.id = ((Number) r[0]).longValue();
			t.cardId = r[1] == null ? null : ((Number) r[1]).longValue();
			t.use = (Boolean) r[2];
			t.completedDate = (LocalDateTime) r[3];
			t.discountPercentage = (Double) r[4];
			t.discountAmount = (Double) r[5];
			t.salesNumber = (String) r[6];
			t.status = r[7] == null ? null : r[7].toString();
			String user = name(r[8], r[9]);
			t.cashier = user != null ? user : name(r[10], r[11]); // the ticket's user, else its session's cashier
			sold.put(t.id, t);
		}
		// Every line of the tickets (the goods give the factor)
		Map<Long, Long> ticketOfLine = new HashMap<>();
		List<Long> countedLines = new ArrayList<>();
		List<Long> ids = new ArrayList<>(sold.keySet());
		for (int i = 0; i < ids.size(); i += IDS_PER_QUERY) {
			for (Object[] r : lines.statementLines(ids.subList(i, Math.min(ids.size(), i + IDS_PER_QUERY)))) {
				Sold t = sold.get(((Number) r[0]).longValue());
				ConventionFigures.Line line = new ConventionFigures.Line(((Number) r[1]).longValue(), (String) r[2],
						(BigDecimal) r[3], (Double) r[4], (Double) r[5], (Double) r[6]);
				t.lines.add(line);
				if (line.counted()) {
					ticketOfLine.put(line.id, t.id);
					countedLines.add(line.id);
				}
			}
		}
		// The returned pieces of the counted lines, whatever the return's date (given back to the period of the sale)
		Map<Long, List<ConventionFigures.Piece>> pieces = new HashMap<>();
		for (int i = 0; i < countedLines.size(); i += IDS_PER_QUERY) {
			for (Object[] r : returnLines.statementReturns(
					countedLines.subList(i, Math.min(countedLines.size(), i + IDS_PER_QUERY)),
					TransactionStatus.COMPLETED)) {
				ConventionFigures.Piece piece = ConventionFigures.piece(r);
				pieces.computeIfAbsent(ticketOfLine.get(piece.lineId), k -> new ArrayList<>()).add(piece);
			}
		}
		List<Sold> result = new ArrayList<>(sold.values());
		for (Sold t : result) {
			List<ConventionFigures.Piece> own = pieces.getOrDefault(t.id, new ArrayList<>());
			own.sort(Comparator.comparingLong((ConventionFigures.Piece piece) -> piece.returnId));
			t.figures = ConventionFigures.of(t.discountPercentage, t.discountAmount, t.lines, own);
		}
		return result;
	}

	/** A ticket's net figures added to a row; its use counted when convention_use is 1. */
	private static void add(ConventionStatementRowDTO row, Sold t) {
		if (Boolean.TRUE.equals(t.use)) {
			row.setTickets(row.getTickets() + 1);
		}
		row.setPublicAmount(row.getPublicAmount().add(t.figures.netPublicAmount()));
		row.setPaidAmount(row.getPaidAmount().add(t.figures.netPaidAmount()));
		row.setDiscountAmount(row.getDiscountAmount().add(t.figures.netDiscountAmount()));
	}

	private static Map<String, Object> totals(Integer cards, ConventionStatementRowDTO sum) {
		Map<String, Object> totals = new LinkedHashMap<>();
		if (cards != null) {
			totals.put("cards", cards);
		}
		totals.put("tickets", sum.getTickets());
		totals.put("publicAmount", sum.getPublicAmount());
		totals.put("paidAmount", sum.getPaidAmount());
		totals.put("discountAmount", sum.getDiscountAmount());
		return totals;
	}

	private static boolean contains(String value, String upperText) {
		return value != null && value.toUpperCase(Locale.ROOT).contains(upperText);
	}

	private static String name(Object fullName, Object username) {
		String full = (String) fullName;
		return full != null && !full.trim().isEmpty() ? full.trim() : (String) username;
	}
}
