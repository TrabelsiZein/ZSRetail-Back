package com.digithink.zsretail.core.model;

import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.PrePersist;
import javax.persistence.PreUpdate;
import javax.persistence.Transient;

import com.digithink.zsretail.core.model.enumeration.SynchronizationStatus;
import com.digithink.zsretail.core.model.enumeration.TransactionStatus;
import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * Sales header entity - represents sales orders/invoices/tickets
 */
@Entity
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class SalesHeader extends _BaseEntity {

	@Column(nullable = false, unique = true)
	private String salesNumber;

	@Column(nullable = false)
	private LocalDateTime salesDate = LocalDateTime.now();

	@ManyToOne
	@JoinColumn(name = "customer_id")
	private Customer customer;

	@ManyToOne
	@JoinColumn(name = "created_by_user")
	private UserAccount createdByUser;

	@ManyToOne
	@JoinColumn(name = "cashier_session_id")
	private CashierSession cashierSession;

	@ManyToOne
	@JoinColumn(name = "invoice_id")
	private InvoiceHeader invoice;

	/**
	 * Optional denormalized invoice number for reporting and quick access.
	 * Kept in sync with {@link InvoiceHeader#invoiceNumber}. 3.1.1 (ParaFendri, step 7): or the ERP's invoice number of a
	 * ticket prepared for an invoice and invoiced by the ERP (no InvoiceHeader then: invoice stays null; its PDF under
	 * app.upload.dir/erp-invoices, TicketExportService).
	 */
	private String invoiceNumber;

	@Enumerated(EnumType.STRING)
	private TransactionStatus status = TransactionStatus.PENDING;

	private Double subtotal;

	private Double taxAmount;

	private Double discountAmount;

	private Double discountPercentage;

	private Double totalAmount;

	private Double paidAmount;

	private Double changeAmount;

	private String paymentReference;

	private String notes;

	private LocalDateTime completedDate;

	// Transient field for display purposes
	@Transient
	private Long customerId;

	// Transient field for display purposes
	@Transient
	private Long createdByUserId;

	// Transient field for display purposes
	@Transient
	private Long cashierSessionId;

	/**
	 * 3.7.0, exchange part 3g: the head office's answers to this sale's voucher holds, by voucher number (the rest after
	 * each), set by the store's NetworkVouchers during the sale and read by its answer (the "reste" slip). Never saved,
	 * never in the JSON.
	 */
	@Transient
	@com.fasterxml.jackson.annotation.JsonIgnore
	@lombok.EqualsAndHashCode.Exclude
	@lombok.ToString.Exclude
	private java.util.Map<String, com.digithink.zsretail.core.link.dto.ForeignVoucherDTO> heldVouchers;

	@Enumerated(EnumType.STRING)
	private SynchronizationStatus synchronizationStatus = SynchronizationStatus.NOT_SYNCHED;

	private String erpNo; // Document_No from Dynamics NAV

	/**
	 * 3.6.0: the ERP already held a ticket under this number with another total (ErpAmountConflict): that total; null
	 * otherwise. The ticket stays TOTALLY_SYNCHED (never posted again) and is not invoiced (erpNo is not ours).
	 */
	@Column(name = "erp_conflict_amount")
	private Double erpConflictAmount;

	/** True when customer requested an invoice (Prepare Invoice) and fiscal registration was set */
	private Boolean invoiced = false;

	/** Fiscal registration number set when preparing invoice (mandatory for invoice) */
	private String fiscalRegistration;

	/** Optional customer name to use on the invoice (sent to NAV Bill_to_Name_2) */
	private String invoiceCustomerName;

	/** Loyalty cardholder attached to this sale (independent from Customer) */
	@ManyToOne
	@JoinColumn(name = "loyalty_member_id")
	private LoyaltyMember loyaltyMember;

	/**
	 * Origin of the header-level discount on this sale.
	 * Values: MANUAL | PROMOTION
	 * Null when no header discount was applied.
	 */
	@Column(name = "discount_source", length = 20)
	private String discountSource;

	/**
	 * Cart-level promotion that produced the header discount.
	 * Set only when discountSource = PROMOTION.
	 * groupItems/getItem are excluded from serialization here so ticket responses
	 * keep their pre-1.10 shape and never lazy-load the group member list.
	 */
	@ManyToOne
	@JoinColumn(name = "promotion_id")
	@JsonIgnoreProperties({"groupItems", "getItem", "extraDiscountPercentage", "extraStartDate", "extraEndDate", "parts",
			"giftLabel"})
	private Promotion promotion;

	/**
	 * 3.6.0, conventions step 2, part B3: the convention of the card on the ticket and the card (ConventionSaleCheck,
	 * written by the server at the save; null without a card, and while the module is off). Plain ids, no relation, no
	 * index (no query reads them yet); in the JSON only when set (a ticket without a card answers as before).
	 */
	@Column(name = "convention_id")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Long conventionId;

	@Column(name = "convention_card_id")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Long conventionCardId;

	/**
	 * 3.6.0, conventions limits L1 (ConventionUsage): the card's use. Null: no card, or no convention benefit (no
	 * convention line, no reserved ticket discount), and every held ticket; true: this ticket is the card's use; false: a
	 * convention benefit that is not a use (another part of its split table holds it, or a full return gave it back).
	 * Written by the server at the completing saves; counted on ix_sales_header_convention_card.
	 */
	@Column(name = "convention_use")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Boolean conventionUse;

	/**
	 * 3.7.0, exchange part 1b (docs/roadmap/exchange.md): the return this ticket was sold against in an exchange
	 * (ExchangeService), the same as {@link ReturnHeader#getExchangeSalesHeaderId()} the other way. Null: not an exchange
	 * (every ticket of before). A plain id, no relation, no index; in the JSON only when set.
	 */
	@Column(name = "exchange_return_id")
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL)
	private Long exchangeReturnId;

	/**
	 * Table number assigned to this ticket (used when table management is enabled).
	 * Null when table management is disabled or not applicable.
	 */
	@Column(name = "table_number")
	private Integer tableNumber;

	/**
	 * 3.12.0: the promo codes typed on a held ticket (a table's too), one per line, applied again by the till when it is taken
	 * back; null: none, and on every ticket paid (its promotions say it). Read and written with {@link #getAppliedCodes()}.
	 */
	@com.fasterxml.jackson.annotation.JsonIgnore
	@org.hibernate.annotations.Nationalized
	@Column(name = "applied_codes", length = APPLIED_CODES_LENGTH)
	private String appliedCodesText;

	/** Nine codes of the longest there can be (Promotion.code, 100). */
	public static final int APPLIED_CODES_LENGTH = 1000;

	/** The promo codes typed on the held ticket, in their order; empty: none. In the JSON only when there is one. */
	@com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_EMPTY)
	public java.util.List<String> getAppliedCodes() {
		return appliedCodesText == null ? java.util.Collections.emptyList() : java.util.Arrays.asList(appliedCodesText.split("\n"));
	}

	/** Each code once, blank ones left out; the ones past the column's length are left out (a hold is never refused for it). */
	public void setAppliedCodes(java.util.List<String> codes) {
		StringBuilder text = new StringBuilder();
		for (String code : new java.util.LinkedHashSet<>(codes == null ? java.util.Collections.<String>emptyList() : codes)) {
			String kept = code == null ? "" : code.trim();
			if (!kept.isEmpty() && text.length() + 1 + kept.length() <= APPLIED_CODES_LENGTH) {
				text.append(text.length() == 0 ? "" : "\n").append(kept);
			}
		}
		appliedCodesText = text.length() == 0 ? null : text.toString();
	}

	/** Points earned by the loyalty member from this sale */
	@Column(name = "loyalty_points_earned")
	private Integer loyaltyPointsEarned;

	/** Points redeemed by the loyalty member on this sale */
	@Column(name = "loyalty_points_redeemed")
	private Integer loyaltyPointsRedeemed;

	/** TND value of the loyalty points redeemed (deducted from total) */
	@Column(name = "loyalty_deduction_amount")
	private Double loyaltyDeductionAmount;

	/**
	 * 3.6.0, loyalty step 3: the goods money the member's points were earned on, written by LoyaltyService.earnPoints at
	 * the sale (both completion paths): the total less the fiscal stamp, times the share paid with methods that give
	 * points (rule C, step 4), to the millime. A flat programme also counts the stamp's share when it earns, as before.
	 * Returns remove points on it (pointsRemovedAfterReturn). Null: no member, or a ticket of before 3.6.0 (the return
	 * then reads the total less the stamp, as before).
	 */
	@Column(name = "loyalty_earn_base")
	private Double loyaltyEarnBase;

	/**
	 * 3.1.0 (test log I-07): the ticket's money amounts are stored to the millime, half up ({@link
	 * Quantities#roundAmount}), on every save; the discount percentage is not an amount and stays as sent.
	 */
	@PrePersist
	@PreUpdate
	public void roundAmounts() {
		subtotal = Quantities.roundAmountOrNull(subtotal);
		taxAmount = Quantities.roundAmountOrNull(taxAmount);
		discountAmount = Quantities.roundAmountOrNull(discountAmount);
		totalAmount = Quantities.roundAmountOrNull(totalAmount);
		paidAmount = Quantities.roundAmountOrNull(paidAmount);
		changeAmount = Quantities.roundAmountOrNull(changeAmount);
		loyaltyDeductionAmount = Quantities.roundAmountOrNull(loyaltyDeductionAmount);
	}
}
