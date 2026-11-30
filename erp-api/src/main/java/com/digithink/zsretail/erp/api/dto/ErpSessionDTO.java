package com.digithink.zsretail.erp.api.dto;

import lombok.Data;

@Data
public class ErpSessionDTO {

//	private String cashierExternalId; // Cashier user external ID from ERP
//	private String cashierUsername;
//	private LocalDateTime openedAt;
//	private LocalDateTime closedAt;
//	private String status; // OPENED, CLOSED, TERMINATED
//	private BigDecimal openingCash;
//	private BigDecimal realCash;
//	private BigDecimal posUserClosureCash;
//	private BigDecimal responsibleClosureCash;
//	private String verifiedByUsername; // Username of user who verified
//	private LocalDateTime verifiedAt;
//	private String verificationNotes;
//
//	// Additional fields for ERP export
//	private String responsibilityCenter;
//	private String locationExternalId;

	private String sessionNumber;
	private String locationCode;
	private Integer ticketCount;
	private Double closingAmount;
	private Integer returnCount;
	private Integer returnCashedCount;
	private Double returnCashedAmount;

	// 3.6.0 (a session posted whole with its payments, ParaFendri's posClosings): read by such a connector only
	/** The closing day (the cashier's closing). */
	private java.time.LocalDate postingDate;
	private String cashierName;
	/** What the cashier counted at the closing (CashierSession.posUserClosureCash). */
	private Double cashierClosingAmount;
	/** Who did the final closing (CashierSession.verifiedBy). */
	private String responsibleName;
	/** What the responsible counted (CashierSession.responsibleClosureCash). */
	private Double responsibleClosingAmount;
	/** One per payment sent, each with its ticket. */
	private java.util.List<ErpClosingPaymentDTO> payments = new java.util.ArrayList<>();

}
