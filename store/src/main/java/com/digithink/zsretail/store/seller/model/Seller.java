package com.digithink.zsretail.store.seller.model;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.7.0, sellers ("conseillers de vente", docs/modules/sellers.md): a seller of this store, no login. Its code (typed,
 * unique: the report's and the head office copies' key), its name, its card (VND-000001, made by the server, unique,
 * scanned in the till's scan field) and active (_BaseEntity: an inactive seller is not in the till's list; a seller
 * that a ticket line names is deactivated, never deleted). The table: db/3.7.0/update.sql, section seller-table, in
 * Hibernate's form (SellerTableTest).
 */
@Entity
@Table(name = "seller", uniqueConstraints = {
		@UniqueConstraint(name = "uk_seller_code", columnNames = "code"),
		@UniqueConstraint(name = "uk_seller_card_number", columnNames = "card_number") })
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class Seller extends _BaseEntity {

	public static final int CODE_LENGTH = 20;
	public static final int NAME_LENGTH = 100;
	public static final int CARD_NUMBER_LENGTH = 30;

	@Nationalized
	@Column(name = "code", nullable = false, length = CODE_LENGTH)
	private String code;

	@Nationalized
	@Column(name = "name", nullable = false, length = NAME_LENGTH)
	private String name;

	@Nationalized
	@Column(name = "card_number", nullable = false, length = CARD_NUMBER_LENGTH)
	private String cardNumber;
}
