package com.digithink.zsretail.store.transfer.model;

import java.math.BigDecimal;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.FetchType;
import javax.persistence.ForeignKey;
import javax.persistence.Index;
import javax.persistence.JoinColumn;
import javax.persistence.ManyToOne;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import org.hibernate.annotations.Nationalized;

import com.digithink.zsretail.core.model._BaseEntity;
import com.digithink.zsretail.core.utils.Quantities;
import com.fasterxml.jackson.annotation.JsonIgnore;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;
import lombok.ToString;

/**
 * 3.6.0, Réception transfert: one line of a reception, copied from the ERP's transfer line when the reception is opened
 * (one row per ERP line, ux_transfer_reception_line). {@code itemId} is the local item found by its number and variant
 * at that moment (empty: not in the local catalogue, the line stays at 0). {@code qtyCounted} goes up by one scan at a
 * time, never above {@code qtyInTransit}; {@code bcQtyReceivedBefore} is the ERP's quantity received taken at the
 * validation, read back to verify an unknown answer.
 */
@Entity
@Table(name = "transfer_reception_line",
		uniqueConstraints = @UniqueConstraint(name = "ux_transfer_reception_line", columnNames = { "reception_id",
				"bc_line_id" }),
		indexes = @Index(name = "ix_transfer_reception_line_item", columnList = "reception_id, item_id"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class TransferReceptionLine extends _BaseEntity {

	public static final int ERP_ID_LENGTH = 50;
	public static final int ITEM_NO_LENGTH = 20;
	public static final int VARIANT_CODE_LENGTH = 10;
	public static final int DESCRIPTION_LENGTH = 100;
	public static final int UNIT_LENGTH = 10;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "reception_id", nullable = false,
			foreignKey = @ForeignKey(name = "fk_transfer_reception_line_reception"))
	@JsonIgnore
	@ToString.Exclude
	@EqualsAndHashCode.Exclude
	private TransferReception reception;

	/** The ERP's id of the line (Business Central: a GUID), the address of its quantity to receive. */
	@Nationalized
	@Column(name = "bc_line_id", nullable = false, length = ERP_ID_LENGTH)
	private String bcLineId;

	@Column(name = "line_no")
	private Integer lineNo;

	@Nationalized
	@Column(name = "item_no", nullable = false, length = ITEM_NO_LENGTH)
	private String itemNo;

	/** Empty when the item has no variant. */
	@Nationalized
	@Column(name = "variant_code", length = VARIANT_CODE_LENGTH)
	private String variantCode;

	@Nationalized
	@Column(name = "description", length = DESCRIPTION_LENGTH)
	private String description;

	@Nationalized
	@Column(name = "unit_of_measure_code", length = UNIT_LENGTH)
	private String unitOfMeasureCode;

	/** The local item (no foreign key: a plain reference, as the tickets' convention columns). */
	@Column(name = "item_id")
	private Long itemId;

	@Column(name = "qty_in_transit", nullable = false, precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal qtyInTransit;

	@Column(name = "qty_counted", nullable = false, precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal qtyCounted = BigDecimal.ZERO;

	@Column(name = "bc_qty_received_before", precision = Quantities.PRECISION, scale = Quantities.SCALE)
	private BigDecimal bcQtyReceivedBefore;
}
