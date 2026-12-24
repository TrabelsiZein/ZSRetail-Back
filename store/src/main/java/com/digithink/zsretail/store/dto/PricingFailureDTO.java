package com.digithink.zsretail.store.dto;

import java.util.ArrayList;
import java.util.List;

import lombok.Data;

/**
 * 3.12.0: body of POST /price-calculate/failed: a calculation that failed at the POS and stopped the payment, for the back end's log only
 * (nothing saved). Every field is optional.
 */
@Data
public class PricingFailureDTO {

	/** Where the cashier was stopped: PAYMENT (the payment page), POS ("Paiement") or TABLES ("Retour aux tables"). */
	private String place;

	/** What the page got: the back end's message, or its own ("Network Error", "timeout of 30000ms exceeded"). */
	private String error;

	/** The HTTP status; null when no answer came. */
	private Integer status;

	/** The POS's clock when it failed: the line may come later, once the network is back. */
	private String at;

	/** The cart's id, as in the event log and with the sale. */
	private String cartId;

	/** The held ticket the cart comes from; null for a new one. */
	private String heldTicket;

	/** The cart as its calculation was asked. */
	private CartCalculateRequestDTO cart;

	/** The items' codes, in the order of the cart's lines. */
	private List<String> itemCodes = new ArrayList<>();
}
