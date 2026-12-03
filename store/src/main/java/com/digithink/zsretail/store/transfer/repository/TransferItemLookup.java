package com.digithink.zsretail.store.transfer.repository;

import java.util.Collection;
import java.util.List;

import org.springframework.data.repository.Repository;

import com.digithink.zsretail.core.model.Item;

/**
 * 3.6.0, Réception transfert: the local items of a transfer's lines, read once when a reception is opened (a handful of
 * queries for the whole transfer, not one per line). An ERP item number is the item code (ParaFendri: item code = ERP id
 * = itemNo), else the ERP id; a line with a variant is the item of that NAV item number and variant (ZEN's form).
 */
public interface TransferItemLookup extends Repository<Item, Long> {

	List<Item> findByItemCodeIn(Collection<String> itemCodes);

	List<Item> findByErpExternalIdIn(Collection<String> erpExternalIds);

	List<Item> findByNavItemNoIn(Collection<String> navItemNos);

	List<Item> findByIdIn(Collection<Long> ids);

	/** A scanned code that is no barcode: the item of that code. */
	java.util.Optional<Item> findFirstByItemCode(String itemCode);
}
