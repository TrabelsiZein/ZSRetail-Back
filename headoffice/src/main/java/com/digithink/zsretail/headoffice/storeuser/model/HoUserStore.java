package com.digithink.zsretail.headoffice.storeuser.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import lombok.Data;
import lombok.NoArgsConstructor;

/** 3.13.0: one store a user works in, as {@code HoSellerStore}: no row, every store; with rows, only those stores. */
@Entity
@Table(name = "ho_user_store", uniqueConstraints = @UniqueConstraint(name = "uk_ho_user_store", columnNames = { "user_id", "store_id" }))
@Data
@NoArgsConstructor
public class HoUserStore {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	/** ho_user.id. */
	@Column(name = "user_id", nullable = false)
	private Long userId;

	/** ho_store.id. */
	@Column(name = "store_id", nullable = false)
	private Long storeId;

	public HoUserStore(Long userId, Long storeId) {
		this.userId = userId;
		this.storeId = storeId;
	}
}
