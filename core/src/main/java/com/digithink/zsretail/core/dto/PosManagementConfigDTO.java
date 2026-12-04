package com.digithink.zsretail.core.dto;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 3.6.0, "Gestion" from a POS machine: its three settings in GET /config (AppConfigDTO.posManagement, a store only),
 * read by PosManagementSettings. docs/modules/pos-management-access.md.
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PosManagementConfigDTO {
	/** POS_MANAGEMENT_FOR_CASHIERS: the till's "Gestion" button is shown to a cashier too (false by default). */
	private boolean forCashiers;
	/** POS_MANAGEMENT_BADGE: a badge alone opens the access (true by default); false: the password only. */
	private boolean badge;
	/** POS_MANAGEMENT_IDLE_MINUTES: minutes without activity before a visit gives the POS back (5 by default). */
	private int idleMinutes;
}
