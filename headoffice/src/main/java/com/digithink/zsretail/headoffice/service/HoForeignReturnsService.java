package com.digithink.zsretail.headoffice.service;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.ReturnLineCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.model.enumeration.LoyaltyTransactionType;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.headoffice.model.HoTicket;
import com.digithink.zsretail.headoffice.model.HoTicketLine;
import com.digithink.zsretail.headoffice.model.Store;
import com.digithink.zsretail.headoffice.repository.HoReturnRepository;
import com.digithink.zsretail.headoffice.repository.HoTicketRepository;
import com.digithink.zsretail.headoffice.repository.StoreRepository;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 2, part 2b (docs/roadmap/exchange.md "Part 2b"): the head office as the authority on what is left
 * to return of a ticket, for the exchanges between stores. Both calls come from a store (its key, /ho/** chain), only a
 * store taking part (ho_store.foreign_returns) is answered.
 * <ul>
 * <li>{@link #ticket}: a ticket found by its number alone (the selling store unknown to the asking one), with what is
 * already returned of each line, every store's returns counted. Refused: the asking store not taking part (403
 * {@value #STORE_OFF}), no copy with that number (404 {@value #TICKET_UNKNOWN}: unknown, or not pushed yet), several
 * (409 {@value #TICKET_AMBIGUOUS}: never one picked), the selling store not taking part (403 {@value #TICKET_STORE_OFF}).</li>
 * <li>{@link #liveReturn}: a return copy saved at once, after the ticket's row is locked and its quantities counted
 * again: two returns of the last unit, one passes, the other 409 {@value #RETURN_OVER}. Saved by the push's upsert
 * ((store, return number)), so a repeat or the later push only updates it. The store's own ticket not at the head office
 * yet: saved without a check (the store checked it); another store's: 404.</li>
 * </ul>
 */
@Service
@ConditionalOnInstallation(Installation.HEAD_OFFICE)
@Log4j2
public class HoForeignReturnsService {

	/** The asking store does not take part in the exchanges between stores. */
	public static final String STORE_OFF = "FOREIGN_RETURNS_OFF";
	/** No ticket copy with this number (unknown, or not pushed yet by its store). */
	public static final String TICKET_UNKNOWN = "FOREIGN_TICKET_UNKNOWN";
	/** More than one store has a ticket with this number: none is picked. */
	public static final String TICKET_AMBIGUOUS = "FOREIGN_TICKET_AMBIGUOUS";
	/** The store that sold the ticket does not take part. */
	public static final String TICKET_STORE_OFF = "FOREIGN_TICKET_STORE_OFF";
	/** A line takes back more than is left of its ticket line. */
	public static final String RETURN_OVER = "FOREIGN_RETURN_OVER";
	/** A line names no line of the ticket (a line number it does not have, or another item). */
	public static final String RETURN_LINE_UNKNOWN = "FOREIGN_RETURN_LINE_UNKNOWN";
	/** The copy misses a field the head office needs. */
	public static final String RETURN_INVALID = "FOREIGN_RETURN_INVALID";

	private static final String COMPLETED = "COMPLETED";

	private final HoTicketRepository tickets;
	private final HoReturnRepository returns;
	private final StoreRepository stores;
	private final SalesCopyReceiver receiver;

	// 3.7.0, exchange 2e: the card's member and the ticket's loyalty movements (absent in tests built by hand: none read)

	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.core.repository.LoyaltyMemberRepository members;

	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.headoffice.repository.HoLoyaltyAliasRepository aliases;

	@org.springframework.beans.factory.annotation.Autowired(required = false)
	private com.digithink.zsretail.headoffice.repository.HoLoyaltyMovementRepository movements;

	public HoForeignReturnsService(HoTicketRepository tickets, HoReturnRepository returns, StoreRepository stores,
			SalesCopyReceiver receiver) {
		this.tickets = tickets;
		this.returns = returns;
		this.stores = stores;
		this.receiver = receiver;
	}

	/** Call 1, GET /ho/tickets/{number}: the ticket, its store, its lines and what is left of each. */
	@Transactional(readOnly = true)
	public ForeignTicketDTO ticket(Store asking, String number) {
		takesPart(asking);
		String salesNumber = number == null ? "" : number.trim();
		List<HoTicket> found = salesNumber.isEmpty() ? new ArrayList<>() : tickets.findAllBySalesNumber(salesNumber);
		if (found.isEmpty()) {
			throw new ForeignReturnRefusal(404, TICKET_UNKNOWN, "No ticket " + salesNumber + " at the head office",
					params("salesNumber", salesNumber));
		}
		// 3.7.0, exchange 2d: the asking store's own ticket wins (its return screen asks for its own tickets)
		List<HoTicket> own = found.stream().filter(t -> t.getStore() != null && asking.getId() != null
				&& asking.getId().equals(t.getStore().getId())).collect(Collectors.toList());
		if (own.size() == 1) {
			found = own;
		}
		if (found.size() > 1) {
			List<String> codes = found.stream().map(t -> t.getStore().getCode()).sorted().collect(Collectors.toList());
			Map<String, Object> params = params("salesNumber", salesNumber);
			params.put("stores", codes);
			throw new ForeignReturnRefusal(409, TICKET_AMBIGUOUS,
					"Ticket " + salesNumber + " is known in " + codes.size() + " stores " + codes, params);
		}
		HoTicket ticket = found.get(0);
		Store selling = ticket.getStore();
		sellingTakesPart(selling);
		ReturnedQuantities quantities = returned(ticket, selling, null, null);
		ForeignTicketDTO dto = answer(ticket, selling, quantities, storesOf(quantities));
		dto.setLoyalty(loyalty(ticket, selling));
		return dto;
	}

	// ─── 3.7.0, exchange 2e: the loyalty of a ticket with a card ────

	/**
	 * The ticket's loyalty figures for the store giving it back: its points as copied, its earn base, the programme of its
	 * EARNED movement, and what its earlier returns took, store by store. A return's points are those its copy carried
	 * (sent live by call 2, or by the push); a return whose copy did not carry them (a store not taking part then, a copy
	 * of before 2e) or that is not here yet counts its movements (ho_loyalty_movement, by the ticket's number on its
	 * member). Null for a ticket without a card. Two queries, the card's member, the stores' names.
	 */
	private ForeignTicketDTO.Loyalty loyalty(HoTicket ticket, Store selling) {
		if (blank(ticket.getLoyaltyCardNumber())) {
			return null;
		}
		List<Object[]> points = returns.returnedPoints(ticket.getSalesNumber(), selling.getId(), selling.getCode());
		java.util.Set<Long> memberIds = new java.util.LinkedHashSet<>();
		if (members != null) {
			members.findByCardNumber(ticket.getLoyaltyCardNumber()).ifPresent(member -> memberIds.add(member.getId()));
		}
		if (aliases != null) {
			aliases.findByCardNumber(ticket.getLoyaltyCardNumber()).ifPresent(alias -> memberIds.add(alias.getMemberId()));
		}
		List<Object[]> moved = memberIds.isEmpty() || movements == null ? new ArrayList<>()
				: movements.ofTicket(memberIds, ticket.getSalesNumber());

		ForeignTicketDTO.Loyalty loyalty = new ForeignTicketDTO.Loyalty();
		loyalty.setCardNumber(ticket.getLoyaltyCardNumber());
		loyalty.setMemberName(ticket.getLoyaltyMemberName());
		loyalty.setPointsEarned(ticket.getLoyaltyPointsEarned());
		loyalty.setPointsRedeemed(ticket.getLoyaltyPointsRedeemed());
		loyalty.setDeductionAmount(ticket.getLoyaltyDeductionAmount());
		loyalty.setEarnBase(ticket.getLoyaltyEarnBase());
		loyalty.setProgramCode(programCode(moved, selling.getId()));
		Map<Long, int[]> taken = takenByStore(points, moved);
		Map<Long, Store> named = new LinkedHashMap<>();
		if (!taken.isEmpty()) {
			stores.findAllById(taken.keySet()).forEach(store -> named.put(store.getId(), store));
		}
		taken.forEach((storeId, sums) -> {
			Store store = named.get(storeId);
			ForeignTicketDTO.LoyaltyReturned by = new ForeignTicketDTO.LoyaltyReturned();
			by.setStoreCode(store == null ? null : store.getCode());
			by.setStoreName(store == null ? null : store.getName());
			by.setPointsReversed(sums[0]);
			by.setPointsGivenBack(sums[1]);
			loyalty.getReturnedBy().add(by);
		});
		return loyalty;
	}

	/**
	 * Pure: what the earlier returns of a ticket took, by store id: {points removed, points given back}, only the stores
	 * whose returns took something. {@code points}: the returns' copies [store id, return number, removed, given back];
	 * {@code moved}: the ticket's movements [store id, return number, type, points, delta, programme code]. Each return
	 * (store and number) counts its copy's points when the copy has them, else its movements' (REVERSED: removed; ADJUSTED
	 * that added: given back), so a return is never counted twice.
	 */
	static Map<Long, int[]> takenByStore(List<Object[]> points, List<Object[]> moved) {
		Map<String, Integer[]> copied = new LinkedHashMap<>();
		Map<String, Long> storeOf = new LinkedHashMap<>();
		for (Object[] row : points) {
			String key = row[0] + "|" + row[1];
			copied.put(key, new Integer[] { (Integer) row[2], (Integer) row[3] });
			storeOf.put(key, row[0] == null ? null : ((Number) row[0]).longValue());
		}
		Map<String, int[]> counted = new LinkedHashMap<>();
		for (Object[] row : moved) {
			if (row[1] == null) {
				continue; // the sale's own movements (EARNED, REDEEMED)
			}
			String key = row[0] + "|" + row[1];
			storeOf.putIfAbsent(key, row[0] == null ? null : ((Number) row[0]).longValue());
			int[] sums = counted.computeIfAbsent(key, k -> new int[2]);
			int amount = row[3] == null ? 0 : Math.abs(((Number) row[3]).intValue());
			if (row[2] == LoyaltyTransactionType.REVERSED) {
				sums[0] += amount;
			} else if (row[2] == LoyaltyTransactionType.ADJUSTED && row[4] != null && ((Number) row[4]).intValue() > 0) {
				sums[1] += amount;
			}
		}
		Map<Long, int[]> byStore = new LinkedHashMap<>();
		storeOf.forEach((key, storeId) -> {
			Integer[] copy = copied.get(key);
			int[] count = counted.getOrDefault(key, new int[2]);
			int removed = copy != null && copy[0] != null ? copy[0] : count[0];
			int givenBack = copy != null && copy[1] != null ? copy[1] : count[1];
			if (storeId != null && (removed > 0 || givenBack > 0)) {
				int[] sums = byStore.computeIfAbsent(storeId, id -> new int[2]);
				sums[0] += removed;
				sums[1] += givenBack;
			}
		});
		return byStore;
	}

	/** Pure: the programme code of the selling store's EARNED movement of the ticket; null when not received yet. */
	static String programCode(List<Object[]> moved, Long sellingId) {
		for (Object[] row : moved) {
			if (row[1] == null && row[2] == LoyaltyTransactionType.EARNED && row[0] != null
					&& ((Number) row[0]).longValue() == sellingId && row[5] != null) {
				return (String) row[5];
			}
		}
		return null;
	}

	/** Call 2, POST /ho/returns/live: the return copy, checked against the ticket locked, then saved. */
	@Transactional
	public SalesCopyResultDTO liveReturn(Store asking, ReturnCopyDTO copy) {
		takesPart(asking);
		if (copy == null || blank(copy.getReturnNumber()) || blank(copy.getOriginalSalesNumber())) {
			throw new ForeignReturnRefusal(400, RETURN_INVALID, "returnNumber and originalSalesNumber are required");
		}
		String sellingCode = copy.getOriginalStoreCode();
		boolean foreign = !blank(sellingCode) && !sellingCode.trim().equalsIgnoreCase(asking.getCode());
		Store selling = asking;
		if (foreign) {
			selling = stores.findByCodeIgnoreCase(sellingCode.trim()).orElseThrow(() -> new ForeignReturnRefusal(404,
					TICKET_UNKNOWN, "No store " + sellingCode.trim(), params("salesNumber", copy.getOriginalSalesNumber())));
			sellingTakesPart(selling);
		}
		Long sellingId = selling.getId();
		HoTicket ticket = tickets.findByStoreIdAndSalesNumber(sellingId, copy.getOriginalSalesNumber().trim())
				.flatMap(found -> tickets.lockById(found.getId())).orElse(null);
		if (ticket == null && foreign) {
			throw new ForeignReturnRefusal(404, TICKET_UNKNOWN, "No ticket " + copy.getOriginalSalesNumber() + " of store "
					+ selling.getCode() + " at the head office", params("salesNumber", copy.getOriginalSalesNumber()));
		}
		if (ticket != null && COMPLETED.equals(copy.getStatus())) {
			check(copy, foreign, returned(ticket, selling, asking.getId(), copy.getReturnNumber()), asking);
		}
		try {
			receiver.saveReturn(asking, copy);
		} catch (IllegalArgumentException e) {
			throw new ForeignReturnRefusal(400, RETURN_INVALID, e.getMessage());
		}
		log.info("Head office: live return '{}' of store '{}' saved (ticket '{}' of store '{}'{})", copy.getReturnNumber(),
				asking.getCode(), copy.getOriginalSalesNumber(), selling.getCode(),
				ticket == null ? ", not at the head office yet: not checked" : "");
		return SalesCopyResultDTO.accepted(copy.getReturnNumber());
	}

	/** Every line within what is left of its ticket line; a line of another store's ticket names its line. */
	private void check(ReturnCopyDTO copy, boolean foreign, ReturnedQuantities quantities, Store asking) {
		Map<Integer, BigDecimal> asked = new LinkedHashMap<>();
		int position = 0;
		for (ReturnLineCopyDTO line : copy.getLines() == null ? new ArrayList<ReturnLineCopyDTO>() : copy.getLines()) {
			position++;
			if (line == null || line.getQuantity() == null || line.getQuantity().signum() <= 0) {
				continue; // the upsert refuses a line without its quantity
			}
			Integer lineNo = line.getOriginalLineNo();
			if (lineNo == null && foreign) {
				throw new ForeignReturnRefusal(400, RETURN_INVALID,
						"line " + position + ": originalLineNo is required on another store's ticket");
			}
			if (lineNo != null) {
				HoTicketLine sold = quantities.lines().get(lineNo);
				if (sold == null || line.getItemCode() == null || !line.getItemCode().equals(sold.getItemCode())) {
					throw lineUnknown(position, line);
				}
				asked.merge(lineNo, line.getQuantity(), BigDecimal::add);
			} else {
				spread(asked, quantities, position, line);
			}
		}
		for (Map.Entry<Integer, BigDecimal> entry : asked.entrySet()) {
			BigDecimal left = quantities.remaining(entry.getKey());
			if (entry.getValue().compareTo(left) > 0) {
				HoTicketLine sold = quantities.lines().get(entry.getKey());
				Map<String, Object> params = params("lineNo", entry.getKey());
				params.put("itemCode", sold.getItemCode());
				params.put("requested", Quantities.normalize(entry.getValue()));
				params.put("remaining", Quantities.normalize(left));
				// 3.7.0, exchange 2d: the other stores that returned this line ("Boutique Lac (S02)"), when any
				String elsewhere = elsewhere(quantities.byStore(entry.getKey()), asking);
				if (elsewhere != null) {
					params.put("stores", elsewhere);
				}
				throw new ForeignReturnRefusal(409, RETURN_OVER, "Line " + entry.getKey() + " (" + sold.getItemCode()
						+ "): " + Quantities.normalize(entry.getValue()) + " asked, " + Quantities.normalize(left) + " left",
						params);
			}
		}
	}

	/** A line of the store's own ticket without its position: on the ticket's lines of its item, in order. */
	private static void spread(Map<Integer, BigDecimal> asked, ReturnedQuantities quantities, int position,
			ReturnLineCopyDTO line) {
		BigDecimal left = line.getQuantity();
		Integer last = null;
		for (HoTicketLine sold : quantities.lines().values()) {
			if (!sold.getItemCode().equals(line.getItemCode())) {
				continue;
			}
			last = sold.getLineNo();
			BigDecimal room = quantities.remaining(last).subtract(asked.getOrDefault(last, BigDecimal.ZERO));
			BigDecimal taken = left.min(room.signum() < 0 ? BigDecimal.ZERO : room);
			if (taken.signum() > 0) {
				asked.merge(last, taken, BigDecimal::add);
				left = left.subtract(taken);
			}
		}
		if (last == null) {
			throw lineUnknown(position, line);
		}
		if (left.signum() > 0) {
			asked.merge(last, left, BigDecimal::add); // over: refused with the last line's figures
		}
	}

	private static ForeignReturnRefusal lineUnknown(int position, ReturnLineCopyDTO line) {
		Map<String, Object> params = params("line", position);
		params.put("originalLineNo", line.getOriginalLineNo());
		params.put("itemCode", line.getItemCode());
		return new ForeignReturnRefusal(409, RETURN_LINE_UNKNOWN, "line " + position + " (" + line.getItemCode()
				+ (line.getOriginalLineNo() == null ? "" : ", ticket line " + line.getOriginalLineNo())
				+ ") is not on the ticket", params);
	}

	private ReturnedQuantities returned(HoTicket ticket, Store selling, Long skipStoreId, String skipReturnNumber) {
		List<ReturnedQuantities.Row> rows = returns.returnedLines(ticket.getSalesNumber(), selling.getId(), selling.getCode())
				.stream().map(ReturnedQuantities.Row::of).collect(Collectors.toList());
		return ReturnedQuantities.of(ticket.getLines(), rows, skipStoreId, skipReturnNumber);
	}

	/** 3.7.0, exchange 2d: the stores that returned something of the ticket, by id (one query; none when nothing). */
	private Map<Long, Store> storesOf(ReturnedQuantities quantities) {
		java.util.Set<Long> ids = new java.util.LinkedHashSet<>();
		quantities.lines().keySet().forEach(lineNo -> quantities.byStore(lineNo).keySet().forEach(id -> {
			if (id != null) {
				ids.add(id);
			}
		}));
		Map<Long, Store> found = new LinkedHashMap<>();
		if (!ids.isEmpty()) {
			stores.findAllById(ids).forEach(store -> found.put(store.getId(), store));
		}
		return found;
	}

	/** 3.7.0, exchange 2d: the stores other than the asking one that returned something of a line; null when none. */
	private String elsewhere(Map<Long, BigDecimal> byStore, Store asking) {
		List<Long> ids = byStore.keySet().stream().filter(id -> id != null && !id.equals(asking.getId()))
				.collect(Collectors.toList());
		if (ids.isEmpty()) {
			return null;
		}
		List<String> names = new ArrayList<>();
		stores.findAllById(ids).forEach(store -> names.add(label(store)));
		return names.isEmpty() ? null : String.join(", ", names);
	}

	/** "Boutique Lac (S02)", the code alone without a name. */
	static String label(Store store) {
		return blank(store.getName()) ? store.getCode() : store.getName() + " (" + store.getCode() + ")";
	}

	private static ForeignTicketDTO answer(HoTicket ticket, Store selling, ReturnedQuantities quantities,
			Map<Long, Store> returning) {
		ForeignTicketDTO dto = new ForeignTicketDTO();
		dto.setStoreCode(selling.getCode());
		dto.setStoreName(selling.getName());
		dto.setSalesNumber(ticket.getSalesNumber());
		dto.setSalesDate(ticket.getSalesDate());
		dto.setCompletedDate(ticket.getCompletedDate());
		dto.setStatus(ticket.getStatus());
		dto.setSubtotal(ticket.getSubtotal());
		dto.setTaxAmount(ticket.getTaxAmount());
		dto.setDiscountAmount(ticket.getDiscountAmount());
		dto.setDiscountPercentage(ticket.getDiscountPercentage());
		dto.setTotalAmount(ticket.getTotalAmount());
		dto.setDiscountSource(ticket.getDiscountSource());
		dto.setPromotionCode(ticket.getPromotionCode());
		dto.setCustomerCode(ticket.getCustomerCode());
		dto.setCustomerName(ticket.getCustomerName());
		dto.setWithConventionCard(!blank(ticket.getConventionCardNumber()));
		dto.setWithLoyaltyCard(!blank(ticket.getLoyaltyCardNumber()));
		for (HoTicketLine line : quantities.lines().values()) {
			ForeignTicketDTO.Line out = new ForeignTicketDTO.Line();
			out.setLineNo(line.getLineNo());
			out.setItemCode(line.getItemCode());
			out.setItemName(line.getItemName());
			out.setQuantity(line.getQuantity());
			out.setReturnedQuantity(Quantities.normalize(quantities.returned(line.getLineNo())));
			out.setRemainingQuantity(Quantities.normalize(quantities.remaining(line.getLineNo())));
			out.setUnitPrice(line.getUnitPrice());
			out.setUnitPriceIncludingVat(line.getUnitPriceIncludingVat());
			out.setVatPercent(line.getVatPercent());
			out.setVatAmount(line.getVatAmount());
			out.setDiscountPercentage(line.getDiscountPercentage());
			out.setDiscountAmount(line.getDiscountAmount());
			out.setDiscountSource(line.getDiscountSource());
			out.setPromotionCode(line.getPromotionCode());
			out.setLineTotal(line.getLineTotal());
			out.setLineTotalIncludingVat(line.getLineTotalIncludingVat());
			out.setSellerCode(line.getSellerCode());
			out.setSellerName(line.getSellerName());
			out.setLoyaltyEligible(line.getLoyaltyEligible()); // 3.7.0, exchange 2e: false on a line that earned none
			quantities.byStore(line.getLineNo()).forEach((storeId, quantity) -> { // 3.7.0, exchange 2d
				Store store = storeId == null ? null : returning.get(storeId);
				ForeignTicketDTO.Returned by = new ForeignTicketDTO.Returned();
				by.setStoreCode(store == null ? null : store.getCode());
				by.setStoreName(store == null ? null : store.getName());
				by.setQuantity(Quantities.normalize(quantity));
				out.getReturnedBy().add(by);
			});
			dto.getLines().add(out);
		}
		return dto;
	}

	private static void takesPart(Store asking) {
		if (asking == null || !Boolean.TRUE.equals(asking.getForeignReturns())) {
			throw new ForeignReturnRefusal(403, STORE_OFF, "This store does not take part in the exchanges between stores");
		}
	}

	private static void sellingTakesPart(Store selling) {
		if (!Boolean.TRUE.equals(selling.getForeignReturns())) {
			throw new ForeignReturnRefusal(403, TICKET_STORE_OFF, "Store " + selling.getCode()
					+ " does not take part in the exchanges between stores", params("storeCode", selling.getCode()));
		}
	}

	private static Map<String, Object> params(String key, Object value) {
		Map<String, Object> params = new LinkedHashMap<>();
		params.put(key, value);
		return params;
	}

	private static boolean blank(String value) {
		return value == null || value.trim().isEmpty();
	}
}
