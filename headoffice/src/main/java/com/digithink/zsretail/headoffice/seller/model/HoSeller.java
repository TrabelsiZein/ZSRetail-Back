package com.digithink.zsretail.headoffice.seller.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Table;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.seller.SellerRules;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (ZEN): a seller of the stores, managed at the head office (docs/modules/sellers.md, "Sellers from the headoffice"). His
 * stores: {@link HoSellerStore}. Head office only data; the stores keep theirs in their own table {@code seller}.
 */
@Entity
@Table(name = "ho_seller")
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoSeller extends _BaseEntity {

	/** Who he is for the stores, whatever his code or his name become (SellerListDTO.Seller.key): made once, never shown. */
	@Column(name = "seller_key", nullable = false, unique = true, updatable = false, length = 36)
	private String sellerKey;

	@Nationalized
	@Column(nullable = false, unique = true, length = SellerRules.CODE_LENGTH)
	private String code;

	@Nationalized
	@Column(nullable = false, length = SellerRules.NAME_LENGTH)
	private String name;

	/** VND-900001 and after (SellerCardNumbers). */
	@Nationalized
	@Column(name = "card_number", nullable = false, unique = true, length = SellerRules.CARD_NUMBER_LENGTH)
	private String cardNumber;
}
