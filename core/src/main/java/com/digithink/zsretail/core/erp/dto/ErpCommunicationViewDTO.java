package com.digithink.zsretail.core.erp.dto;

import java.time.LocalDateTime;

import com.digithink.zsretail.core.erp.enumeration.ErpCommunicationStatus;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncOperation;

import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ErpCommunicationViewDTO {

	private Long id;
	private ErpSyncOperation operation;
	private ErpCommunicationStatus status;
	private String url;
	/** 3.6.0: the HTTP method and status of one call; null on a row that is not one call. */
	private String httpMethod;
	private Integer httpStatus;
	private String errorMessage;
	private LocalDateTime startedAt;
	private LocalDateTime completedAt;
	private Long durationMs;
	private String requestPayload;
	private String responsePayload;
}


