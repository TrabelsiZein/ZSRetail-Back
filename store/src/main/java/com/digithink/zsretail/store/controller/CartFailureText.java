package com.digithink.zsretail.store.controller;

import java.util.ArrayList;
import java.util.List;

import javax.servlet.http.HttpServletRequest;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.context.request.RequestAttributes;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.digithink.zsretail.store.dto.CartCalculateRequestDTO;
import com.digithink.zsretail.store.dto.CartCalculateRequestDTO.CartItemDTO;
import com.digithink.zsretail.store.dto.PricingFailureDTO;

/**
 * 3.12.0: a cart whose calculation failed, in words for the back end's log, so that support finds it: who, from which POS, the ticket, the
 * lines. One line of text whatever the POS sends; no query; a convention card by its last 4 characters.
 */
final class CartFailureText {

	private static final int MAX_LINES = 200;
	private static final int MAX_TEXT = 300;

	private CartFailureText() {
	}

	/** What the POS says of a calculation that stopped its payment. */
	static String of(PricingFailureDTO failure) {
		return "Payment blocked at the POS, the cart's calculation failed (" + text(failure.getPlace()) + ", " + text(failure.getAt())
				+ "): " + text(failure.getError())
				+ (failure.getStatus() == null ? " (no answer from the back end)" : " (HTTP " + failure.getStatus() + ")") + ". " + who()
				+ ", cart " + text(failure.getCartId()) + ", held ticket " + text(failure.getHeldTicket()) + ". "
				+ of(failure.getCart(), failure.getItemCodes());
	}

	/** The cart, as its calculation was asked. */
	static String of(CartCalculateRequestDTO cart, List<String> itemCodes) {
		if (cart == null) {
			return "Cart not sent";
		}
		return "Total " + cart.getCartTotal() + ticket(cart.getCustomerId(), cart.getLoyaltyMemberId(), cart.getConventionCardNumber(),
				cart.getAppliedCodes()) + ", " + lines(cart.getCartItems(), itemCodes);
	}

	/** Customer, member, card and promo codes of the ticket. */
	static String ticket(Long customerId, Long loyaltyMemberId, String card, List<String> codes) {
		return ", customer " + customerId + ", member " + loyaltyMemberId + ", card "
				+ (card == null || card.trim().isEmpty() ? "none" : "…" + text(card.trim().substring(Math.max(0, card.trim().length() - 4))))
				+ ", codes " + (codes == null ? "[]" : text(codes.toString()));
	}

	static String lines(List<CartItemDTO> items, List<String> itemCodes) {
		List<CartItemDTO> all = items == null ? new ArrayList<>() : items;
		StringBuilder said = new StringBuilder().append(all.size()).append(" line(s):");
		for (int i = 0; i < Math.min(all.size(), MAX_LINES); i++) {
			CartItemDTO line = all.get(i);
			if (line == null) {
				continue;
			}
			String code = itemCodes != null && i < itemCodes.size() ? itemCodes.get(i) : null;
			said.append(i == 0 ? " " : "; ").append("item ").append(line.getItemId()).append(code == null ? "" : " " + text(code)).append(" x ")
					.append(line.getQuantity()).append(" at ").append(line.getUnitPrice())
					.append(line.isManualDiscount() ? " (manual discount)" : "");
		}
		return said.append(all.size() > MAX_LINES ? "; …" : "").toString();
	}

	/** The user and the POS's address, from memory. */
	static String who() {
		Authentication user = SecurityContextHolder.getContext().getAuthentication();
		RequestAttributes attributes = RequestContextHolder.getRequestAttributes();
		HttpServletRequest request = attributes instanceof ServletRequestAttributes
				? ((ServletRequestAttributes) attributes).getRequest() : null;
		return "User " + (user == null ? "?" : text(user.getName())) + ", POS " + (request == null ? "?" : request.getRemoteAddr());
	}

	/** On one line, not too long: a text sent by a page never writes a line of its own in the log. */
	private static String text(String value) {
		if (value == null || value.trim().isEmpty()) {
			return "none";
		}
		String one = value.replaceAll("[\\p{Cntrl}\\u0085\\u2028\\u2029]+", " ").trim();
		return one.length() > MAX_TEXT ? one.substring(0, MAX_TEXT) + "…" : one;
	}
}
