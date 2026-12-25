package com.digithink.zsretail.headoffice.model;

import java.util.Collection;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.Table;
import javax.persistence.UniqueConstraint;

import com.digithink.zsretail.core.model._BaseEntity;

import lombok.Data;
import lombok.EqualsAndHashCode;
import lombok.NoArgsConstructor;

/**
 * 3.12.0 (speed with a large catalogue): the catalogue of one store waiting to be recorded for it, in the background
 * (HoCataloguePreparations). One row from the store's creation or change of point de stock until its last block, then deleted.
 */
@Entity
@Table(name = "ho_catalogue_preparation",
		uniqueConstraints = @UniqueConstraint(name = "uk_ho_catalogue_preparation", columnNames = "store_id"))
@Data
@EqualsAndHashCode(callSuper = false)
@NoArgsConstructor
public class HoCataloguePreparation extends _BaseEntity {

	@Column(name = "store_id", nullable = false)
	private Long storeId;

	/** The points de stock whose items are sent (the previous one and the new one), by id, separated by commas. */
	@Column(name = "point_ids", nullable = false, length = 1000)
	private String pointIds;

	/** The items are taken by id: every one up to this one is recorded. */
	@Column(name = "last_item_id", nullable = false)
	private long lastItemId;

	@Column(name = "done_items", nullable = false)
	private long doneItems;

	@Column(name = "total_items", nullable = false)
	private long totalItems;

	/** Why the last block failed (tried again every minute); null when it did not. */
	@Column(name = "failure", length = 500)
	private String failure;

	public Set<Long> points() {
		Set<Long> ids = new TreeSet<>();
		if (pointIds != null) {
			for (String id : pointIds.split(",")) {
				ids.add(Long.valueOf(id));
			}
		}
		return ids;
	}

	public void setPoints(Collection<Long> ids) {
		pointIds = ids.stream().map(String::valueOf).collect(Collectors.joining(","));
	}
}
