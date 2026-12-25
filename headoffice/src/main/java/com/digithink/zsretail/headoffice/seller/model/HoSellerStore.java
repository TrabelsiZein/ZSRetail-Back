package com.digithink.zsretail.headoffice.seller.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): one store a seller works in, as {@link com.digithink.zsretail.headoffice.model.HoPromotionStore}: no row, every
 * store (the ones created later too); with rows, only those stores.
 */
@Entity
@Table(name = "ho_seller_store",
		uniqueConstraints = @UniqueConstraint(name = "uk_ho_seller_store", columnNames = { "seller_id", "store_id" }))
@Data
@NoArgsConstructor
public class HoSellerStore {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** ho_seller.id. */
	@Column(name = "seller_id", nullable = false)
	private Long sellerId;

	/** ho_store.id. */
	@Column(name = "store_id", nullable = false)
	private Long storeId;

	public HoSellerStore(Long sellerId, Long storeId) {
		this.sellerId = sellerId;
		this.storeId = storeId;
	}
}
