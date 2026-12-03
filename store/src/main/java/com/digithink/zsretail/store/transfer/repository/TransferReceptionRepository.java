package com.digithink.zsretail.store.transfer.repository;

import java.util.Collection;
import java.util.Optional;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.transfer.model.TransferReception;
import com.digithink.zsretail.store.transfer.model.TransferReceptionStatus;

/** 3.6.0, Réception transfert: the receptions of the store (docs/modules/transfer-reception.md). */
public interface TransferReceptionRepository extends _BaseRepository<TransferReception, Long> {

	/** The open reception of a transfer (IN_PROGRESS or TO_VERIFY: at most one, ux_transfer_reception_open). */
	Optional<TransferReception> findFirstByTransferToCodeAndTransferNoAndStatusIn(String transferToCode,
			String transferNo, Collection<TransferReceptionStatus> statuses);
}
