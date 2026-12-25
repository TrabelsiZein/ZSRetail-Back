package com.digithink.zsretail.store.controller;

import java.util.Map;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.service.TaxStampRule;
import com.digithink.zsretail.core.utils.Quantities;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PriceCalculateRequestDTO;
import com.digithink.zsretail.store.dto.PriceCalculateResponseDTO;
import com.digithink.zsretail.store.dto.PricingFailureDTO;
import com.digithink.zsretail.store.service.PromotionCalculationService;

import lombok.extern.log4j.Log4j2;

/**
 * POS Promotion Calculation Engine endpoints.
 *
 * POST /price-calculate   — per-item price (called on scan, qty change, customer change)
 * POST /cart-calculate    — cart-level promotion (called at payment redirect or CART promo code)
 * GET  /promo-code/{code} — validate a cashier-entered promo code
 */
@RestController
@RequestMapping("price-calculate")
@Log4j2
public class PriceCalculateController {

	@Autowired
	private PromotionCalculationService promotionCalculationService;

	@Autowired
	private TaxStampRule taxStampRule;

	/**
	 * Calculate the final price for a single item.
	 *
	 * Request: { itemId, quantity, customerId, appliedCodes }
	 * Response: { unitPrice, discountPercentage, discountAmount, freeQuantity,
	 *             promotionName, promotionType, source, ... }
	 *
	 * Precedence: SalesPrice > SalesDiscount > Promotion > BasePrice
	 */
	@PostMapping
	public ResponseEntity<?> calculateItemPrice(@RequestBody PriceCalculateRequestDTO request) {
		try {
			log.info("PriceCalculateController::calculateItemPrice: itemId={}, qty={}, customerId={}",
					request.getItemId(), request.getQuantity(), request.getCustomerId());

			if (request.getItemId() == null) {
				return ResponseEntity.badRequest().body(Map.of("error", "itemId is required"));
			}

			PriceCalculateResponseDTO response = promotionCalculationService.calculateItemPrice(
					request.getItemId(),
					request.getQuantity(),
					request.getCustomerId(),
					request.getAppliedCodes(),
					request.getCartLines(),
					request.getConventionCardNumber(),
					request.getLoyaltyMemberId());

			return ResponseEntity.ok(response);

		} catch (IllegalArgumentException e) {
			log.warn("PriceCalculateController::calculateItemPrice:badRequest: {}", e.getMessage());
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("PriceCalculateController::calculateItemPrice:error: {}. {}. Item {} x {}{}, cart of {}", e.getMessage(),
					CartFailureText.who(), request.getItemId(), request.getQuantity(),
					CartFailureText.ticket(request.getCustomerId(), request.getLoyaltyMemberId(), request.getConventionCardNumber(),
							request.getAppliedCodes()),
					CartFailureText.lines(request.getCartLines(), null), e); // 3.12.0: the cart
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", "Calculation failed: " + e.getMessage()));
		}
	}

	/**
	 * 3.11.0 (ZEN, point 5): the promotions of one item explained, at the till: the same body as POST /price-calculate (the
	 * item, its quantity, the cart's lines, the promo codes, the member, the card), so the answer never contradicts the cart;
	 * the item may be in the cart or not. Answer: ItemPromotionsExplanationDTO (price: the price call's own answer). Any
	 * logged user, as the price call. docs/modules/promotion.md, "The promotions of an item".
	 */
	@PostMapping("/explain")
	public ResponseEntity<?> explainItemPromotions(@RequestBody PriceCalculateRequestDTO request) {
		try {
			if (request.getItemId() == null) {
				return ResponseEntity.badRequest().body(Map.of("error", "itemId is required"));
			}
			return ResponseEntity.ok(promotionCalculationService.explainItemPromotions(request.getItemId(),
					request.getQuantity(), request.getCustomerId(), request.getAppliedCodes(), request.getCartLines(),
					request.getConventionCardNumber(), request.getLoyaltyMemberId()));
		} catch (IllegalArgumentException e) {
			log.warn("PriceCalculateController::explainItemPromotions:badRequest: {}", e.getMessage());
			return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
		} catch (Exception e) {
			log.error("PriceCalculateController::explainItemPromotions:error: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", "Explanation failed: " + e.getMessage()));
		}
	}

	/**
	 * 3.11.0 (ZEN, point 5): the block "Promotions" of the store's item card: the promotions in force and to come that reach
	 * the item, explained for a plain ticket (one piece, the default customer, no promo code, no member, no card).
	 */
	@GetMapping("/explain/{itemId}")
	public ResponseEntity<?> explainForItemCard(@PathVariable Long itemId) {
		PriceCalculateRequestDTO plain = new PriceCalculateRequestDTO();
		plain.setItemId(itemId);
		plain.setQuantity(java.math.BigDecimal.ONE);
		return explainItemPromotions(plain);
	}

	/**
	 * Calculate the best CART-scope promotion for the current cart.
	 * Called: (1) when cashier clicks "Proceed to Payment", (2) when a CART-scoped promo code is entered.
	 *
	 * Request: { customerId, cartTotal, cartItems, appliedCodes }
	 * Response: { promotionName, cartDiscountAmount, discountPercentage, finalTotal }
	 *
	 * 3.12.0: every till sends its total with the fiscal stamp in, and finalTotal is answered with it. The stamp is taken out
	 * here, and only here: the engine's total is the goods (the split bill and MemberSaleCheck give it theirs), so a ticket
	 * promotion's percentage and its minimum amount never count it. The stamp off: the total as sent.
	 */
	@PostMapping("/cart")
	public ResponseEntity<?> calculateCartPromotion(@RequestBody CartCalculateRequestDTO request) {
		try {
			log.info("PriceCalculateController::calculateCartPromotion: cartTotal={}, codes={}",
					request.getCartTotal(), request.getAppliedCodes());

			Double sent = request.getCartTotal();
			double stamp = sent != null && sent > 0 ? taxStampOf(request) : 0.0;
			CartCalculateResponseDTO response = promotionCalculationService.calculateCartPromotion(
					stamp > 0 ? Double.valueOf(Quantities.roundAmount(Math.max(0.0, sent - stamp))) : sent,
					request.getCartItems(),
					request.getAppliedCodes(),
					request.getCustomerId(),
					request.getConventionCardNumber(),
					request.getLoyaltyMemberId());
			if (stamp > 0) {
				response.setFinalTotal(Quantities.roundAmount(response.getFinalTotal() + stamp));
			}

			return ResponseEntity.ok(response);

		} catch (Exception e) {
			log.error("PriceCalculateController::calculateCartPromotion:error: {}. {}. {}", e.getMessage(), CartFailureText.who(),
					CartFailureText.of(request, null), e); // 3.12.0: the cart
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", "Cart calculation failed: " + e.getMessage()));
		}
	}

	/** 3.12.0: the stamp in the till's total: the one it tells when it was in force (TaxStampRule.ofTicket), else the present one. */
	private double taxStampOf(CartCalculateRequestDTO request) {
		return request.getTaxStampAmount() == null ? taxStampRule.amount()
				: taxStampRule.ofTicket(request.getTaxStampAmount(), taxStampRule::amount);
	}

	/**
	 * 3.12.0: a calculation that failed at the POS and stopped the payment, written in the log with its cart, the ones that never came here
	 * included (no network, no answer in time, an error of the page). Sent by the page (ZSRetail-Front libs/pricing-failure.js). Nothing is
	 * saved or read.
	 */
	@PostMapping("/failed")
	public ResponseEntity<Void> calculationFailed(@RequestBody PricingFailureDTO failure) {
		log.error(CartFailureText.of(failure));
		return ResponseEntity.noContent().build();
	}

	/**
	 * Validate a promo code entered by the cashier.
	 * Returns promotion metadata so the frontend knows:
	 *   - which cart items to re-calculate (for ITEM/FAMILY/SUBFAMILY scope)
	 *   - to call /cart-calculate (for CART scope)
	 *
	 * Response when valid:
	 *   { valid: true, scope, promotionType, benefitType, itemId, itemFamilyId, itemSubFamilyId, ... }
	 * Response when invalid:
	 *   { valid: false, reason: "NOT_FOUND" | "INACTIVE" | "EXPIRED" | "NOT_A_PROMO_CODE" | ... }
	 */
	@GetMapping("/promo-code/{code}")
	public ResponseEntity<?> validatePromoCode(@PathVariable String code,
			@RequestParam(required = false) String conventionCardNumber,
			@RequestParam(required = false) Long loyaltyMemberId) {
		try {
			log.info("PriceCalculateController::validatePromoCode: code={}", code);
			// 3.6.0, B2: a reserved promotion's code is valid only with a card of its convention (RESERVED_TO_CONVENTION);
			// 3.10.0, B3: one for loyalty members only with a member it is for (RESERVED_TO_MEMBERS, _MEMBER_LEVELS)
			Map<String, Object> result = promotionCalculationService.validatePromoCode(code, conventionCardNumber,
					loyaltyMemberId);
			return ResponseEntity.ok(result);
		} catch (Exception e) {
			log.error("PriceCalculateController::validatePromoCode:error: {}", e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
					.body(Map.of("error", "Validation failed: " + e.getMessage()));
		}
	}
}
