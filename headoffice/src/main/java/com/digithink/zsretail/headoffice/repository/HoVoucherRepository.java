package com.digithink.zsretail.headoffice.repository;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.HoVoucher;

/** 3.7.0, exchange part 3c: the head office's voucher registry (ho_voucher). */
public interface HoVoucherRepository extends _BaseRepository<HoVoucher, Long> {

	Optional<HoVoucher> findByStoreIdAndVoucherNumber(Long storeId, String voucherNumber);

	/** Every store's voucher with this number, its store fetched (one query). */
	@Query("select v from HoVoucher v join fetch v.store where v.voucherNumber = :number order by v.id")
	List<HoVoucher> findAllByNumber(@Param("number") String number);

	/** The store's vouchers in this status (the snapshot closes those it does not name). */
	List<HoVoucher> findAllByStoreIdAndStatus(Long storeId, String status);

	/** The voucher's row locked until the transaction ends (a hold counts what is left under it), its store fetched. */
	@Lock(javax.persistence.LockModeType.PESSIMISTIC_WRITE)
	@Query("select v from HoVoucher v where v.id = :id")
	Optional<HoVoucher> lockById(@Param("id") Long id);

	/** The registry's rest: amount less the issuing store's own unchecked uses and the amount given up (HoVoucherRegistry.rest). */
	String REGISTRY_REST = "(coalesce(v.amount, 0) - coalesce(v.usedAmount, 0) - coalesce(v.forfeitedAmount, 0))";

	/** The uses held or confirmed through the head office, against the voucher's rest (HoNetworkVouchers.row). */
	String COUNTED_USES = "(select coalesce(sum(u.amount), 0) from HoVoucherUse u where u.voucher = v"
			+ " and u.status in ('HOLD', 'CONFIRMED'))";

	/**
	 * After the step 3 screen test: the page's status (HoNetworkVouchers.displayStatus), to the millime: OVER_USED the
	 * uses above the registry's rest; USED_UP nothing left; CLOSED and OPEN the stored status with something left. Null:
	 * every voucher; another value: none.
	 */
	String VIEW = "(:view is null"
			+ " or (:view = 'OVER_USED' and " + COUNTED_USES + " > " + REGISTRY_REST + " + 0.0005)"
			+ " or (:view = 'USED_UP' and " + COUNTED_USES + " >= " + REGISTRY_REST + " - 0.0005 and " + COUNTED_USES
			+ " <= " + REGISTRY_REST + " + 0.0005)"
			+ " or (:view in ('OPEN', 'CLOSED') and v.status = :view and " + COUNTED_USES + " < " + REGISTRY_REST
			+ " - 0.0005))";

	/** The page's filters, shared by the list and its Excel file (3.14.0). */
	String LIST_FILTERS = "(:storeId is null or v.store.id = :storeId) and " + VIEW
			+ " and (:number is null or upper(v.voucherNumber) like :number)";

	/** 3.14.0, the Excel file: how many vouchers it would have. */
	@Query("select count(v) from HoVoucher v where " + LIST_FILTERS)
	long countList(@Param("storeId") Long storeId, @Param("view") String view, @Param("number") String number);

	/** 3.14.0, the Excel file's second sheet: how many uses these vouchers have. */
	@Query("select count(x) from HoVoucherUse x join x.voucher v where " + LIST_FILTERS)
	long countListUses(@Param("storeId") Long storeId, @Param("view") String view, @Param("number") String number);

	/**
	 * 3.7.0, exchange part 3g: the network's vouchers for the "Bons du réseau" page, newest first, their store fetched;
	 * each filter ignored when null ({@code number}: a part of it, any case, given as %PART%). After the step 3 screen
	 * test, {@code view} is the page's status, not the stored one ({@link #VIEW}).
	 */
	@Query(value = "select v from HoVoucher v join fetch v.store s where " + LIST_FILTERS
			+ " order by v.voucherDate desc, v.id desc", countQuery = "select count(v) from HoVoucher v where " + LIST_FILTERS)
	Page<HoVoucher> search(@Param("storeId") Long storeId, @Param("view") String view, @Param("number") String number,
			Pageable page);

	/** After the step 3 screen test: the vouchers in this page status (the tiles "open" and "over-used"). */
	@Query("select count(v) from HoVoucher v where " + VIEW)
	long countByView(@Param("view") String view);
}
