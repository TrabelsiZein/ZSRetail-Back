package com.digithink.zsretail.store.transfer.dto;

import java.math.BigDecimal;

import lombok.Data;

/**
 * 3.6.0, Réception transfert: the answer of a scan (POST /{id}/scan) or a line reset (POST /{id}/lines/{lineId}/reset):
 * the reception's id and status, the one line counted or reset (as GET /{id} gives it), and the reception's totals. Not
 * the whole reception: the server reads that line, its item and the totals (one query), never every line.
 */
@Data
public class TransferReceptionCountDTO {

	private Long id;
	private String status;
	private TransferReceptionLineDTO line;
	private int lineCount;
	private BigDecimal totalInTransit = BigDecimal.ZERO;
	private BigDecimal totalCounted = BigDecimal.ZERO;
}
