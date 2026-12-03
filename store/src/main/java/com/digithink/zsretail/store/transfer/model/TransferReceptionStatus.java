package com.digithink.zsretail.store.transfer.model;

/**
 * 3.6.0, Réception transfert: where a reception stands. IN_PROGRESS (counted by scan), TO_VERIFY (the receipt was sent
 * to the ERP and its answer is not known: read again before anything else), VALIDATED (received in the ERP), CANCELLED
 * (given up before the receipt; the ERP's quantities to receive set back to 0). At most one IN_PROGRESS or TO_VERIFY
 * reception per transfer (the filtered unique index ux_transfer_reception_open of db/3.6.0/transfer-reception.sql).
 */
public enum TransferReceptionStatus {
	IN_PROGRESS, TO_VERIFY, VALIDATED, CANCELLED
}
