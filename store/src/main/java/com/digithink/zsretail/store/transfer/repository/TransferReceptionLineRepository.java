package com.digithink.zsretail.store.transfer.repository;

import java.util.List;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.store.transfer.model.TransferReceptionLine;

/** 3.6.0, Réception transfert: the lines of the receptions. */
public interface TransferReceptionLineRepository extends _BaseRepository<TransferReceptionLine, Long> {

	/** The lines of a reception in the ERP's order (line number, then as copied). */
	List<TransferReceptionLine> findByReception_IdOrderByLineNoAscIdAsc(Long receptionId);
}
