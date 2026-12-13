package com.digithink.zsretail.core.link.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, exchange step 2, part 2b (docs/roadmap/exchange.md): the answer of GET /ho/tickets/{number}, a ticket as the
 * head office holds its copy, asked by another store taking part in the exchanges between stores: the store that sold it,
 * the ticket's figures, its lines with what is already returned of each (every store's returns counted) and what is left.
 * Whether it was sold with a convention card or a loyalty card is said, not detailed (part 2c refuses those for now).
 */
@Data
@NoArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ForeignTicketDTO {

	/** The selling store (ho_store.code, its DEFAULT_LOCATION) and its name. */
	private String storeCode;
	private String storeName;

	private String salesNumber;
	private LocalDateTime salesDate;
	private LocalDateTime completedDate;
	/** TransactionStatus name: COMPLETED or REFUNDED (the only ones a store copies). */
	private String status;
	private Double subtotal;
	private Double taxAmount;
	private Double discountAmount;
	private Double discountPercentage;
	private Double totalAmount;
	private String discountSource;
	private String promotionCode;
	private String customerCode;
	private String customerName;

	/** Sold with a convention card (the copy's conventionCardNumber set). */
	private boolean withConventionCard;

	/** Sold to a loyalty member (the copy's loyaltyCardNumber set). */
	private boolean withLoyaltyCard;

	/** 3.7.0, exchange 2e: the ticket's loyalty figures, only on a ticket sold with a loyalty card. */
	@JsonInclude(JsonInclude.Include.NON_NULL)
	private Loyalty loyalty;

	private List<Line> lines = new ArrayList<>();

	/**
	 * 3.7.0, exchange 2e: what a store giving back a ticket of another store needs to take back its loyalty points with
	 * the rules of the selling store (LoyaltyService: the share returned, the earn base, the tier, the cumulative rows):
	 * the ticket's points as its copy has them and what the earlier returns of the ticket already took, store by store.
	 */
	@Data
	@NoArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Loyalty {
		private String cardNumber;
		private String memberName;
		private Integer pointsEarned;
		private Integer pointsRedeemed;
		private Double deductionAmount;
		/** The goods money the points were earned on; null on a ticket of before 3.6.0 or a copy of before 2e. */
		private Double earnBase;
		/** The programme of the ticket's EARNED movement; null while the head office has not received it. */
		private String programCode;
		/** What the earlier returns of the ticket took, per store that made them (absent when none). */
		@JsonInclude(JsonInclude.Include.NON_EMPTY)
		private List<LoyaltyReturned> returnedBy = new ArrayList<>();
	}

	/** 3.7.0, exchange 2e: the points the returns of one store removed and gave back on the ticket. */
	@Data
	@NoArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class LoyaltyReturned {
		private String storeCode;
		private String storeName;
		private int pointsReversed;
		private int pointsGivenBack;
	}

	/** 3.7.0, exchange 2d: what one store returned of a line. */
	@Data
	@NoArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Returned {
		private String storeCode;
		private String storeName;
		private BigDecimal quantity;
	}

	/** One line of the ticket, as its copy, with its returned and remaining quantities. */
	@Data
	@NoArgsConstructor
	@JsonIgnoreProperties(ignoreUnknown = true)
	public static class Line {

		/** 1, 2, 3... as the ticket's copy (a return line's originalLineNo names it). */
		private Integer lineNo;
		private String itemCode;
		private String itemName;
		private BigDecimal quantity;
		/** Already returned, every store's COMPLETED returns of this ticket counted. */
		private BigDecimal returnedQuantity;
		/** quantity - returnedQuantity, never below 0. */
		private BigDecimal remainingQuantity;
		private Double unitPrice;
		private Double unitPriceIncludingVat;
		private Integer vatPercent;
		private Double vatAmount;
		private Double discountPercentage;
		private Double discountAmount;
		private String discountSource;
		private String promotionCode;
		private Double lineTotal;
		private Double lineTotalIncludingVat;
		private String sellerCode;
		private String sellerName;
		/**
		 * 3.7.0, exchange 2d: what each store returned of this line, the asking store included (the selling store's own
		 * return screen names the others); absent when nothing is returned.
		 */
		@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
		private List<Returned> returnedBy = new ArrayList<>();
		/** 3.7.0, exchange 2e: false on a line that earned no loyalty points; absent otherwise. */
		@JsonInclude(JsonInclude.Include.NON_NULL)
		private Boolean loyaltyEligible;
	}
}
