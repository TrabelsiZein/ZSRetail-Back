package com.digithink.zsretail.store.transfer.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import lombok.Data;

/**
 * 3.6.0, Réception transfert: a reception with its lines and its totals. {@code scannedLineId}: after a scan, the line
 * it counted (the page shows it); null otherwise.
 */
@Data
public class TransferReceptionDTO {

	private Long id;
	private String transferNo;
	private String transferFromCode;
	private String transferFromName;
	private String transferToCode;
	private LocalDate shipmentDate;
	private LocalDate receiptDate;
	private String status;
	private LocalDate postingDate;
	private String validatedBy;
	private LocalDateTime validatedAt;
	private String bcReceiptNo;
	private Boolean completelyReceived;
	private Boolean verifiedByReading;
	private String lastError;
	private LocalDateTime createdAt;
	private String createdBy;
	private BigDecimal totalInTransit = BigDecimal.ZERO;
	private BigDecimal totalCounted = BigDecimal.ZERO;
	private Long scannedLineId;
	private List<TransferReceptionLineDTO> lines = new ArrayList<>();
}
