package com.digithink.zsretail.erp.api.dto;

import java.math.BigDecimal;
import java.time.LocalDate;

import lombok.Data;

/**
 * 3.6.0 (a session posted whole, ParaFendri's posClosings): one payment of the session, as the store sends it: its
 * method's code (the ERP's payment class), its amount (cash: received minus the ticket's change), its ticket and, when
 * stored, the title number, due date and drawer's name. The ERP's customer is the connector's to fill.
 */
@Data
public class ErpClosingPaymentDTO {

	private String paymentClass;
	private BigDecimal amount;
	private String ticketNo;
	private String titleNo;
	private LocalDate dueDate;
	private String drawerName;
}
