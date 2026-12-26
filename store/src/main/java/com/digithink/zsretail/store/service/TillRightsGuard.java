package com.digithink.zsretail.store.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.model.CashierSession;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.SalesHeader;
import com.digithink.zsretail.core.model.SalesLine;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.PromotionRepository;
import com.digithink.zsretail.core.repository.SalesLineRepository;
import com.digithink.zsretail.core.service.BadgeService;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.ItemDiscountsOfDay;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.PromotionStepsRule;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.ProcessReturnRequestDTO;
import com.digithink.zsretail.store.dto.ProcessSaleRequestDTO;
import com.digithink.zsretail.store.eventlog.TillRequestGrants;
import com.digithink.zsretail.store.exception.ItemDiscountChangedRefusal;
import com.digithink.zsretail.store.exception.TillRightRequiredException;
import com.digithink.zsretail.store.exception.TillRightRequiredException.Reason;
import com.digithink.zsretail.store.model.TillGrant;

/**
 * Step D (3.1.0): the server's check of the till rights on the requests that do the actions (docs/modules/
 * badge-permissions.md). For each action of a request: the logged user's role holds the right → it passes, logged once
 * per request (grantedBy ROLE); else a valid grant of a badge scan came with it (this action, this session, unused, not
 * expired) → it passes, the grant is used and the pass logged (grantedBy BADGE, the badge's owner); else
 * {@link TillRightRequiredException} (403 TILL_RIGHT_REQUIRED). Called inside the request's transaction, before it
 * writes anything: a refusal keeps nothing of the request, grants used by it included.
 * <ul>
 * <li>A sale, a pending save or update, a pending completion: each discounted line (a percentage or an amount above
 * 0) needs APPLY_LINE_DISCOUNT, a discounted header APPLY_TOTAL_DISCOUNT, unless the server verifies the discount's
 * source ({@link #verifiedLineSource}, {@link #verifiedHeaderSource}): PROMOTION with an existing active promotion;
 * SALES_PRICE or SALES_DISCOUNT when the price list gives the item, for the customer, a discount at least as large. A
 * source missing, unknown or not verified counts as MANUAL. A pending ticket saved again or completed keeps what it
 * held: a discount not above the one stored (same item; the percentage, else the amount) passes, authorised when it was
 * stored. 3.12.0: an amount sent beside a percentage may not be more than it ({@link #within}). The split payment of a table ticket takes its lines from the stored ticket. 3.12.0: a line above or below its item's own
 * discount of now is refused with its own code, no right asked ({@link #checkItemDiscounts}).</li>
 * <li>A return: MAKE_RETURN.</li>
 * <li>Closing with a cash difference: {@link #closeWithDifference}.</li>
 * </ul>
 */
@Service
public class TillRightsGuard {

	/** The amounts and percentages compared (a millime). */
	static final double EPSILON = 0.001;

	/** A promotion's amount below the item's own discount: by more than the roundings of the two. */
	private static final double AMOUNT_BELOW = 0.005;

	/** The discount sources the till sends (POST /price-calculate, the discount dialogs). */
	static final String PROMOTION = "PROMOTION";
	static final String SALES_PRICE = "SALES_PRICE";
	static final String SALES_DISCOUNT = "SALES_DISCOUNT";

	@Autowired
	private BadgeService badgeService;

	@Autowired
	private TillGrantService tillGrantService;

	@Autowired
	private SalesLineRepository salesLineRepository;

	@Autowired
	private PromotionRepository promotionRepository;

	@Autowired
	private ItemRepository itemRepository;

	@Autowired
	private CustomerRepository customerRepository;

	@Autowired
	private PricingService pricingService;

	@Autowired
	private CustomerService customerService;

	/**
	 * The discounts of a sale or pending request.
	 * @param pending the pending ticket saved again or completed (its stored discounts pass), null for a new ticket
	 * @param ref what uses the grants, e.g. "SALE LOC0012610180012"
	 */
	public void checkSale(ProcessSaleRequestDTO request, UserAccount user, CashierSession session, SalesHeader pending,
			String ref) {
		Set<BadgePermission> rolePassed = EnumSet.noneOf(BadgePermission.class);
		List<SalesLine> stored = pending != null ? salesLineRepository.findBySalesHeader(pending)
				: Collections.<SalesLine>emptyList();
		List<ProcessSaleRequestDTO.SaleLineDTO> lines = request.getLines() != null ? request.getLines()
				: Collections.<ProcessSaleRequestDTO.SaleLineDTO>emptyList();
		Customer customer = customerOf(request, pending);
		Set<Integer> verified = checkItemDiscounts(lines, stored, customer, pending, request.getConventionCardNumber() != null);
		for (int i = 0; i < lines.size(); i++) {
			ProcessSaleRequestDTO.SaleLineDTO line = lines.get(i);
			if (!verified.contains(i) && discounted(line.getDiscountPercentage(), line.getDiscountAmount())
					&& !verifiedLineSource(line, customer) && !creditedLine(line, stored)) {
				require(BadgePermission.APPLY_LINE_DISCOUNT, line.getTillGrant(), i, user, session, ref, rolePassed);
			}
		}
		if (discounted(request.getDiscountPercentage(), request.getDiscountAmount()) && !verifiedHeaderSource(request)
				&& !creditedHeader(request, pending)) {
			require(BadgePermission.APPLY_TOTAL_DISCOUNT, request.getTillGrant(), null, user, session, ref, rolePassed);
		}
	}

	/**
	 * 3.12.0 (ZEN): a line above its item's discount of now: lowered or stopped (its end passed) while the cart was open. Not a
	 * cashier's discount: no right is asked and none lets it pass, the till prices the ticket again
	 * ({@link ItemDiscountChangedRefusal}, before any grant is used). Only while the ERP's discounts are not used: then a
	 * SALES_DISCOUNT can only be the item's own; with them the line needs APPLY_LINE_DISCOUNT, as before. What the pending
	 * ticket held passes. Each line is priced once.
	 * <p>
	 * Also a line below it: raised or started meanwhile, what the ticket held included ({@link #below}): the customer gets the
	 * discount of now, the cashier is told, as for a lowered one.
	 * @param card a convention's card is on the ticket: its limit may give a line a part of its price only
	 * @return the lines verified here, by their place: not to be verified again
	 */
	private Set<Integer> checkItemDiscounts(List<ProcessSaleRequestDTO.SaleLineDTO> lines, List<SalesLine> stored, Customer customer,
			SalesHeader pending, boolean card) {
		Set<Integer> verified = new HashSet<>();
		if (pricingService == null || pricingService.usesErpDiscounts()) {
			return verified;
		}
		ItemDiscountsOfDay discounts = pricingService.itemDiscountsOn(LocalDate.now());
		List<Map<String, Object>> changed = new ArrayList<>();
		for (int i = 0; i < lines.size(); i++) {
			ProcessSaleRequestDTO.SaleLineDTO line = lines.get(i);
			boolean own = SALES_DISCOUNT.equals(line.getDiscountSource())
					&& discounted(line.getDiscountPercentage(), line.getDiscountAmount());
			boolean above = own && !creditedLine(line, stored);
			if (line.getItemId() == null || !above && (discounts.none() || !mayBeBelow(line, own, card) || progressiveLine(line))) {
				continue;
			}
			Item item = itemRepository.findById(line.getItemId()).orElse(null);
			if (item == null) {
				continue;
			}
			Double now = listed(item, line, customer, discounts);
			boolean raised = below(now, line);
			if (!raised && (!above || covers(now, line))) {
				if (above) {
					verified.add(i);
				}
				continue;
			}
			Map<String, Object> entry = new LinkedHashMap<>();
			entry.put("lineIndex", i);
			entry.put("itemId", item.getId());
			entry.put("itemCode", item.getItemCode());
			entry.put("itemName", item.getName());
			entry.put("sent", raised && !discounted(line.getDiscountPercentage(), line.getDiscountAmount()) ? Double.valueOf(0)
					: line.getDiscountPercentage());
			entry.put("now", now == null ? 0.0 : now);
			if (raised) {
				entry.put("raised", true);
			}
			changed.add(entry);
		}
		if (!changed.isEmpty()) {
			throw new ItemDiscountChangedRefusal(changed, pending);
		}
		return verified;
	}

	/**
	 * 3.12.0: a line that must have its item's own discount at least: at that discount (own), without any, or at a promotion that
	 * gives less. Never a discount typed by the cashier, nor a line a "buy N, get M free" has (at full price, or with free pieces):
	 * its price depends on the whole cart. With a convention's card, not a line at a promotion: the card's limit may leave a part.
	 */
	private static boolean mayBeBelow(ProcessSaleRequestDTO.SaleLineDTO line, boolean own, boolean card) {
		if (own) {
			return true;
		}
		if (line.getFreeQuantity() != null && line.getFreeQuantity() > 0) {
			return false;
		}
		boolean discounted = discounted(line.getDiscountPercentage(), line.getDiscountAmount());
		return PROMOTION.equals(line.getDiscountSource()) ? discounted && !card
				: line.getDiscountSource() == null && !discounted && line.getPromotionId() == null;
	}

	/**
	 * 3.12.0, topic 3: a line at a progressive promotion: its amount depends on the whole cart, as the price of a line a "buy N,
	 * get M free" has (the engine keeps it there when the cart then pays less; the sale save prices it again, MemberSaleCheck).
	 * The promotion is one the save has read already. And a line at the percentage of a linked offer: one amount for the line,
	 * its gift's and what its other pieces take off.
	 */
	private boolean progressiveLine(ProcessSaleRequestDTO.SaleLineDTO line) {
		return PROMOTION.equals(line.getDiscountSource()) && line.getPromotionId() != null
				&& promotionRepository.findById(line.getPromotionId())
						.filter(p -> PromotionStepsRule.progressive(p) || com.digithink.zsretail.core.model.Promotion.isLinked(p)).isPresent();
	}

	/** The line's discount is less than its item's of now: by the percentage, else by the amount. */
	private static boolean below(Double now, ProcessSaleRequestDTO.SaleLineDTO line) {
		if (!positive(now)) {
			return false;
		}
		if (positive(line.getDiscountPercentage())) {
			return line.getDiscountPercentage() < now - EPSILON;
		}
		return !positive(line.getDiscountAmount()) || line.getDiscountAmount() < gross(line) * now / 100 - AMOUNT_BELOW;
	}

	/**
	 * A line's discount whose source the server verifies, so it needs no right: PROMOTION with its promotion (existing,
	 * active); SALES_PRICE or SALES_DISCOUNT when the price list gives this item, for this customer, a discount at least
	 * the line's percentage (PricingService, as POST /price-calculate), and the amount sent is not more than that percentage of
	 * the line. False for MANUAL, a missing or unknown source, or a claim the server cannot verify: the line then needs
	 * APPLY_LINE_DISCOUNT.
	 */
	boolean verifiedLineSource(ProcessSaleRequestDTO.SaleLineDTO line, Customer customer) {
		String source = line.getDiscountSource();
		if (PROMOTION.equals(source)) {
			return activePromotion(line.getPromotionId());
		}
		if (!SALES_PRICE.equals(source) && !SALES_DISCOUNT.equals(source)) {
			return false;
		}
		Item item = line.getItemId() == null ? null : itemRepository.findById(line.getItemId()).orElse(null);
		return item != null && covers(listed(item, line, customer, pricingService.itemDiscountsOn(LocalDate.now())), line);
	}

	/** The discount percentage the price list gives the line's item, for this customer; null: none. */
	private Double listed(Item item, ProcessSaleRequestDTO.SaleLineDTO line, Customer customer, ItemDiscountsOfDay discounts) {
		PricingResult priceList = pricingService.calculateItemPrice(item, customer, line.getQuantity(), null, discounts);
		return priceList == null ? null : priceList.getDiscountPercentage();
	}

	/** The line's discount is not more than the one listed. */
	private boolean covers(Double listed, ProcessSaleRequestDTO.SaleLineDTO line) {
		if (line.getDiscountPercentage() == null && !pricingService.usesErpDiscounts()) {
			return false; // 3.12.0: an amount alone (never the till's): the item's own discount is a percentage
		}
		return positive(listed) && (line.getDiscountPercentage() == null ? within(line, listed)
				: line.getDiscountPercentage() <= listed + EPSILON && within(line, line.getDiscountPercentage()));
	}

	/**
	 * 3.12.0: the discount amount of the line is not more than this percentage of it, VAT included, computed as the till does
	 * (Payment.vue, lineAmountsInclVat: a till's amount always passes; on hold the quantity counts the free pieces too, its amount
	 * not).
	 */
	static boolean within(ProcessSaleRequestDTO.SaleLineDTO line, double percentage) {
		if (!positive(line.getDiscountAmount())) {
			return true;
		}
		return line.getDiscountAmount() <= gross(line) * percentage / 100 + EPSILON;
	}

	/** The line at full price, VAT included. */
	private static double gross(ProcessSaleRequestDTO.SaleLineDTO line) {
		double unit = line.getUnitPrice() == null ? 0 : line.getUnitPrice();
		double vat = line.getVatPercent() == null ? 0 : line.getVatPercent();
		return line.getQuantity() == null ? 0 : Quantities.lineAmount(unit * (1 + vat / 100), line.getQuantity());
	}

	/** The header's discount the server verifies: PROMOTION with its cart promotion (existing, active). */
	boolean verifiedHeaderSource(ProcessSaleRequestDTO request) {
		return PROMOTION.equals(request.getDiscountSource()) && activePromotion(request.getPromotionId());
	}

	private boolean activePromotion(Long promotionId) {
		return promotionId != null && promotionRepository.findById(promotionId)
				.map(promotion -> !Boolean.FALSE.equals(promotion.getActive())).orElse(false);
	}

	/**
	 * The customer the till priced the lines for, as POST /price-calculate resolves it: the request's, else the stored
	 * ticket's, else the default customer (PASSENGER_CUSTOMER).
	 */
	private Customer customerOf(ProcessSaleRequestDTO request, SalesHeader pending) {
		if (request.getCustomerId() != null) {
			Customer customer = customerRepository.findById(request.getCustomerId()).orElse(null);
			if (customer != null) {
				return customer;
			}
		}
		if (pending != null && pending.getCustomer() != null) {
			return pending.getCustomer();
		}
		return customerService.getDefaultCustomer();
	}

	/** A return: the right to make it, or the grant of the scan at the Returns button (kept on the request, 3.9.1). */
	public void checkReturn(ProcessReturnRequestDTO request, UserAccount user, CashierSession session, String ref) {
		request.setReturnGrantUsed(null);
		request.setReturnGrantUsed(require(BadgePermission.MAKE_RETURN, request.getTillGrant(), null, user, session, ref,
				EnumSet.noneOf(BadgePermission.class)));
	}

	/**
	 * 3.9.1 (ZEN): the right of the return's type, after {@link #checkReturn} in the same request: CASH_REFUND (money given
	 * back) or ISSUE_RETURN_VOUCHER (a voucher given). It passes when the logged user's role holds it (ROLE); else when the
	 * badge that authorised this very return belongs to a role holding it (BADGE: one scan for one return); else on the
	 * grant of its own scan ({@code typeGrant}, BADGE); else 403 naming it.
	 */
	public void checkReturnType(ProcessReturnRequestDTO request, BadgePermission action, UserAccount user,
			CashierSession session, String ref) {
		checkWithReturn(request, action, request.getTypeGrant(), user, session, ref);
	}

	/**
	 * 3.12.0, the linked offers: a return that gives back another line of a ticket while a gift of that ticket is not returned
	 * (GiftReturnRule), after {@link #checkReturn} in the same request: RETURN_WITH_GIFT, as {@link #checkReturnType}: the
	 * role, else the badge that authorised this very return, else the grant of its own scan ({@code giftGrant}); else 403
	 * naming it.
	 */
	public void checkReturnWithGift(ProcessReturnRequestDTO request, UserAccount user, CashierSession session, String ref) {
		checkWithReturn(request, BadgePermission.RETURN_WITH_GIFT, request.getGiftGrant(), user, session, ref);
	}

	private void checkWithReturn(ProcessReturnRequestDTO request, BadgePermission action, String token, UserAccount user,
			CashierSession session, String ref) {
		TillGrant used = request.getReturnGrantUsed();
		if (used != null && !badgeService.roleHolds(user, action) && badgeService.roleHolds(used.getBadgeOwner(), action)) {
			badgeService.logBadgePass(used.getScannedBy(), used.getBadgeOwner(), used.getBadgeCode(), action, idOf(session));
			return;
		}
		require(action, token, null, user, session, ref, EnumSet.noneOf(BadgePermission.class));
	}

	/**
	 * 3.6.0: a pending ticket cancelled (its lines go with it): EMPTY_CART, as the till's "Vider le panier". The role
	 * holds it → logged (ROLE); else the grant of a scan asked for a request (BadgeAPI "forRequest") → used, logged
	 * (BADGE); else 403.
	 */
	public void checkPendingCancel(String token, UserAccount user, CashierSession session, String ref) {
		require(BadgePermission.EMPTY_CART, token, null, user, session, ref, EnumSet.noneOf(BadgePermission.class));
	}

	/**
	 * 3.2.0, POS machines step 5: a cash movement. The logged user's role holds CASH_MOVEMENT → it passes, logged (ROLE),
	 * authorised by the user; else a valid grant of a badge scan for this session → it passes, the grant used and the
	 * pass logged (BADGE), authorised by the badge's owner; else {@link TillRightRequiredException} (403).
	 */
	public Pass checkCashMovement(String token, UserAccount user, CashierSession session, String ref) {
		BadgePermission action = BadgePermission.CASH_MOVEMENT;
		if (badgeService.roleHolds(user, action)) {
			badgeService.logRolePass(user, action, idOf(session));
			return new Pass(com.digithink.zsretail.core.model.enumeration.GrantedBy.ROLE, user);
		}
		TillGrant grant = tillGrantService.valid(token, action, idOf(session), null);
		tillGrantService.consume(grant, ref, null);
		TillRequestGrants.keep(grant); // 3.4.0, event log: the event of this request names the badge's owner
		badgeService.logBadgePass(grant.getScannedBy(), grant.getBadgeOwner(), grant.getBadgeCode(), action,
				idOf(session));
		return new Pass(com.digithink.zsretail.core.model.enumeration.GrantedBy.BADGE, grant.getBadgeOwner());
	}

	/** 3.2.0, step 5: how a cash movement passed: ROLE (the user himself) or BADGE (the badge's owner). */
	public static final class Pass {
		private final com.digithink.zsretail.core.model.enumeration.GrantedBy grantedBy;
		private final UserAccount authorisedBy;

		public Pass(com.digithink.zsretail.core.model.enumeration.GrantedBy grantedBy, UserAccount authorisedBy) {
			this.grantedBy = grantedBy;
			this.authorisedBy = authorisedBy;
		}

		public com.digithink.zsretail.core.model.enumeration.GrantedBy getGrantedBy() {
			return grantedBy;
		}

		public UserAccount getAuthorisedBy() {
			return authorisedBy;
		}
	}

	/**
	 * Closing a session with a cash difference. True when it passes: the logged user confirmed the difference and his
	 * role holds the right (ROLE), or a valid grant came (BADGE, used). False when neither a confirmation nor a grant
	 * came: the caller shows the difference (CASH_DISCREPANCY). {@link TillRightRequiredException} when a confirmation
	 * came from a role without the right, or the grant is not valid.
	 */
	public boolean closeWithDifference(UserAccount actor, CashierSession session, boolean confirmed, String token) {
		BadgePermission action = BadgePermission.CLOSE_SESSION_WITH_DISCREPANCY;
		if (confirmed && badgeService.roleHolds(actor, action)) {
			badgeService.logRolePass(actor, action, idOf(session));
			return true;
		}
		if (token != null && !token.trim().isEmpty()) {
			useGrant(action, token, null, session, "CLOSE " + (session != null ? session.getSessionNumber() : ""));
			return true;
		}
		if (confirmed) {
			throw new TillRightRequiredException(action, Reason.NO_GRANT, null);
		}
		return false;
	}

	/** The grant used, null when the role holds the right. */
	private TillGrant require(BadgePermission action, String token, Integer lineIndex, UserAccount user,
			CashierSession session, String ref, Set<BadgePermission> rolePassed) {
		if (badgeService.roleHolds(user, action)) {
			if (rolePassed.add(action)) {
				badgeService.logRolePass(user, action, idOf(session));
			}
			return null;
		}
		return useGrant(action, token, lineIndex, session, ref);
	}

	private TillGrant useGrant(BadgePermission action, String token, Integer lineIndex, CashierSession session, String ref) {
		TillGrant grant = tillGrantService.valid(token, action, idOf(session), lineIndex);
		tillGrantService.consume(grant, ref, lineIndex);
		TillRequestGrants.keep(grant); // 3.4.0, event log: the event of this request names the badge's owner
		badgeService.logBadgePass(grant.getScannedBy(), grant.getBadgeOwner(), grant.getBadgeCode(), action,
				idOf(session));
		return grant;
	}

	/** A discount: a percentage or an amount above 0.001, whatever its source. */
	static boolean discounted(Double percentage, Double amount) {
		return positive(percentage) || positive(amount);
	}

	/**
	 * A line discount the pending ticket held for the same item: not a larger percentage (with an amount not above it), else not
	 * a larger amount.
	 */
	static boolean creditedLine(ProcessSaleRequestDTO.SaleLineDTO line, List<SalesLine> stored) {
		for (SalesLine held : stored) {
			if (held.getItem() == null || line.getItemId() == null || !line.getItemId().equals(held.getItem().getId())) {
				continue;
			}
			Double percentage = line.getDiscountPercentage();
			if (notAbove(percentage != null && within(line, percentage) ? percentage : null, line.getDiscountAmount(),
					held.getDiscountPercentage(), held.getDiscountAmount())) {
				return true;
			}
		}
		return false;
	}

	/** The header discount the pending ticket held: not a larger percentage, else not a larger amount. */
	static boolean creditedHeader(ProcessSaleRequestDTO request, SalesHeader pending) {
		return pending != null && notAbove(request.getDiscountPercentage(), request.getDiscountAmount(),
				pending.getDiscountPercentage(), pending.getDiscountAmount());
	}

	/** A percentage asked is compared with the one held, else (or when none was held) the amount with the amount. */
	static boolean notAbove(Double percentage, Double amount, Double heldPercentage, Double heldAmount) {
		if (positive(percentage) && positive(heldPercentage) && percentage <= heldPercentage + EPSILON) {
			return true;
		}
		return positive(amount) && positive(heldAmount) && amount <= heldAmount + EPSILON;
	}

	/** The session of the request (null: none open; a grant then never counts). */
	private static Long idOf(CashierSession session) {
		return session != null ? session.getId() : null;
	}

	private static boolean positive(Double value) {
		return value != null && value > EPSILON;
	}
}
