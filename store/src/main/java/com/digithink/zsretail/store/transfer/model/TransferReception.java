package com.digithink.zsretail.store.transfer.model;

import java.time.LocalDate;
import java.time.LocalDateTime;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.EnumType;
import javax.persistence.Enumerated;
import javax.persistence.Index;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, Réception transfert: one reception of a transfer the ERP shipped to this store (a store table only;
 * db/3.6.0/transfer-reception.sql, in Hibernate's form: TransferReceptionTableTest). The header is copied from the ERP
 * when the reception is opened; the counts are on its lines (TransferReceptionLine).
 * <p>
 * Every text column is nvarchar (the driver sends nvarchar parameters), but for the audit columns of _BaseEntity and
 * {@code validated_by} (a user name, as created_by: varchar(255)). At most one IN_PROGRESS or TO_VERIFY reception per
 * transfer: the filtered unique index ux_transfer_reception_open, made by the script only (Hibernate cannot write a
 * filtered index). Never deleted.
 */
@Entity
@Table(name = "transfer_reception",
		indexes = @Index(name = "ix_transfer_reception_created", columnList = "created_at desc"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class TransferReception extends _BaseEntity {

	/** The ERP's id of the transfer (Business Central: a GUID). */
	public static final int ERP_ID_LENGTH = 50;
	public static final int NUMBER_LENGTH = 20;
	public static final int LOCATION_CODE_LENGTH = 10;
	public static final int LOCATION_NAME_LENGTH = 100;
	public static final int LAST_ERROR_LENGTH = 1000;
	public static final int LAST_ERROR_CODE_LENGTH = 40;

	@Nationalized
	@Column(name = "bc_transfer_id", nullable = false, length = ERP_ID_LENGTH)
	private String bcTransferId;

	@Nationalized
	@Column(name = "transfer_no", nullable = false, length = NUMBER_LENGTH)
	private String transferNo;

	@Nationalized
	@Column(name = "transfer_from_code", length = LOCATION_CODE_LENGTH)
	private String transferFromCode;

	@Nationalized
	@Column(name = "transfer_from_name", length = LOCATION_NAME_LENGTH)
	private String transferFromName;

	/** The store's location (General setup DEFAULT_LOCATION when the reception was opened). */
	@Nationalized
	@Column(name = "transfer_to_code", nullable = false, length = LOCATION_CODE_LENGTH)
	private String transferToCode;

	@Column(name = "shipment_date")
	private LocalDate shipmentDate;

	@Column(name = "receipt_date")
	private LocalDate receiptDate;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false, columnDefinition = "nvarchar(20)")
	private TransferReceptionStatus status = TransferReceptionStatus.IN_PROGRESS;

	/** The receipt's posting date: the store's date of the day of the validation, set by the server. */
	@Column(name = "posting_date")
	private LocalDate postingDate;

	@Column(name = "validated_by")
	private String validatedBy;

	@Column(name = "validated_at")
	private LocalDateTime validatedAt;

	/** The ERP's receipt number (Business Central: the posted transfer receipt). */
	@Nationalized
	@Column(name = "bc_receipt_no", length = NUMBER_LENGTH)
	private String bcReceiptNo;

	/** The ERP's answer: nothing of the transfer is still in transit. */
	@Column(name = "completely_received")
	private Boolean completelyReceived;

	/** VALIDATED by reading the ERP again after an unknown answer (TO_VERIFY), not by the receipt's own answer. */
	@Column(name = "verified_by_reading")
	private Boolean verifiedByReading;

	/** The last refusal or failure of the ERP, as the page shows it; empty once received. */
	@Nationalized
	@Column(name = "last_error", length = LAST_ERROR_LENGTH)
	private String lastError;

	/**
	 * The code of last_error (a TransferReceptionException code: ERP_REFUSED, ERP_UNREACHABLE, TO_VERIFY,
	 * TRANSFER_CHANGED..., or NOT_RECEIVED, RECEIVED_DIFFERENTLY after a verification), for the page to show it in its
	 * language; with ERP_REFUSED, last_error is the ERP's own message. Empty with last_error, and on a row without a code
	 * (an unexpected failure): the page then shows last_error.
	 */
	@Nationalized
	@Column(name = "last_error_code", length = LAST_ERROR_CODE_LENGTH)
	private String lastErrorCode;
}
