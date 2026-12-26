package com.digithink.zsretail.store.service;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.config.ConditionalOnInstallation;
import com.digithink.zsretail.core.config.Installation;
import com.digithink.zsretail.core.link.dto.ForeignTicketDTO;
import com.digithink.zsretail.core.link.dto.ReturnCopyDTO;
import com.digithink.zsretail.core.link.dto.SalesCopyResultDTO;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.LoyaltyMember;
import com.digithink.zsretail.core.model.LoyaltyProgram;
import com.digithink.zsretail.core.model.ReturnHeader;
import com.digithink.zsretail.core.model.ReturnLine;
import com.digithink.zsretail.core.model.ReturnVoucher;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.RecordOrigin;
import com.digithink.zsretail.core.model.enumeration.ReturnType;
import com.digithink.zsretail.core.model.enumeration.SessionStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.repository.CashierSessionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.LoyaltyMemberRepository;
import com.digithink.zsretail.core.repository.LoyaltyProgramRepository;
import com.digithink.zsretail.core.repository.LoyaltyTransactionRepository;
import com.digithink.zsretail.core.repository.ReturnLineRepository;
import com.digithink.zsretail.core.repository.SalesHeaderRepository;
import com.digithink.zsretail.core.service.LoyaltyService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.service.StockMovementService;
import com.digithink.zsretail.core.service.StockService;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.exception.ExchangeRefusal;
import com.digithink.zsretail.store.holink.client.HeadOfficeClient;
import com.digithink.zsretail.store.holink.dto.LiveAnswer;
import com.digithink.zsretail.store.holink.service.ForeignReturns;
import com.digithink.zsretail.store.holink.service.SalesCopyMapper;

import lombok.extern.log4j.Log4j2;

/**
 * 3.7.0, exchange step 2, part 2c (docs/roadmap/exchange.md): a ticket of another store of the network given back in an
 * exchange. The ticket is not in this database: the head office answers it (call 1, GET /ho/tickets/{number}) with what
 * is left to return of each line, and checks and saves the return under its lock (call 2, POST /ho/returns/live), the
 * last step of the exchange before its commit. The switch is read at each question ({@link ForeignReturns#on()}): off,
 * no call is made and the ticket is "not found" as before.
 * <p>
 * Exchange only (no cash refund, no plain voucher). Refused: a ticket with a convention card. A ticket with a loyalty
 * card (part 2e) only where this store's loyalty is the head office's: its points are taken back on this store's member
 * of the card with the rules of a return in the selling store ({@link #loyalty}, LoyaltyService.applyForeignReturn).
 * Items are matched by item code; a line whose item this store does not know is not returnable. The store's own return
 * period applies to the ticket's date. Left out: RFID tags, the sellers of the return lines, conventions (their tickets
 * are refused). The amounts follow ReturnHeaderService.doProcessReturn (which is not changed): each line's share of its
 * line, then the ticket's header discount (its % or its ratio), or for a ticket paid partly with points its refund factor.
 * <p>
 * Refusals are {@link ExchangeRefusal}s, answered {error, code, params}: the head office's codes passed on
 * (FOREIGN_TICKET_UNKNOWN, FOREIGN_TICKET_AMBIGUOUS, FOREIGN_TICKET_STORE_OFF, FOREIGN_RETURNS_OFF, FOREIGN_RETURN_OVER,
 * FOREIGN_RETURN_LINE_UNKNOWN, FOREIGN_RETURN_INVALID) and this store's: FOREIGN_HEAD_OFFICE_OFFLINE (no answer),
 * FOREIGN_HEAD_OFFICE_REFUSED (a refusal without a code), FOREIGN_CONVENTION_TICKET, FOREIGN_LOYALTY_TICKET,
 * FOREIGN_LOYALTY_MEMBER_UNKNOWN, FOREIGN_LOYALTY_BASE_UNKNOWN (2e), FOREIGN_ITEM_UNKNOWN, FOREIGN_EXCHANGE_ONLY
 * (process-return of such a ticket).
 */
@Service
@ConditionalOnInstallation(Installation.LINKED_TO_HEAD_OFFICE)
@Log4j2
public class ForeignReturnService {

	public static final String HEAD_OFFICE_OFFLINE = "FOREIGN_HEAD_OFFICE_OFFLINE";
	public static final String HEAD_OFFICE_REFUSED = "FOREIGN_HEAD_OFFICE_REFUSED";
	public static final String CONVENTION_TICKET = "FOREIGN_CONVENTION_TICKET";
	public static final String LOYALTY_TICKET = "FOREIGN_LOYALTY_TICKET";
	/** 2e: the ticket's loyalty card is not (yet) among this store's copies of the network's members. */
	public static final String LOYALTY_MEMBER_UNKNOWN = "FOREIGN_LOYALTY_MEMBER_UNKNOWN";
	/** 2e: the ticket earned points but its copy has no earn base (sold before 3.6.0, or copied before 2e). */
	public static final String LOYALTY_BASE_UNKNOWN = "FOREIGN_LOYALTY_BASE_UNKNOWN";
	public static final String ITEM_UNKNOWN = "FOREIGN_ITEM_UNKNOWN";
	public static final String EXCHANGE_ONLY = "FOREIGN_EXCHANGE_ONLY";
	/** The head office's code of a return it found invalid (part 2b), also used for an answer saying "not accepted". */
	public static final String RETURN_INVALID = "FOREIGN_RETURN_INVALID";

	static final String TOO_OLD = "This ticket is too old to be returned";
	static final String NOT_COMPLETED = "Only completed tickets can be returned";

	@Autowired
	private ForeignReturns foreignReturns;

	@Autowired
	private HeadOfficeClient headOfficeClient;

	@Autowired
	private ReturnHeaderService returnHeaderService;

	@Autowired
	private SalesHeaderRepository salesHeaderRepository;

	@Autowired
	private ReturnLineRepository returnLineRepository;

	@Autowired
	private ItemRepository itemRepository;

	@Autowired
	private CustomerRepository customerRepository;

	@Autowired
	private CashierSessionRepository cashierSessionRepository;

	@Autowired
	private TillRightsGuard tillRightsGuard;

	@Autowired
	private QuantityPolicy quantityPolicy;

	// 3.12.0, the linked offers: the promotions of the ticket this store knows, by their code (absent in tests built by hand)
	@Autowired(required = false)
	private com.digithink.zsretail.core.repository.PromotionRepository promotionRepository;

	@Autowired
	private StockService stockService;

	@Autowired
	private StockMovementService stockMovementService;

	// 3.7.0, exchange 2e: the loyalty of a ticket sold with a card (absent in tests built by hand: such a ticket refused)

	@Autowired(required = false)
	private ApplicationModeService modes;

	@Autowired(required = false)
	private LoyaltyService loyaltyService;

	@Autowired(required = false)
	private LoyaltyMemberRepository loyaltyMemberRepository;

	@Autowired(required = false)
	private LoyaltyProgramRepository loyaltyProgramRepository;

	@Autowired(required = false)
	private LoyaltyTransactionRepository loyaltyTransactionRepository;

	/** The switch, as saved from the last heartbeat (read at each question, never the /config of the front's start). */
	public boolean on() {
		return foreignReturns.on();
	}

	/**
	 * A ticket number that is not this store's while the store takes part in the exchanges between stores: the head
	 * office is asked for it. Switch off: false, nothing read.
	 */
	public boolean handles(String ticketNumber) {
		return on() && ticketNumber != null && !salesHeaderRepository.findBySalesNumber(ticketNumber).isPresent();
	}

	// ─── Call 1: the ticket ─────────────────────────────────────────

	/**
	 * Call 1 and this store's checks: the ticket of another store, COMPLETED, without a convention card or a loyalty card,
	 * within the store's return period. Refused: an {@link ExchangeRefusal} (or IllegalStateException with the texts of
	 * process-return for a ticket not completed or too old).
	 */
	public ForeignTicketDTO ticket(String ticketNumber) {
		LiveAnswer<ForeignTicketDTO> answer = headOfficeClient.foreignTicket(ticketNumber);
		refuseUnlessOk(answer);
		ForeignTicketDTO ticket = answer.getBody();
		if (!TransactionStatus.COMPLETED.name().equals(ticket.getStatus())) {
			throw new IllegalStateException(NOT_COMPLETED);
		}
		if (ticket.isWithConventionCard()) {
			throw new ExchangeRefusal(409, CONVENTION_TICKET,
					"A ticket of another store sold with a convention card cannot be exchanged here", "storeCode",
					ticket.getStoreCode());
		}
		if (ticket.getSalesDate() != null && !returnHeaderService.canReturnSoldOn(ticket.getSalesDate())) {
			throw new IllegalStateException(TOO_OLD);
		}
		return ticket;
	}

	// ─── Part 2e: the loyalty of a ticket sold with a card ──────────

	/**
	 * 3.7.0, exchange 2e: a ticket sold with a loyalty card is given back here only when this store's loyalty is the head
	 * office's (one register: the card is a member here too, and its movements go up with LOYALTY_PUSH) and the loyalty is
	 * on; else {@value #LOYALTY_TICKET} (the 2c refusal). Then the card must be among this store's copies of the network's
	 * members ({@value #LOYALTY_MEMBER_UNKNOWN}: a member just enrolled elsewhere and not pulled yet, or a card of a store
	 * whose members are its own), and a ticket that earned points must have its earn base ({@value #LOYALTY_BASE_UNKNOWN}:
	 * never guessed). The programme is the store's copy of the one the points were earned with (its code from the head
	 * office), else the active one. Null for a ticket without a card.
	 */
	ForeignLoyalty loyalty(ForeignTicketDTO ticket) {
		if (!ticket.isWithLoyaltyCard()) {
			return null;
		}
		ForeignTicketDTO.Loyalty figures = ticket.getLoyalty();
		if (modes == null || loyaltyService == null || loyaltyMemberRepository == null
				|| !modes.isLoyaltyOwnedByHeadOffice() || !loyaltyService.isLoyaltyEnabled() || figures == null
				|| figures.getCardNumber() == null) {
			throw new ExchangeRefusal(409, LOYALTY_TICKET, "A ticket of another store sold with a loyalty card is given"
					+ " back only in a store whose loyalty is the head office's", "storeCode", ticket.getStoreCode());
		}
		String card = figures.getCardNumber();
		LoyaltyMember member = loyaltyMemberRepository.findByCardNumber(card)
				.filter(found -> found.getOrigin() == RecordOrigin.HEAD_OFFICE).orElse(null);
		if (member == null) {
			throw new ExchangeRefusal(409, LOYALTY_MEMBER_UNKNOWN, "Loyalty card " + card + " is not known in this store"
					+ " yet", "cardNumber", card, "storeCode", ticket.getStoreCode());
		}
		int earned = figures.getPointsEarned() == null ? 0 : figures.getPointsEarned();
		int redeemed = figures.getPointsRedeemed() == null ? 0 : figures.getPointsRedeemed();
		if (earned > 0 && figures.getEarnBase() == null) {
			throw new ExchangeRefusal(409, LOYALTY_BASE_UNKNOWN, "The amount ticket " + ticket.getSalesNumber()
					+ " earned its points on is not known at the head office", "storeCode", ticket.getStoreCode());
		}
		LoyaltyProgram program = null;
		if (figures.getProgramCode() != null && loyaltyProgramRepository != null) {
			program = loyaltyProgramRepository.findByProgramCode(figures.getProgramCode()).orElse(null);
		}
		if (program == null) {
			program = loyaltyService.getActiveProgram().orElse(null);
		}
		if (program == null && (earned > 0 || redeemed > 0)) {
			throw new ExchangeRefusal(409, LOYALTY_TICKET, "No loyalty programme in this store for the points of this"
					+ " ticket", "storeCode", ticket.getStoreCode());
		}
		return new ForeignLoyalty(member, program, figures);
	}

	/** 3.7.0, exchange 2e: this store's member of the ticket's card, the programme, the head office's figures. */
	static final class ForeignLoyalty {
		final LoyaltyMember member;
		final LoyaltyProgram program;
		final ForeignTicketDTO.Loyalty figures;

		ForeignLoyalty(LoyaltyMember member, LoyaltyProgram program, ForeignTicketDTO.Loyalty figures) {
			this.member = member;
			this.program = program;
			this.figures = figures;
		}

		/** What the earlier returns of the ticket took, every store: {removed, given back}. */
		int[] takenBefore() {
			int reversed = 0;
			int givenBack = 0;
			for (ForeignTicketDTO.LoyaltyReturned by : figures.getReturnedBy()) {
				reversed += by.getPointsReversed();
				givenBack += by.getPointsGivenBack();
			}
			return new int[] { reversed, givenBack };
		}
	}

	/**
	 * 3.7.0, exchange 2e: the goods of a ticket of another store for the loyalty rules, from the head office's lines and
	 * the quantities returned now (by line number): {goods TTC, fiscal stamp, goods returned so far (every store, this
	 * return included), goods TTC of the lines that earned or -1 when every line earned, what was returned of them}. A
	 * line's returned goods are its TTC times its quantity returned over its quantity sold; a line returned in full counts
	 * its whole TTC.
	 */
	static double[] foreignGoods(List<ForeignTicketDTO.Line> lines, Map<Integer, BigDecimal> now) {
		boolean marked = false;
		for (ForeignTicketDTO.Line line : lines) {
			marked |= Boolean.FALSE.equals(line.getLoyaltyEligible());
		}
		double goods = 0.0;
		double stamp = 0.0;
		double returned = 0.0;
		double eligible = 0.0;
		double returnedEligible = 0.0;
		for (ForeignTicketDTO.Line line : lines) {
			double ttc = d(line.getLineTotalIncludingVat());
			if (ReturnHeaderService.TAX_STAMP_CODE.equals(line.getItemCode())) {
				stamp += ttc;
				continue;
			}
			BigDecimal sold = nz(line.getQuantity());
			BigDecimal quantity = nz(line.getReturnedQuantity()).add(now.getOrDefault(line.getLineNo(), BigDecimal.ZERO));
			double taken = quantity.signum() <= 0 || sold.signum() <= 0 ? 0.0
					: quantity.compareTo(sold) >= 0 ? ttc : Quantities.shareOf(ttc, sold, quantity);
			goods += ttc;
			returned += taken;
			if (!Boolean.FALSE.equals(line.getLoyaltyEligible())) {
				eligible += ttc;
				returnedEligible += taken;
			}
		}
		return new double[] { goods, stamp, returned, marked ? eligible : -1.0, returnedEligible };
	}

	/** The ticket's goods TTC and stamp from the head office's lines: {goods, stamp}. */
	static double[] goodsAndStamp(ForeignTicketDTO ticket) {
		double[] figures = foreignGoods(ticket.getLines(), new HashMap<>());
		return new double[] { figures[0], figures[1] };
	}

	/** 3.7.0, exchange 2e: this store's member of the card a return of another store's ticket keeps; null without one. */
	public Long memberIdOf(ReturnHeader returned) {
		if (returned == null || returned.getOriginalLoyaltyCard() == null || loyaltyMemberRepository == null) {
			return null;
		}
		return loyaltyMemberRepository.findByCardNumber(returned.getOriginalLoyaltyCard())
				.filter(found -> found.getOrigin() == RecordOrigin.HEAD_OFFICE).map(LoyaltyMember::getId).orElse(null);
	}

	/**
	 * ticket-details for a ticket of another store: the answer of a ticket of this store (the same keys), plus
	 * {@code foreign: {storeCode, storeName}}; its lines carry {@code lineNo} (no id), only the exchange is offered.
	 */
	public Map<String, Object> ticketDetails(String ticketNumber) {
		ForeignTicketDTO ticket = ticket(ticketNumber);
		ForeignLoyalty loyalty = loyalty(ticket); // 2e: refused here when its points cannot be taken back here
		if (!returnHeaderService.isExchangeEnabled()) {
			throw new ExchangeRefusal(409, ExchangeRefusal.NOT_ENABLED,
					"A ticket of another store is given back in an exchange only, and the exchange is not enabled");
		}
		Map<String, Item> items = itemsByCode(ticket.getLines());
		boolean decimalAllowed = quantityPolicy.decimalAllowed();
		List<Map<String, Object>> lines = new ArrayList<>();
		for (ForeignTicketDTO.Line line : ticket.getLines()) {
			BigDecimal remaining = Quantities.normalize(nz(line.getRemainingQuantity()));
			if (remaining.signum() <= 0) {
				continue;
			}
			lines.add(lineDetails(line, items.get(line.getItemCode()), decimalAllowed));
		}

		Map<String, Object> summary = new HashMap<>();
		summary.put("id", null);
		summary.put("salesNumber", ticket.getSalesNumber());
		summary.put("salesDate", ticket.getSalesDate());
		summary.put("totalAmount", ticket.getTotalAmount());
		summary.put("discountAmount", ticket.getDiscountAmount());
		summary.put("discountPercentage", ticket.getDiscountPercentage());
		summary.put("discountSource", ticket.getDiscountSource());
		summary.put("status", ticket.getStatus());
		summary.put("customerCode", ticket.getCustomerCode());
		summary.put("customerName", ticket.getCustomerName());
		double[] goodsAndStamp = goodsAndStamp(ticket);
		Double byPoints = loyalty == null ? null : ReturnHeaderService.loyaltyRefundFactor(loyalty.figures.getDeductionAmount(),
				ticket.getTotalAmount(), goodsAndStamp[0], goodsAndStamp[1]);
		summary.put("refundFactor", byPoints != null ? byPoints : headerFactor(ticket)); // 3.12.0: as a ticket of this store
		if (loyalty != null) { // 2e: the keys of a ticket of this store (refund factors, the member shown and locked)
			Double deduction = loyalty.figures.getDeductionAmount();
			summary.put("loyaltyPointsRedeemed", loyalty.figures.getPointsRedeemed());
			summary.put("loyaltyDeductionAmount", deduction);
			summary.put("loyaltyRefundFactor", byPoints);
			summary.put("loyaltyHeaderFactor", ReturnHeaderService.loyaltyHeaderFactor(deduction, ticket.getTotalAmount(),
					goodsAndStamp[0], goodsAndStamp[1]));
			Map<String, Object> member = new HashMap<>();
			member.put("id", loyalty.member.getId());
			member.put("cardNumber", loyalty.member.getCardNumber());
			member.put("firstName", loyalty.member.getFirstName());
			member.put("lastName", loyalty.member.getLastName());
			member.put("loyaltyPoints", loyalty.member.getLoyaltyPoints());
			summary.put("loyaltyMember", member);
		}

		Map<String, Object> foreign = new HashMap<>();
		foreign.put("storeCode", ticket.getStoreCode());
		foreign.put("storeName", ticket.getStoreName());

		Map<String, Object> response = new HashMap<>();
		response.put("ticket", summary);
		response.put("salesLines", lines);
		response.put("canReturn", true);
		response.put("isSimpleReturnEnabled", false);
		response.put("isReturnVoucherEnabled", false);
		response.put("isExchangeEnabled", true);
		response.put("paidByScannedTickets", false);
		response.put("blockReturnForPromotion", returnHeaderService.isBlockReturnForPromotion());
		response.put("foreign", foreign);
		return response;
	}

	private static Map<String, Object> lineDetails(ForeignTicketDTO.Line line, Item item, boolean decimalAllowed) {
		BigDecimal sold = nz(line.getQuantity());
		BigDecimal returned = Quantities.normalize(nz(line.getReturnedQuantity()));
		BigDecimal remaining = Quantities.normalize(nz(line.getRemainingQuantity()));
		Map<String, Object> data = new HashMap<>();
		data.put("id", null);
		data.put("lineNo", line.getLineNo());
		data.put("item", itemData(item, line));
		data.put("quantity", sold);
		data.put("unitPrice", line.getUnitPrice());
		data.put("lineTotal", line.getLineTotal());
		data.put("discountPercentage", line.getDiscountPercentage());
		data.put("discountAmount", line.getDiscountAmount());
		data.put("vatAmount", line.getVatAmount());
		data.put("vatPercent", line.getVatPercent());
		data.put("unitPriceIncludingVat", line.getUnitPriceIncludingVat());
		data.put("lineTotalIncludingVat", line.getLineTotalIncludingVat());
		data.put("returnedQuantity", returned);
		data.put("discountSource", line.getDiscountSource());
		if (line.getPromotionCode() != null) {
			Map<String, Object> promotion = new HashMap<>();
			promotion.put("code", line.getPromotionCode());
			promotion.put("name", line.getPromotionCode());
			data.put("promotion", promotion);
		}
		if (item == null) {
			data.put("remainingQuantity", 0);
			data.put("returnable", false);
			data.put("notReturnableReason", unknownItem(line));
			return data;
		}
		if (!Quantities.isWhole(sold) && !decimalAllowed) {
			data.put("remainingQuantity", 0);
			data.put("returnable", false);
			data.put("notReturnableReason", Quantities.notAllowedInStore(line.getItemCode(), line.getItemName(), sold));
			return data;
		}
		data.put("remainingQuantity", remaining);
		if (line.getLineTotalIncludingVat() != null) {
			data.put("remainingLineTotalIncludingVat",
					line.getLineTotalIncludingVat() - returnedShare(line.getLineTotalIncludingVat(), sold, returned));
		}
		data.put("decimalReturned", !Quantities.isWhole(returned));
		return data;
	}

	/** The item of a line: this store's (id, name, code, variant), else the ticket's code and name with no id. */
	private static Map<String, Object> itemData(Item item, ForeignTicketDTO.Line line) {
		Map<String, Object> data = new HashMap<>();
		if (item != null) {
			data.put("id", item.getId());
			data.put("name", item.getName());
			data.put("itemCode", item.getItemCode());
			data.put("variantDescription", item.getVariantDescription());
		} else {
			data.put("id", null);
			data.put("name", line.getItemName());
			data.put("itemCode", line.getItemCode());
		}
		return data;
	}

	/**
	 * 3.12.0, the linked offers: this return gives back another line while a gift of the ticket is not returned. The gifts: the
	 * lines whose promotion code is a linked offer of this store (the network's promotions are the same in every store; a
	 * promotion this store does not know is not counted). One query, only for a ticket with a promotion on a line.
	 */
	private boolean giftLeft(ForeignTicketDTO ticket, ProcessReturnRequestDTO request) {
		Set<String> codes = new LinkedHashSet<>();
		for (ForeignTicketDTO.Line line : ticket.getLines()) {
			if (line.getPromotionCode() != null && !line.getPromotionCode().trim().isEmpty()) {
				codes.add(line.getPromotionCode());
			}
		}
		if (codes.isEmpty() || promotionRepository == null) {
			return false;
		}
		Map<String, com.digithink.zsretail.core.model.Promotion> linked = new java.util.TreeMap<>(String.CASE_INSENSITIVE_ORDER);
		promotionRepository.findByCodeIn(codes).stream().filter(com.digithink.zsretail.core.model.Promotion::isLinked)
				.forEach(promotion -> linked.put(promotion.getCode(), promotion));
		if (linked.isEmpty()) {
			return false;
		}
		Map<Integer, BigDecimal> now = new HashMap<>();
		for (ProcessReturnRequestDTO.ReturnLineDTO asked : request.getReturnLines()) {
			if (asked != null && asked.getLineNo() != null && asked.getQuantity() != null && asked.getQuantity().signum() > 0) {
				now.merge(asked.getLineNo(), asked.getQuantity(), BigDecimal::add);
			}
		}
		List<GiftReturnRule.Line> lines = new ArrayList<>();
		for (ForeignTicketDTO.Line line : ticket.getLines()) {
			lines.add(new GiftReturnRule.Line(line.getPromotionCode() == null ? null : linked.get(line.getPromotionCode()),
					line.getQuantity(), line.getReturnedQuantity(), now.get(line.getLineNo())));
		}
		return GiftReturnRule.asksRight(lines);
	}

	static String unknownItem(ForeignTicketDTO.Line line) {
		return "Article inconnu dans ce magasin : " + Quantities.itemLabel(line.getItemCode(), line.getItemName())
				+ ". Il ne peut pas être repris ici.";
	}

	// ─── The return ─────────────────────────────────────────────────

	/**
	 * The return of an exchange of a ticket of another store, with its voucher (the credit): the ticket read again (call
	 * 1), the store's checks, the amounts as doProcessReturn computes them, the snapshot of the ticket and of its lines,
	 * the stock back in. Call 2 is {@link #confirm}, after the new ticket. Joins the exchange's transaction.
	 */
	public ReturnHeader processForeignReturn(ProcessReturnRequestDTO request, UserAccount currentUser) throws Exception {
		log.info("Processing the return of ticket {} of another store by {}", request.getTicketNumber(),
				currentUser.getUsername());
		CashierSession session = cashierSessionRepository.findByCashierAndStatus(currentUser, SessionStatus.OPENED)
				.orElseThrow(() -> new IllegalStateException("No open cashier session found"));
		ForeignTicketDTO ticket = ticket(request.getTicketNumber());
		ForeignLoyalty loyalty = loyalty(ticket); // 2e
		if (request.getReturnLines() == null || request.getReturnLines().isEmpty()) {
			throw new IllegalArgumentException("At least one return line is required");
		}
		boolean blockPromotions = returnHeaderService.isBlockReturnForPromotion();
		if (blockPromotions && "PROMOTION".equals(ticket.getDiscountSource())) {
			throw new IllegalStateException("Ce ticket bénéficie d'une promotion globale. Aucun retour n'est autorisé pour les articles en promotion.");
		}
		tillRightsGuard.checkReturn(request, currentUser, session, "RETURN of " + request.getTicketNumber());
		if (giftLeft(ticket, request)) { // 3.12.0, the linked offers: as for a ticket of this store (GiftReturnRule)
			tillRightsGuard.checkReturnWithGift(request, currentUser, session, "RETURN of " + request.getTicketNumber());
		}

		Map<Integer, ForeignTicketDTO.Line> byLineNo = new HashMap<>();
		for (ForeignTicketDTO.Line line : ticket.getLines()) {
			byLineNo.put(line.getLineNo(), line);
		}
		Map<String, Item> items = itemsByCode(ticket.getLines());

		double totalReturnAmount = 0.0;
		List<ReturnLine> returnLines = new ArrayList<>();
		Set<Integer> seen = new LinkedHashSet<>();
		Map<Integer, BigDecimal> returnedNow = new HashMap<>(); // 2e: by line number, for the loyalty share
		for (ProcessReturnRequestDTO.ReturnLineDTO asked : request.getReturnLines()) {
			ForeignTicketDTO.Line line = asked.getLineNo() == null ? null : byLineNo.get(asked.getLineNo());
			if (line == null || !seen.add(asked.getLineNo())) {
				throw new IllegalArgumentException("Sales line not found: " + asked.getLineNo());
			}
			Item item = items.get(line.getItemCode());
			if (item == null) {
				throw new ExchangeRefusal(409, ITEM_UNKNOWN, unknownItem(line), "itemCode", line.getItemCode(), "lineNo",
						line.getLineNo());
			}
			if (blockPromotions && "PROMOTION".equals(line.getDiscountSource())) {
				String name = line.getItemName() != null ? line.getItemName() : "Article";
				throw new IllegalStateException("L'article '" + name + "' a été vendu en promotion et ne peut pas être retourné.");
			}
			if (asked.getQuantity() == null || asked.getQuantity().signum() <= 0) {
				throw new IllegalArgumentException("Return quantity must be greater than 0");
			}
			BigDecimal sold = nz(line.getQuantity());
			BigDecimal quantity = Quantities.normalize(asked.getQuantity());
			if (!Quantities.isWhole(sold) && !quantityPolicy.decimalAllowed()) {
				throw new IllegalArgumentException(Quantities.notAllowedInStore(line.getItemCode(), line.getItemName(), sold));
			}
			quantityPolicy.check(quantity, Quantities.itemLabel(line.getItemCode(), line.getItemName()));
			BigDecimal alreadyReturned = Quantities.normalize(nz(line.getReturnedQuantity()));
			BigDecimal remaining = Quantities.normalize(nz(line.getRemainingQuantity()));
			if (quantity.compareTo(remaining) > 0) {
				throw new IllegalArgumentException("Return quantity (" + Quantities.plain(quantity)
						+ ") cannot exceed remaining returnable quantity (" + Quantities.plain(remaining) + ")");
			}

			double lineHT = d(line.getLineTotal());
			double lineTTC = d(line.getLineTotalIncludingVat());
			double totalHT;
			double totalTTC;
			boolean decimal = !Quantities.isWhole(sold) || !Quantities.isWhole(quantity) || !Quantities.isWhole(alreadyReturned);
			if (!decimal) { // the whole formula of doProcessReturn
				int wholeSold = sold.intValueExact();
				int wholeQuantity = quantity.intValueExact();
				totalHT = (lineHT / wholeSold) * wholeQuantity;
				totalTTC = (lineTTC / wholeSold) * wholeQuantity;
			} else if (quantity.compareTo(remaining) == 0) { // the return that closes the line: what is left of it
				totalHT = Quantities.roundAmount(lineHT - returnedShare(lineHT, sold, alreadyReturned));
				totalTTC = Quantities.roundAmount(lineTTC - returnedShare(lineTTC, sold, alreadyReturned));
			} else {
				totalHT = Quantities.shareOf(lineHT, sold, quantity);
				totalTTC = Quantities.shareOf(lineTTC, sold, quantity);
			}

			ReturnLine returnLine = new ReturnLine();
			returnLine.setItem(item);
			returnLine.setQuantity(quantity);
			returnLine.setUnitPrice(d(line.getUnitPrice()));
			returnLine.setUnitPriceIncludingVat(d(line.getUnitPriceIncludingVat()));
			returnLine.setLineTotal(totalHT);
			returnLine.setLineTotalIncludingVat(totalTTC);
			// the sale's cost is not known here: this store's item cost is not the other store's; a service or a discount
			// item 0 as on any return
			returnLine.setUnitCost(ItemType.noCost(item.getType()) ? BigDecimal.ZERO.setScale(3) : null);
			returnLine.setNotes("");
			returnLine.setOriginalLineNo(line.getLineNo());
			returnLine.setOriginalDiscountPercentage(line.getDiscountPercentage());
			returnLine.setOriginalPromotionCode(line.getPromotionCode());
			returnLine.setOriginalVatPercent(line.getVatPercent());
			returnLines.add(returnLine);
			returnedNow.put(line.getLineNo(), quantity);
			totalReturnAmount += totalTTC;
		}

		double headerFactor = headerFactor(ticket);
		double effective = totalReturnAmount * headerFactor;
		// 2e: a ticket paid partly with points refunds only the money paid (the points go back as points), as
		// doProcessReturn: the same factor, the header discount and the points share in one rate for the ERP
		Double discountPercentage = ReturnHeaderService.percentageKept(ticket.getDiscountPercentage(), headerFactor);
		double[] goods = loyalty == null ? null : foreignGoods(ticket.getLines(), returnedNow);
		Double refundFactor = loyalty == null ? null : ReturnHeaderService.loyaltyRefundFactor(
				loyalty.figures.getDeductionAmount(), ticket.getTotalAmount(), goods[0], goods[1]);
		if (refundFactor != null) {
			effective = totalReturnAmount * refundFactor;
			discountPercentage = Math.round((1.0 - refundFactor) * 100.0 * 100000.0) / 100000.0;
		}

		ReturnHeader returnHeader = new ReturnHeader();
		returnHeader.setReturnNumber(returnHeaderService.generateReturnNumber());
		returnHeader.setReturnDate(LocalDateTime.now());
		returnHeader.setCreatedByUser(currentUser);
		returnHeader.setCashierSession(session);
		returnHeader.setReturnType(ReturnType.RETURN_VOUCHER);
		returnHeader.setStatus(TransactionStatus.COMPLETED);
		returnHeader.setTotalReturnAmount(effective);
		returnHeader.setNotes(request.getNotes());
		returnHeader.setDiscountPercentage(discountPercentage);
		returnHeader.setOriginalLoyaltyCard(loyalty == null ? null : loyalty.figures.getCardNumber());
		returnHeader.setOriginalStoreCode(ticket.getStoreCode());
		returnHeader.setOriginalStoreName(ticket.getStoreName());
		returnHeader.setOriginalSalesNumber(ticket.getSalesNumber());
		returnHeader.setOriginalSalesDate(ticket.getSalesDate());
		returnHeader.setOriginalCustomerCode(ticket.getCustomerCode());
		returnHeader = returnHeaderService.save(returnHeader);

		for (ReturnLine returnLine : returnLines) {
			returnLine.setReturnHeader(returnHeader);
			returnLineRepository.save(returnLine);
			stockService.incrementForReturn(returnLine.getItem().getId(), returnLine.getQuantity());
			stockMovementService.recordVoucherReturn(returnLine.getItem().getId(), returnLine.getQuantity(),
					returnLine.getUnitPrice(), null, returnLine.getUnitPriceIncludingVat(), returnHeader.getId(),
					returnHeader.getCashierSession());
		}

		if (loyalty != null) { // 2e: the points, with the rules of a return in the selling store, on this store's member
			int[] before = loyalty.takenBefore();
			LoyaltyService.ForeignSale sale = new LoyaltyService.ForeignSale(ticket.getStoreCode(), ticket.getSalesNumber(),
					ticket.getTotalAmount(), loyalty.figures.getEarnBase(), nz(loyalty.figures.getPointsEarned()),
					nz(loyalty.figures.getPointsRedeemed()), before[0], before[1]);
			int[] done = loyaltyService.applyForeignReturn(loyalty.member.getId(), sale, loyalty.program, returnHeader,
					goods[0], goods[2], goods[1], goods[3] < 0 ? null : goods[3], goods[3] < 0 ? null : goods[4]);
			log.info("Return {} of ticket {} of store {}: {} points given back, {} removed (card {})",
					returnHeader.getReturnNumber(), ticket.getSalesNumber(), ticket.getStoreCode(), done[0], done[1],
					loyalty.figures.getCardNumber());
		}

		ReturnVoucher voucher = returnHeaderService.createReturnVoucher(returnHeader, localCustomer(ticket.getCustomerCode()));
		returnHeader.setReturnVoucher(voucher);
		return returnHeaderService.save(returnHeader);
	}

	/**
	 * Call 2, the last step of the exchange before its commit: the return's copy (originalStoreCode, each line's
	 * originalLineNo, the new ticket's number) checked and saved by the head office. Not answered, refused or not
	 * accepted: an {@link ExchangeRefusal}, and the exchange's transaction rolls everything back.
	 */
	public void confirm(ReturnHeader returned, String exchangeSalesNumber) {
		List<ReturnLine> lines = returnLineRepository.findByReturnHeader(returned);
		ReturnCopyDTO copy = SalesCopyMapper.returnCopy(returned, lines, null);
		copy.setExchangeSalesNumber(exchangeSalesNumber);
		// 2e: the points this return took, so the head office counts them at once (as the push's copy will carry them)
		Long memberId = memberIdOf(returned);
		if (memberId != null && loyaltyTransactionRepository != null) {
			SalesCopyMapper.loyaltyPoints(copy, loyaltyTransactionRepository.pointsOfReturn(memberId, returned.getId()));
		}
		LiveAnswer<SalesCopyResultDTO> answer = headOfficeClient.foreignReturn(copy);
		refuseUnlessOk(answer);
		if (!answer.getBody().isAccepted()) {
			throw new ExchangeRefusal(400, RETURN_INVALID,
					answer.getBody().getMessage() == null ? "The head office did not accept the return"
							: answer.getBody().getMessage());
		}
		log.info("Return {} of ticket {} of store {} saved by the head office", returned.getReturnNumber(),
				returned.getOriginalSalesNumber(), returned.getOriginalStoreCode());
	}

	/** The customer of the ticket given back when this store has it, else none (the voucher's customer). */
	Customer localCustomer(String customerCode) {
		return customerCode == null ? null : customerRepository.findByCustomerCode(customerCode).orElse(null);
	}

	/** The ticket's discount on the returned lines, as doProcessReturn (ReturnHeaderService.ticketFactor: the fiscal stamp apart). */
	static double headerFactor(ForeignTicketDTO ticket) {
		double[] goodsAndStamp = goodsAndStamp(ticket);
		return ReturnHeaderService.ticketFactor(ticket.getDiscountPercentage(), ticket.getDiscountAmount(), ticket.getTotalAmount(),
				goodsAndStamp[0], goodsAndStamp[1]);
	}

	/** Not a 200 with a body: the refusal, passed on with its code and params; no answer: FOREIGN_HEAD_OFFICE_OFFLINE. */
	static void refuseUnlessOk(LiveAnswer<?> answer) {
		if (answer.isOk()) {
			return;
		}
		if (!answer.isAnswered()) {
			throw new ExchangeRefusal(409, HEAD_OFFICE_OFFLINE,
					"The head office does not answer (" + answer.getMessage() + "): a ticket of another store cannot be"
							+ " given back now");
		}
		if (answer.getCode() == null) {
			throw new ExchangeRefusal(409, HEAD_OFFICE_REFUSED,
					answer.getError() == null ? "The head office refused (" + answer.getStatus() + ")" : answer.getError(),
					"status", answer.getStatus());
		}
		throw new ExchangeRefusal(answer.getStatus() == 400 ? 400 : 409, answer.getCode(), answer.getError(),
				answer.getParams());
	}

	private Map<String, Item> itemsByCode(List<ForeignTicketDTO.Line> lines) {
		Set<String> codes = new LinkedHashSet<>();
		for (ForeignTicketDTO.Line line : lines) {
			if (line.getItemCode() != null) {
				codes.add(line.getItemCode());
			}
		}
		Map<String, Item> items = new LinkedHashMap<>();
		if (!codes.isEmpty()) {
			for (Item item : itemRepository.findByItemCodeIn(codes)) {
				items.put(item.getItemCode(), item);
			}
		}
		return items;
	}

	/** What the earlier returns took of a line's amount (its share for the quantity returned). */
	private static double returnedShare(double lineAmount, BigDecimal sold, BigDecimal returned) {
		if (returned == null || returned.signum() <= 0 || sold == null || sold.signum() <= 0) {
			return 0.0;
		}
		return Quantities.shareOf(lineAmount, sold, returned);
	}

	private static BigDecimal nz(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}

	private static int nz(Integer value) {
		return value == null ? 0 : value;
	}

	private static double d(Double value) {
		return value == null ? 0.0 : value;
	}
}
