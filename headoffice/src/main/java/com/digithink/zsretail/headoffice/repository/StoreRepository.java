package com.digithink.zsretail.headoffice.repository;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.digithink.zsretail.core.repository._BaseRepository;
import com.digithink.zsretail.headoffice.model.Store;

public interface StoreRepository extends _BaseRepository<Store, Long> {

	Optional<Store> findByCodeIgnoreCase(String code);

	/** Invoices from the ERP: the store whose ERP customer number is this one (unique, any case). */
	Optional<Store> findByErpCustomerNoIgnoreCase(String erpCustomerNo);

	/** Item variants (ZEN), step 9: every ERP customer number of a store (active or not), as stored. */
	@Query("select s.erpCustomerNo from Store s where s.erpCustomerNo is not null")
	List<String> findErpCustomerNumbers();

	/** Step 6: the stores whose selling price list is this one. */
	@Query("select s.id from Store s where s.sellingPriceListId = :listId")
	List<Long> findIdsBySellingPriceListId(@Param("listId") Long listId);

	long countBySellingPriceListId(Long listId);

	/** Step 7B: how many stores have this supply price list. */
	long countBySupplyPriceListId(Long listId);

	/** Stock points, step 1: how many stores have this stock point. */
	long countByStockPointId(Long stockPointId);

	/** Stock points, step 3a: the stores whose stock point is this one. */
	@Query("select s.id from Store s where s.stockPointId = :pointId")
	List<Long> findIdsByStockPointId(@Param("pointId") Long pointId);

	/**
	 * Heartbeat (task 1.4): writes lastContact and appVersion only, by id. A bulk update skips {@code @PreUpdate},
	 * so updatedAt is unchanged. Returns the number of rows updated. Task 3.6: in the same update, what the store owns
	 * (null = unknown), see Store.
	 */
	@Modifying
	@Query("update Store s set s.lastContact = :lastContact, s.appVersion = :appVersion,"
			+ " s.ownerCatalogue = :catalogue, s.ownerCustomers = :customers, s.ownerPromotions = :promotions,"
			+ " s.ownerLoyalty = :loyalty, s.ownerSupply = :supply, s.reportedSalesUpstreams = :upstreams,"
			+ " s.loyaltyEnabled = :loyaltyEnabled, s.ownerPaymentMethods = :payments, s.paymentMethodsVersion = :paymentsVersion,"
			+ " s.paymentMethodsRefused = :paymentsRefused, s.paymentMethodsRefusal = :paymentsRefusal,"
			+ " s.paymentMethodCodes = :paymentCodes, s.ownerSellers = :sellers, s.ownerUsers = :users where s.id = :id")
	int updateContact(@Param("id") Long id, @Param("lastContact") LocalDateTime lastContact,
			@Param("appVersion") String appVersion, @Param("catalogue") String catalogue,
			@Param("customers") String customers, @Param("promotions") String promotions,
			@Param("loyalty") String loyalty, @Param("supply") String supply, @Param("upstreams") String upstreams,
			@Param("loyaltyEnabled") Boolean loyaltyEnabled, @Param("payments") String payments,
			@Param("paymentsVersion") String paymentsVersion, @Param("paymentsRefused") String paymentsRefused,
			@Param("paymentsRefusal") String paymentsRefusal, @Param("paymentCodes") String paymentCodes,
			@Param("sellers") String sellers, @Param("users") String users);

	/** 3.12.0: the discounts per item the store says it has; its time only when the number changes. */
	@Modifying
	@Query("update Store s set s.itemDiscountsVersion = :version, s.itemDiscountsReceivedAt = :when where s.id = :id and"
			+ " (s.itemDiscountsVersion is null or s.itemDiscountsVersion <> :version)")
	int updateItemDiscounts(@Param("id") Long id, @Param("version") Long version, @Param("when") LocalDateTime when);

	/**
	 * What the store reported last, read before a heartbeat's update: one row {appVersion, ownerLoyalty, loyaltyEnabled,
	 * paymentMethodCodes}, each null when unknown; none for an unknown id. 3.6.0, D4: the version; 3.10.0: the two loyalty
	 * values; 3.12.0: the codes of its fixed payment methods.
	 */
	@Query("select s.appVersion, s.ownerLoyalty, s.loyaltyEnabled, s.paymentMethodCodes from Store s where s.id = :id")
	List<Object[]> findReported(@Param("id") Long id);

	/**
	 * 3.6.0, conventions step 6, N1: the stores whose reported promotions are the head office's (ho_store.owner_promotions
	 * HEAD_OFFICE, from their heartbeat): the only ones a card's network count reads. A few rows.
	 */
	@Query("select s.id from Store s where s.ownerPromotions = 'HEAD_OFFICE'")
	List<Long> promotionsFromHeadOfficeIds();
}
