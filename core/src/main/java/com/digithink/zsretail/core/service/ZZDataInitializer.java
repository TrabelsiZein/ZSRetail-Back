package com.digithink.zsretail.core.service;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.stream.Collectors;

import javax.annotation.PostConstruct;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.controller.AppConfigAPI;
import com.digithink.zsretail.core.erp.enumeration.ErpSyncJobType;
import com.digithink.zsretail.core.erp.model.ErpSyncJob;
import com.digithink.zsretail.core.erp.repository.ErpSyncJobRepository;
import com.digithink.zsretail.core.erp.service.ErpSyncCheckpointService;
import com.digithink.zsretail.core.erp.service.ErpSyncJobTypesUpgrade;
import com.digithink.zsretail.core.model.AppReleaseNote;
import com.digithink.zsretail.core.model.AppRole;
import com.digithink.zsretail.core.model.AppVersion;
import com.digithink.zsretail.core.model.GeneralSetup;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.PaymentMethod;
import com.digithink.zsretail.core.model.UserAccount;
import com.digithink.zsretail.core.model.enumeration.BadgePermission;
import com.digithink.zsretail.core.model.enumeration.ConfigType;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodBehaviour;
import com.digithink.zsretail.core.model.enumeration.PaymentMethodType;
import com.digithink.zsretail.core.posaccess.PosManagementSettings;
import com.digithink.zsretail.core.returns.ReturnSettings;
import com.digithink.zsretail.core.security.FactoryPasswords;
import com.digithink.zsretail.core.seller.SellerSettings;
import com.digithink.zsretail.core.repository.AppReleaseNoteRepository;
import com.digithink.zsretail.core.repository.AppRoleRepository;
import com.digithink.zsretail.core.repository.AppVersionRepository;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.GeneralSetupRepository;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.repository.ItemFamilyRepository;
import com.digithink.zsretail.core.repository.ItemRepository;
import com.digithink.zsretail.core.repository.ItemSubFamilyRepository;
import com.digithink.zsretail.core.repository.LocationRepository;
import com.digithink.zsretail.core.repository.PaymentMethodRepository;
import com.digithink.zsretail.core.repository.AcceptedTicketRepository;
import com.digithink.zsretail.core.repository.UserAccountRepository;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;

import lombok.extern.log4j.Log4j2;

/**
 * 3.2.0: after AppVersionGuard, always ({@code @DependsOn}): before, the order came from the classpath scan only, and on
 * a head office HeadOfficeErpJobs, which takes this bean in its constructor, could create it first, so a database of
 * another version was written (payment methods converted, settings deleted) before the guard refused the start.
 */
@Component
@DependsOn("appVersionGuard")
@Log4j2
public class ZZDataInitializer {

	@Autowired
	private UserAccountRepository userRepository;
	@Autowired
	private TillSchemaUpgrade tillSchemaUpgrade;
	@Autowired
	private ErpSyncJobTypesUpgrade erpSyncJobTypesUpgrade;
	@Autowired
	private PaymentMethodsUpgrade paymentMethodsUpgrade;
	@Autowired
	private TillRightsMigration tillRightsMigration;
	@Autowired
	private AppRoleRepository appRoleRepository;
	@Autowired
	private PasswordEncoder passwordEncoder;
	@Autowired
	private PaymentMethodRepository paymentMethodRepository;
	@Autowired
	private AcceptedTicketRepository acceptedTicketRepository;
	@Autowired
	private CustomerRepository customerRepository;
	@Autowired
	private ItemRepository itemRepository;
	@Autowired
	private ItemFamilyRepository itemFamilyRepository;
	@Autowired
	private ItemSubFamilyRepository itemSubFamilyRepository;
	@Autowired
	private ItemBarcodeRepository itemBarcodeRepository;
	@Autowired
	private LocationRepository locationRepository;
	@Autowired
	private GeneralSetupRepository generalSetupRepository;
	@Autowired
	private ErpSyncJobRepository erpSyncJobRepository;
	@Autowired
	private ApplicationModeService applicationModeService;
	@Autowired
	private CompanyInformationService companyInformationService;
	@Autowired
	private AppVersionRepository appVersionRepository;
	@Autowired
	private AppReleaseNoteRepository appReleaseNoteRepository;

	@Value("${app.version:unknown}")
	private String appVersion;

	@PostConstruct
	public void init() {
		// 3.1.1: the four catalogue jobs of before into IMPORT_CATALOGUE, in JDBC, before any JPA read of erp_sync_job
		erpSyncJobTypesUpgrade.run();
		// Till rights (3.1.0): the column changes Hibernate cannot make, before anything is written
		tillSchemaUpgrade.run();
		// 3.2.0: payment_method.type nullable with its filtered index, Ticket Restaurant and Chèque Cadeau without type,
		// the N° titre lengths on the methods; in JDBC, before any JPA read of payment_method
		paymentMethodsUpgrade.run();

		// Always run — idempotent, seeds default roles if they don't exist yet
		ensureDefaultRoles();
		// Step E (3.1.0): the users of before without an AppRole get the role of their enum's name (once there is one)
		tillSchemaUpgrade.assignRolesOfLegacyUsers();

		// Step C (3.1.0): on a store of before, once, the till rights of the users' badges go to their roles
		tillRightsMigration.run();

		if (userRepository.count() == 0) {
			initUsers();
		}

		if (paymentMethodRepository.count() == 0) {
			paymentMethodRepository.deleteAll();
			initPaymentMethods();
		}

		// Always run on startup — idempotent (each key guarded by findByCode check)
		ensureAllGeneralSetupConfigs();

		// First run without an ERP: auto-create passenger customer and wire its code in
		// config
		if (!applicationModeService.isCustomersFromErp() && customerRepository.count() == 0) {
			ensurePassengerCustomer();
		}

		// ERP-related configs and sync jobs only with an ERP
		if (applicationModeService.hasErp()) {
			ensureErpSyncCheckpointConfigs();
			if (erpSyncJobRepository.count() == 0) {
				initErpSyncJobs();
			}
			// Invoices from the ERP: only on a head office with headoffice.supply.source=ERP, also when the other jobs
			// were seeded before (idempotent, disabled like the others)
			if (applicationModeService.isSupplyFromErpSource()) {
				createErpJob("0 */15 * * * *", ErpSyncJobType.IMPORT_SUPPLY_INVOICES,
						"Every 15 minutes: import of the supply invoices of the stores from the ERP", false);
				// Release 2.2: where the reading of the invoices starts (no more file lines), and the last one read
				ensureConfig("ERP_INVOICES_READ_AFTER", "",
						"Read ERP invoices after number: the invoices of the ERP are read after this number (e.g."
								+ " FVV26000000123). Empty: every invoice of the page. Only the starting point: once invoices"
								+ " are saved, the reading goes on after the last one.",
						false, ConfigType.STRING);
				ensureConfig("ERP_INVOICES_LAST_READ", "",
						"Last invoice read: the highest invoice number of the ERP saved at the head office (read only).",
						true, ConfigType.STRING);
			}
			// Release 2.2: one catalogue job on a head office whose catalogue comes from the ERP (also when the other jobs
			// were seeded before; idempotent, disabled like the others)
			if (applicationModeService.isHeadOffice() && applicationModeService.isErpCatalogueOnly()) {
				createErpJob("0 0 * * * *", ErpSyncJobType.SYNC_CATALOGUE, "Sync catalogue: reads everything from the ERP:"
						+ " families, sub-families, the items of every point de stock, barcodes", false);
			}
			// 3.1.1: the stores' orders posted into the ERP, on a head office with headoffice.storeorders.post=ERP (also
			// when the other jobs were seeded before; idempotent, disabled like the others)
			if (applicationModeService.isStoreOrdersByErp()) {
				createErpJob("0 */5 * * * *", ErpSyncJobType.POST_STORE_ORDERS, "Every 5 minutes: the stores' orders"
						+ " waiting (sent, or in error) posted into the ERP as sales orders", false);
			}
		}

		// Ensure tax stamp item exists (idempotent)
		ensureTaxStampItem();

		// Ensure singleton company information record exists (idempotent)
		companyInformationService.ensureExists();

		// Ensure APP_VERSION row exists (fresh install only — guard skips when empty)
		ensureAppVersion();
	}

	/**
	 * Ensures the three built-in AppRoles exist (a head office: ADMIN only, release 2.2) and migrates existing users.
	 * Runs on every startup — idempotent.
	 */
	private void ensureDefaultRoles() {
		AppRole adminRole = ensureRole("ADMIN", "Administrateur", false, adminPermissions());
		if (applicationModeService.isHeadOffice()) {
			Set<String> wanted = new HashSet<>(headOfficeAdminPermissions());
			if (applicationModeService.isCommunicationSentHere()) {
				wanted.addAll(COMMUNICATION_ADMIN_PERMISSIONS); // 3.3.0, step 6: the Communication page of the head office
			}
			if (applicationModeService.isConventionManagedHere()) {
				wanted.addAll(CONVENTION_ADMIN_PERMISSIONS); // 3.6.0: the Conventions pages
			}
			addMissingPermissions(adminRole, wanted);
		} else {
			// The Licence page: a database of before it gets it at its first start, so an admin keeps the licence upload
			Set<String> wanted = new HashSet<>(LICENSE_ADMIN_PERMISSIONS);
			// 3.1.2: the keys the API now checks, so that an administrator of an older database is never locked out
			wanted.addAll(API_CHECKED_ADMIN_PERMISSIONS);
			wanted.addAll(SET_DEFAULT_ADMIN_PERMISSIONS); // 3.12.0
			wanted.addAll(SCANNED_TICKETS_ADMIN_PERMISSIONS); // 3.2.0, step 7: the scanned tickets taken
			wanted.addAll(POS_MACHINES_ADMIN_PERMISSIONS); // 3.2.0: the POS machines page, RFID or not
			wanted.addAll(EVENT_LOG_ADMIN_PERMISSIONS); // 3.4.0, event log step 6: the Journal page
			wanted.addAll(TICKET_TEMPLATE_ADMIN_PERMISSIONS); // 3.5.0, ticket templates step 2: "Modèles de tickets"
			wanted.addAll(CASH_MOVEMENT_PERMISSIONS); // 3.2.0, POS machines step 5: the cash movements at the till
			wanted.add(OPEN_MACHINE_SESSION_PERMISSION); // 3.9.0: open the session of a POS machine
			// 3.6.0: removing a cart line, emptying the cart (an administrator's badge opens them even where
			// db/3.6.0/update.sql was not run)
			wanted.addAll(CART_PERMISSIONS);
			// 3.1.1: the "Head office" pages (Jobs, Communications, Data exchanged) on a store linked after its database was
			// created (its ADMIN role was made without them)
			if (applicationModeService.isHeadOfficeLinked()) {
				wanted.addAll(HEAD_OFFICE_LINK_ADMIN_PERMISSIONS);
			}
			if (applicationModeService.isSupplyFromHeadOffice()) {
				wanted.addAll(SUPPLY_ADMIN_PERMISSIONS); // step 7A: the BL reception page
				wanted.addAll(STORE_ORDER_ADMIN_PERMISSIONS); // 3.1.1: the orders to the head office
			}
			if (!applicationModeService.isSupplyFromErp()) {
				wanted.addAll(INVENTORY_ADMIN_PERMISSIONS); // inventory count: a store that keeps its own stock
			}
			if (applicationModeService.isRfidEnabled()) {
				wanted.addAll(RFID_ADMIN_PERMISSIONS); // RFID: the readers and POS machines pages
			}
			if (applicationModeService.isCommunicationSentHere()) {
				wanted.addAll(COMMUNICATION_ADMIN_PERMISSIONS); // 3.3.0: the Communication page
			}
			if (applicationModeService.isConventionManagedHere()) {
				wanted.addAll(CONVENTION_ADMIN_PERMISSIONS); // 3.6.0: the Conventions pages (promotions owned here)
			} else if (applicationModeService.isConventionEnabled()) {
				wanted.addAll(CONVENTION_READ_PERMISSIONS); // 3.6.0, A1: the head office's conventions, read only
			}
			if (applicationModeService.keepsOwnStock()) {
				wanted.addAll(COST_ADMIN_PERMISSIONS); // CMP: "Ajuster le CMP", a store that keeps its own stock
			}
			if (applicationModeService.isTransferReceptionEnabled()) {
				wanted.addAll(TRANSFER_RECEPTION_PERMISSIONS); // 3.6.0: "Réception transfert", the module turned on later
			}
			if (applicationModeService.isSellerEnabled()) {
				wanted.addAll(SellerSettings.ADMIN_PERMISSIONS); // 3.7.0: the Sellers page, the module turned on later
			}
			addMissingPermissions(adminRole, wanted);
		}
		// Release 2.2: a head office has no till and no store manager: only ADMIN is created there. A head office database
		// that already has RESPONSIBLE and POS_USER keeps them as they are (nothing is deleted or changed).
		if (!applicationModeService.isHeadOffice()) {
			Set<String> responsible = new HashSet<>(RESPONSIBLE_PERMISSIONS);
			if (applicationModeService.isTransferReceptionEnabled()) {
				responsible.addAll(TRANSFER_RECEPTION_PERMISSIONS); // 3.6.0: a new database, the module on
			}
			AppRole responsibleRole = ensureRole("RESPONSIBLE", "Responsable", false, responsible);
			// 3.13.0: the head office's Responsable is as the head office says: no right given here
			if (!applicationModeService.isUsersOwnedByHeadOffice() || responsibleRole.getHeadOfficeKey() == null) {
				giveTransferReceptionRightsOnce(responsibleRole);
			}
			ensureRole("POS_USER", "Caissier", true, POS_PERMISSIONS);
		}
		// Step E (3.1.0): the users of before without a role get the role of their enum's name by JDBC
		// (TillSchemaUpgrade.assignRolesOfLegacyUsers, called by init after this method), the enum being retired
	}

	/**
	 * 3.6.0, Réception transfert: RESPONSIBLE gets the two rights once, at the first start with the module on (a new
	 * database: already in its seed), and the read-only General Setup row {@link #TRANSFER_RECEPTION_RIGHTS_MARKER} is
	 * written. Afterwards nothing: rights an admin removed from RESPONSIBLE on the Roles page stay removed (ADMIN is
	 * topped up at every start, as for every module). Module off: nothing, no row.
	 */
	private void giveTransferReceptionRightsOnce(AppRole responsibleRole) {
		if (!applicationModeService.isTransferReceptionEnabled()
				|| generalSetupRepository.findByCode(TRANSFER_RECEPTION_RIGHTS_MARKER).isPresent()) {
			return;
		}
		addMissingPermissions(responsibleRole, TRANSFER_RECEPTION_PERMISSIONS);
		GeneralSetup marker = new GeneralSetup();
		marker.setCode(TRANSFER_RECEPTION_RIGHTS_MARKER);
		marker.setValeur(LocalDateTime.now().withNano(0).toString());
		marker.setDescription("3.6.0: the Réception transfert rights were given to RESPONSIBLE, once (read only).");
		marker.setReadOnly(true);
		marker.setConfigType(ConfigType.STRING);
		marker.setActive(true);
		marker.setCreatedBy("System");
		marker.setUpdatedBy("System");
		generalSetupRepository.save(marker);
	}

	private AppRole ensureRole(String name, String label, boolean isPosRole, java.util.Set<String> permissions) {
		return appRoleRepository.findByName(name).orElseGet(() -> {
			AppRole role = new AppRole(name, label, isPosRole);
			role.setPermissions(permissions);
			role.setCreatedBy("System");
			role.setUpdatedBy("System");
			return appRoleRepository.save(role);
		});
	}

	/**
	 * Head office: gives the ADMIN role every head office permission it lacks (a page added by a later step, or a
	 * database created before), so they are never ticked by hand. Step 7A: the same on a store whose goods come from the
	 * head office, for its BL reception page only; on every store, the Licence page; 3.1.1: on a store linked to a head
	 * office, its "Head office" pages. Removes nothing, saves only when one is missing.
	 */
	private void addMissingPermissions(AppRole adminRole, Set<String> wanted) {
		if (adminRole.getPermissions().containsAll(wanted)) {
			return;
		}
		Set<String> permissions = new HashSet<>(adminRole.getPermissions());
		permissions.addAll(wanted);
		adminRole.setPermissions(permissions);
		adminRole.setUpdatedBy("System");
		appRoleRepository.save(adminRole);
	}

	/**
	 * Default ADMIN permissions; a head office adds its pages, a store linked to a head office adds the "Head office
	 * link" page (docs/modules/head-office.md) and, when its goods come from the head office, the BL reception page.
	 * A store's ADMIN may also open the till (read:cashier-interface, the frontend's "POS" button); a head office never.
	 * A store that keeps its own stock (the supply is not the ERP's) adds the inventory count pages.
	 * Used when the role is created; afterwards a head office tops up its ADMIN role, and a store its Licence page, its
	 * "Head office" pages (linked, 3.1.1), its BL reception page (goods from the head office) and its inventory count
	 * pages (stock kept here) only (addMissingPermissions); other roles and permissions are never changed.
	 */
	private Set<String> adminPermissions() {
		Set<String> permissions = new HashSet<>(ADMIN_PERMISSIONS);
		if (applicationModeService.isHeadOffice()) {
			permissions.addAll(headOfficeAdminPermissions());
			if (applicationModeService.isCommunicationSentHere()) {
				permissions.addAll(COMMUNICATION_ADMIN_PERMISSIONS); // 3.3.0, step 6
			}
			if (applicationModeService.isConventionManagedHere()) {
				permissions.addAll(CONVENTION_ADMIN_PERMISSIONS); // 3.6.0: the Conventions pages
			}
			return permissions;
		}
		permissions.add("read:cashier-interface");
		permissions.addAll(TILL_PERMISSIONS); // step C: the five till rights, on every role of a new store
		permissions.addAll(CASH_MOVEMENT_PERMISSIONS); // 3.2.0, POS machines step 5
		permissions.addAll(GIFT_RETURN_PERMISSIONS); // 3.12.0: a return that leaves the gift of a linked offer
		permissions.add(OPEN_MACHINE_SESSION_PERMISSION); // 3.9.0: open the session of a POS machine
		permissions.addAll(CART_PERMISSIONS); // 3.6.0: removing a cart line, emptying the cart
		permissions.addAll(RETURN_TYPE_PERMISSIONS); // 3.9.1: a return in cash, as a voucher
		permissions.addAll(POS_MACHINES_ADMIN_PERMISSIONS); // 3.2.0: the POS machines page, RFID or not
		permissions.addAll(EVENT_LOG_ADMIN_PERMISSIONS); // 3.4.0, event log step 6: the Journal page
		permissions.addAll(TICKET_TEMPLATE_ADMIN_PERMISSIONS); // 3.5.0, ticket templates step 2: "Modèles de tickets"
		if (!applicationModeService.isSupplyFromErp()) {
			permissions.addAll(INVENTORY_ADMIN_PERMISSIONS);
		}
		if (applicationModeService.isRfidEnabled()) {
			permissions.addAll(RFID_ADMIN_PERMISSIONS);
		}
		if (applicationModeService.isCommunicationSentHere()) {
			permissions.addAll(COMMUNICATION_ADMIN_PERMISSIONS); // 3.3.0: the Communication page
		}
		if (applicationModeService.isConventionManagedHere()) {
			permissions.addAll(CONVENTION_ADMIN_PERMISSIONS); // 3.6.0: the Conventions pages (promotions owned here)
		} else if (applicationModeService.isConventionEnabled()) {
			permissions.addAll(CONVENTION_READ_PERMISSIONS); // 3.6.0, A1: the head office's conventions, read only
		}
		if (applicationModeService.keepsOwnStock()) {
			permissions.addAll(COST_ADMIN_PERMISSIONS); // CMP: "Ajuster le CMP"
		}
		if (applicationModeService.isTransferReceptionEnabled()) {
			permissions.addAll(TRANSFER_RECEPTION_PERMISSIONS); // 3.6.0: "Réception transfert"
		}
		if (applicationModeService.isSellerEnabled()) {
			permissions.addAll(SellerSettings.ADMIN_PERMISSIONS); // 3.7.0: the Sellers page
		}
		if (applicationModeService.isHeadOfficeLinked()) {
			permissions.addAll(HEAD_OFFICE_LINK_ADMIN_PERMISSIONS);
			if (applicationModeService.isSupplyFromHeadOffice()) {
				permissions.addAll(SUPPLY_ADMIN_PERMISSIONS);
				permissions.addAll(STORE_ORDER_ADMIN_PERMISSIONS);
			}
		}
		return permissions;
	}

	// ── Default permission sets ────────────────────────────────────────────────

	/**
	 * Step C (3.1.0): the five till rights (BadgePermission.key(), "till:..."), given to every role of a new store
	 * database, the cashier's included (the store restricts them on the Roles page). Never on a head office (no till),
	 * never added to a role of before at a start: TillRightsMigration gives those once, from the users' badges.
	 */
	static final Set<String> TILL_PERMISSIONS = BadgePermission.STEP_C.stream().map(BadgePermission::key)
			.collect(Collectors.toCollection(HashSet::new));

	/**
	 * 3.2.0, POS machines step 5: the right to record a cash movement (till:cash-movement). ADMIN and RESPONSIBLE of a new
	 * store database; ADMIN of every store at each start (an administrator is never asked for a badge for it); a role of
	 * before gets it from db/3.2.0/update.sql step 16 (ADMIN and RESPONSIBLE). Never the cashier's by default.
	 */
	static final Set<String> CASH_MOVEMENT_PERMISSIONS = new HashSet<>(
			Arrays.asList(BadgePermission.CASH_MOVEMENT.key()));

	/**
	 * 3.12.0, the linked offers: the right to return another line of a ticket while the gift of a linked offer is not
	 * returned (till:return-with-gift). ADMIN and RESPONSIBLE of a new store database; those of a database of before get it from
	 * db/3.12.0/update.sql, section return-with-gift-right, once. Never given back at a start, to ADMIN either: a right the
	 * store took away stays away. Never the cashier's by default: the responsible's badge is asked.
	 */
	static final Set<String> GIFT_RETURN_PERMISSIONS = new HashSet<>(
			Arrays.asList(BadgePermission.RETURN_WITH_GIFT.key()));

	/**
	 * 3.9.0, "passation de caisse" step 3: open the session of a POS machine (MachineSessionAPI, and the opening from the
	 * till while CASHIER_CHANGE is on). ADMIN and RESPONSIBLE of a new store database; ADMIN of every store at each start;
	 * ADMIN and RESPONSIBLE of a database of before from db/3.9.0/update.sql, once. Never the cashier's by default.
	 */
	public static final String OPEN_MACHINE_SESSION_PERMISSION = "write:open-machine-session";

	/**
	 * 3.6.0 (ZEN): the two cart rights (till:remove-line, till:empty-cart), on every role of a new store database, the
	 * cashier's included; ADMIN of every store at each start; the roles of a database of before from
	 * db/3.6.0/update.sql. The store restricts them on the Roles page. Never on a head office (no till).
	 */
	static final Set<String> CART_PERMISSIONS = BadgePermission.CART.stream().map(BadgePermission::key)
			.collect(Collectors.toCollection(HashSet::new));

	/**
	 * 3.9.1 (ZEN): the two rights of a return's type (till:cash-refund, till:issue-return-voucher), on every role of a new
	 * store database, which all hold till:make-return; the roles of a database of before holding it from
	 * db/3.9.1/update.sql, once. Not given back to ADMIN at a start, as till:make-return itself. Never on a head office.
	 */
	static final Set<String> RETURN_TYPE_PERMISSIONS = BadgePermission.RETURN_TYPES.stream().map(BadgePermission::key)
			.collect(Collectors.toCollection(HashSet::new));

	/**
	 * Head office only: one permission per head office route, "read:" + the route's meta.resource in ZSRetail-Front
	 * src/router/headoffice-routes.js (the two lists must stay equal). Never seeded on a store.
	 */
	static final Set<String> HEAD_OFFICE_ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList(
			"read:admin-headoffice-home",
			"read:admin-headoffice-stores",
			"read:admin-headoffice-tickets", // task 2.5: Tickets history, Sessions history, Returns
			"read:admin-headoffice-sessions",
			"read:admin-headoffice-returns",
			"read:admin-headoffice-vouchers", // 3.7.0, exchange part 3g: "Bons du réseau" (and the holds not confirmed)
			"read:admin-headoffice-items",
			"read:admin-headoffice-item-families",
			"read:admin-headoffice-item-subfamilies",
			"read:admin-headoffice-item-barcodes",
			"read:admin-headoffice-promotions",
			"read:admin-headoffice-customers",
			"read:admin-headoffice-loyalty-programs",
			"read:admin-headoffice-loyalty-members",
			"read:admin-headoffice-loyalty-member-functions",
			"read:admin-headoffice-loyalty-transactions",
			"read:admin-headoffice-company-information", // hidden when the stores' invoices come from the ERP
			"read:admin-headoffice-license", // the Licence page (the licence left Company information)
			"read:admin-headoffice-ticket-templates", // 3.5.0, ticket templates step 5: "Modèles de tickets" of the stores
			"read:admin-headoffice-general-setup",
			"read:admin-headoffice-users",
			"read:admin-headoffice-roles",
			"read:admin-headoffice-data-import",
			"read:admin-headoffice-erp-jobs", // task 3.4: shown only on a head office with an ERP
			"read:admin-headoffice-erp-communications",
			"read:admin-headoffice-erp-reference-location",
			"read:admin-headoffice-loyalty-overspends", // step 5: overspend report
			"read:admin-headoffice-price-lists", // step 6: selling price lists (head office without an ERP)
			"read:admin-headoffice-vendors", // step 7A: the head office as a warehouse (without an ERP)
			"read:admin-headoffice-purchases",
			"read:admin-headoffice-purchase-new",
			// 3.3.0: read:admin-headoffice-vendor-balance gone with the page Vendor balance (a role that has it keeps the
			// row, nothing reads it; db/3.3.0/update.sql removes it)
			"read:admin-headoffice-purchase-invoices",
			"read:admin-headoffice-stock",
			"read:admin-headoffice-stock-movements",
			"read:admin-headoffice-deliveries", // step 7A: BLs
			"read:admin-headoffice-network-stock", // step 7A: stock of the stores
			"read:admin-headoffice-supply-prices", // step 7B: base supply prices
			"read:admin-headoffice-supply-invoices",
			"read:admin-headoffice-store-balances",
			"read:admin-headoffice-erp-invoices", // invoices from the ERP (headoffice.supply.source=ERP)
			// release 2.2: points de stock (head office with the ERP catalogue); 3.1.1: read:admin-headoffice-stock-point-items
			// gone with the page "Items by point de stock" (a role that has it keeps the row, nothing reads it)
			"read:admin-headoffice-stock-points"));

	/**
	 * 3.1.1: the head office's "Commandes des magasins" page (read) and its actions (write), the stores' orders
	 * (docs/modules/store-orders.md); given to ADMIN at every start only on a head office with headoffice.storeorders.post
	 * set. With {@link #HEAD_OFFICE_ADMIN_PERMISSIONS}, the frontend's head office routes and their write permissions.
	 */
	static final Set<String> HEAD_OFFICE_STORE_ORDER_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-headoffice-store-orders", "write:admin-headoffice-store-orders"));

	/** 3.12.0 (ZEN), a head office without paymentmethod.enabled=false: the payment methods of its stores, read and changed. */
	static final Set<String> HEAD_OFFICE_PAYMENT_METHOD_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-headoffice-payment-methods", PaymentMethodService.WRITE_PERMISSION));

	/** 3.12.0 (ZEN), a head office without storesettings.enabled=false: the page "Réglages des magasins". */
	public static final String STORE_SETTINGS_READ_PERMISSION = "read:admin-headoffice-store-settings";

	/** 3.12.0 (ZEN): changing a setting of the stores, sending it again. */
	public static final String STORE_SETTINGS_WRITE_PERMISSION = "write:admin-headoffice-store-settings";

	/** 3.13.0, a head office with companyinfo.enabled=true: the page "Informations société des magasins". */
	public static final String STORE_COMPANY_READ_PERMISSION = "read:admin-headoffice-store-company-info";

	/** 3.13.0: changing the company information of the stores, sending it again. */
	public static final String STORE_COMPANY_WRITE_PERMISSION = "write:admin-headoffice-store-company-info";

	/** 3.14.0, a head office with storejobs.enabled=true: the page "Tâches ERP des magasins". */
	public static final String STORE_JOBS_READ_PERMISSION = "read:admin-headoffice-store-jobs";

	/** 3.14.0: changing the ERP jobs of the stores, sending a change again, copying the jobs of another store. */
	public static final String STORE_JOBS_WRITE_PERMISSION = "write:admin-headoffice-store-jobs";

	/**
	 * A head office's ADMIN permissions: every head office page, the stores' orders when it takes them, "Ajuster le CMP"
	 * when it keeps its own stock (headoffice.stock.enabled true).
	 */
	private Set<String> headOfficeAdminPermissions() {
		Set<String> permissions = new HashSet<>(HEAD_OFFICE_ADMIN_PERMISSIONS);
		if (applicationModeService.getStoreOrdersPost() != null) {
			permissions.addAll(HEAD_OFFICE_STORE_ORDER_PERMISSIONS);
		}
		if (applicationModeService.keepsOwnStock()) {
			permissions.addAll(COST_ADMIN_PERMISSIONS);
		}
		// 3.5.0, ticket templates step 5: the save of "Modèles de tickets" (the page: read:admin-headoffice-ticket-templates)
		permissions.add(TICKET_TEMPLATES_WRITE_PERMISSION);
		// 3.12.0: the payment methods of the stores, their page and their changes, checked by their API (PaymentMethodAPI,
		// AcceptedTicketAPI, the head office's HoPaymentMethodListAPI)
		if (applicationModeService.isPaymentMethodEnabled()) {
			permissions.addAll(HEAD_OFFICE_PAYMENT_METHOD_PERMISSIONS);
		}
		// 3.12.0: the settings sent to the stores, checked by their API (HoStoreSettingAPI)
		if (applicationModeService.isStoreSettingsEnabled()) {
			permissions.add(STORE_SETTINGS_READ_PERMISSION);
			permissions.add(STORE_SETTINGS_WRITE_PERMISSION);
		}
		// 3.13.0: the company information sent to the stores, checked by its API (HoCompanyInfoAPI)
		if (applicationModeService.isStoreCompanyInfoEnabled()) {
			permissions.add(STORE_COMPANY_READ_PERMISSION);
			permissions.add(STORE_COMPANY_WRITE_PERMISSION);
		}
		// 3.14.0: the ERP jobs of the stores, checked by their API (HoStoreJobAPI)
		if (applicationModeService.isStoreJobsEnabled()) {
			permissions.add(STORE_JOBS_READ_PERMISSION);
			permissions.add(STORE_JOBS_WRITE_PERMISSION);
		}
		// 3.12.0: the sellers of the stores, checked by their API (HoSellerAPI)
		if (applicationModeService.isHeadOfficeSellersEnabled()) {
			permissions.addAll(SellerSettings.HEAD_OFFICE_PERMISSIONS);
		}
		// 3.13.0: the users and the roles of the stores, checked by their API (HoStoreUserAPI)
		if (applicationModeService.isHeadOfficeUsersEnabled()) {
			permissions.addAll(com.digithink.zsretail.core.storeuser.StoreUserSettings.HEAD_OFFICE_PERMISSIONS);
		}
		// 3.7.0, loyalty members step 2b: the members import, checked by its API (LoyaltyImportAPI)
		permissions.add(LOYALTY_IMPORT_PERMISSION);
		// 3.8.0, loyalty levels B5: "run now" of the levels, checked by its API (LoyaltyLevelsAPI)
		permissions.add(LOYALTY_LEVELS_RUN_PERMISSION);
		// 3.7.0, exchange 3f: the release of a voucher hold never confirmed, checked by its API (HoVoucherHoldsAPI)
		permissions.add(VOUCHER_HOLDS_RELEASE_PERMISSION);
		// 3.12.0, discounts per item: their import, change, removal and cancellation, checked by its API (ItemDiscountAPI)
		if (applicationModeService.isItemDiscountEnabled()) {
			permissions.add(ITEM_DISCOUNTS_PERMISSION);
		}
		return permissions;
	}

	/**
	 * CMP: "Ajuster le CMP" on the item card (the weighted average cost set by hand, ItemAPI.adjustCost checks it too) and
	 * read:admin-margins, the unit costs of the ticket lines in the admin ticket detail (3.1.2, SalesHeaderAPI checks it);
	 * given to ADMIN at every start wherever the installation keeps its own stock (a store whose supply is not the ERP's,
	 * a head office with headoffice.stock.enabled true); never where the ERP keeps the stock.
	 */
	static final Set<String> COST_ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList("write:admin-item-cost", "read:admin-margins"));

	/** Store with headoffice.url only: the "Head office link" page (task 1.5). */
	static final Set<String> HEAD_OFFICE_LINK_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-holink-status"));

	/**
	 * Store that keeps its own stock (the supply is not the ERP's): the inventory count pages
	 * (docs/modules/inventory-count.md); given to ADMIN at every start. Never on a head office.
	 */
	static final Set<String> INVENTORY_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-inventory-counts", "write:admin-inventory-counts"));

	/**
	 * Every store: the Licence page (the licence upload, also reached while the licence is blocked); in ADMIN_PERMISSIONS
	 * for a new database, given to ADMIN at every start for a database of before. A head office has its own,
	 * read:admin-headoffice-license.
	 */
	static final Set<String> LICENSE_ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList("read:admin-license"));

	/**
	 * 3.1.2: the keys the API checks on the users (UserAccountAPI) and on saving the company information
	 * (CompanyInformationAPI). In ADMIN_PERMISSIONS for a new database; no script ever added them, so they are given to ADMIN
	 * at every start for a database of before. A head office's own keys come with HEAD_OFFICE_ADMIN_PERMISSIONS. 3.2.0: the
	 * writes of the roles (AppRoleAPI). 3.6.0: read:prepare-invoice, checked by "invoice now" only (InvoiceNowService; the
	 * old prepare-invoice call still checks nothing). 3.7.0: the Data import's preview (read) and import (write), checked
	 * by DataImportAPI (a head office: its read:admin-headoffice-data-import, in HEAD_OFFICE_ADMIN_PERMISSIONS). 3.8.0: "run now"
	 * of the loyalty levels (LoyaltyLevelsAPI; a store whose loyalty the head office holds refuses it whatever the right).
	 * 3.12.0: the writes of the General setup (GeneralSetupAPI).
	 */
	static final Set<String> API_CHECKED_ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList("read:admin-users", "write:admin-users",
			"delete:admin-users", "read:admin-company-information", "write:admin-company-information", "write:admin-roles",
			"delete:admin-roles", "read:prepare-invoice", "read:admin-data-import", "write:admin-data-import",
			"write:admin-loyalty-levels-run", // LOYALTY_LEVELS_RUN_PERMISSION (declared below)
			"read:admin-general-setup"));

	/**
	 * 3.12.0: the keys "set as default" now checks (LocationAPI, CustomerAPI), given to ADMIN at every start for a store database
	 * of before. The responsible has the customers' one already; the locations' only where the store ticks it.
	 */
	static final Set<String> SET_DEFAULT_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-locations", "write:admin-customers"));

	/**
	 * RFID (3.1.0): the RFID pages (readers, tags, tag assignment), on a store with rfid.enabled=true only: in ADMIN's set
	 * of a new database, given to ADMIN at the first start with RFID on for a database of before. With RFID off nothing is
	 * added. The POS machines page left this set in 3.2.0 (POS_MACHINES_ADMIN_PERMISSIONS).
	 */
	/**
	 * 3.7.0, loyalty members step 2b: the members import of the head office (LoyaltyImportAPI checks it on every call),
	 * given to its ADMIN at every start (a database of before gets it); other roles are ticked on the Roles page.
	 */
	public static final String LOYALTY_IMPORT_PERMISSION = "write:admin-loyalty-import";

	/**
	 * 3.12.0 (ZEN), a head office with itemdiscount.enabled=true: the discounts per item, imported, changed, removed or
	 * cancelled; reading them is the Items page's right.
	 */
	public static final String ITEM_DISCOUNTS_PERMISSION = "write:admin-item-discounts";

	/**
	 * 3.8.0, loyalty levels B5: "run now" of the levels (LoyaltyLevelsAPI checks it), given to ADMIN at every start of a
	 * head office (headOfficeAdminPermissions) and of a store (API_CHECKED_ADMIN_PERMISSIONS); other roles are ticked on
	 * the Roles page.
	 */
	public static final String LOYALTY_LEVELS_RUN_PERMISSION = "write:admin-loyalty-levels-run";

	/**
	 * 3.7.0, exchange step 3, part 3f: release by hand a voucher hold never confirmed (HoVoucherHoldsAPI checks it), given
	 * to the head office's ADMIN at every start; other roles are ticked on the Roles page (beside the Stores page).
	 */
	public static final String VOUCHER_HOLDS_RELEASE_PERMISSION = "write:admin-headoffice-voucher-holds";

	static final Set<String> RFID_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-rfid-readers", "read:admin-rfid-tags", "read:admin-rfid-assignment"));

	/**
	 * 3.3.0, communication step 4: the Communication page (messages, rules, templates; docs/modules/communication.md), on
	 * a store where the messages are made and sent (ApplicationModeService.isCommunicationSentHere): in ADMIN's set of a
	 * new database, given to ADMIN at every start there (a database of before, or the module turned on later), so the
	 * keys the API checks (CommunicationAPI) never lock an administrator out. With the module off nothing is added; other
	 * roles are ticked on the Roles page. Step 8a: write:admin-communication-campaigns, its own right to launch and cancel
	 * a campaign (the Campaigns tab is read only without it).
	 */
	static final Set<String> COMMUNICATION_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-communication", "write:admin-communication", "write:admin-communication-campaigns"));

	/**
	 * 3.6.0, conventions step 1, part B3: the Conventions pages, the keys the API checks (core.convention.controller.
	 * ConventionAPI), the same on a store and a head office (decision 11). Where the module is on and the conventions are
	 * managed here (ApplicationModeService.isConventionManagedHere: a head office, a store that owns its promotions): in
	 * ADMIN's set of a new database, given to ADMIN at every start there (a database of before, the module turned on
	 * later). Off, or a store whose promotions are the head office's: nothing added. Other roles: the Roles page.
	 */
	static final Set<String> CONVENTION_ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList(
			com.digithink.zsretail.core.convention.controller.ConventionAPI.READ,
			com.digithink.zsretail.core.convention.controller.ConventionAPI.WRITE));

	/**
	 * 3.6.0, conventions step 6, part A1 (decision 17): a store whose promotions, and so conventions, are the head
	 * office's, with the module on: ADMIN reads them (the read-only pages of F1), never the write key (every change there
	 * is refused 409 CONVENTION_OWNED_BY_HEAD_OFFICE anyway). In ADMIN's set of a new database, given to ADMIN at every
	 * start (a store of before); a write key ticked by hand earlier is left as it is (nothing is removed).
	 */
	static final Set<String> CONVENTION_READ_PERMISSIONS = Collections
			.singleton(com.digithink.zsretail.core.convention.controller.ConventionAPI.READ);

	/**
	 * 3.2.0, POS machines step 1: the POS machines page, on every store (RFID or not; docs/modules/pos-machines.md). The key
	 * keeps its 3.1.0 name, so the roles that have it (ADMIN of an RFID store, a role ticked by hand) keep it as it is. In
	 * ADMIN's set of a new store database (adminPermissions), given to ADMIN at every start of a store (a database of
	 * before gets it once); other roles are ticked on the Roles page. Never on a head office.
	 */
	/**
	 * 3.4.0, event log step 6: the Journal page ("Journal des événements", its list and its Excel file), the key the API
	 * checks (store.eventlog.EventLogPageAPI). Every store, whether eventlog.enabled is on or not (the page and its line on
	 * the Roles page are hidden while it is off): in ADMIN's set of a new store database, given to ADMIN at every start of
	 * a store (a database of before, the module turned on later). Never on a head office. Other roles: the Roles page.
	 */
	static final Set<String> EVENT_LOG_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList(com.digithink.zsretail.core.eventlog.service.EventLog.PAGE_PERMISSION,
					com.digithink.zsretail.core.eventlog.service.EventLog.CLEANUP_PERMISSION)); // step 8: the cleanup

	/**
	 * 3.5.0, ticket templates step 2: the page "Modèles de tickets" (read) and its save and reset, the key the API checks
	 * (store.tickettemplate.TicketTemplateAPI). Every store: in ADMIN's set of a new store database, given to ADMIN at
	 * every start of a store (a database of before gets them once). Never on a head office (no page there before step 5).
	 * Other roles: the Roles page.
	 */
	public static final String TICKET_TEMPLATES_READ_PERMISSION = "read:admin-ticket-templates";
	public static final String TICKET_TEMPLATES_WRITE_PERMISSION = "write:admin-ticket-templates";
	static final Set<String> TICKET_TEMPLATE_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList(TICKET_TEMPLATES_READ_PERMISSION, TICKET_TEMPLATES_WRITE_PERMISSION));

	/**
	 * 3.6.0, Réception transfert: the pages "Transferts à recevoir" and "Réceptions de transferts" (read) and the count,
	 * validation and cancel (write), the keys the API checks. Only on a store with transferreception.enabled=true: in the
	 * ADMIN and RESPONSIBLE sets of a new database; ADMIN gets them at every start there, RESPONSIBLE once (the marker row
	 * below: what an admin removes from RESPONSIBLE stays removed). Off: nothing added, nothing removed. Never on a head
	 * office (the switch stops its start). The cashier: the Roles page.
	 */
	public static final String TRANSFER_RECEPTIONS_READ_PERMISSION = "read:admin-transfer-receptions";
	public static final String TRANSFER_RECEPTIONS_WRITE_PERMISSION = "write:admin-transfer-receptions";
	static final Set<String> TRANSFER_RECEPTION_PERMISSIONS = Collections.unmodifiableSet(new HashSet<>(
			Arrays.asList(TRANSFER_RECEPTIONS_READ_PERMISSION, TRANSFER_RECEPTIONS_WRITE_PERMISSION)));

	/**
	 * 3.6.0: the read-only General Setup row written when RESPONSIBLE got the Réception transfert rights (once, at the
	 * first start with the module on; its value: when). As TillRightsMigration.MARKER: delete it to give them again.
	 */
	public static final String TRANSFER_RECEPTION_RIGHTS_MARKER = "TRANSFER_RECEPTION_RIGHTS_GIVEN";

	static final Set<String> POS_MACHINES_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-rfid-pos-machines"));

	/**
	 * 3.2.0, step 7: the page of the scanned tickets taken (meal tickets, gift cheques): in ADMIN's set of a new database,
	 * given to ADMIN at every start of a store (a database of before gets it once); RESPONSIBLE has it on a new database,
	 * else ticked on the Roles page.
	 */
	static final Set<String> SCANNED_TICKETS_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-scanned-tickets"));

	/** Store whose goods come from the head office (step 7A): the BL reception page; given to ADMIN at every start. */
	static final Set<String> SUPPLY_ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList("read:admin-holink-deliveries"));

	/**
	 * Store whose goods come from the head office (3.1.1): the "Commandes centrale" pages, the orders to the head office
	 * (docs/modules/store-orders.md); given to ADMIN at every start, as the BL reception page.
	 */
	static final Set<String> STORE_ORDER_ADMIN_PERMISSIONS = new HashSet<>(
			Arrays.asList("read:admin-store-orders", "write:admin-store-orders"));

	private static final Set<String> ADMIN_PERMISSIONS = new HashSet<>(Arrays.asList("read:home",
			"read:admin-users", "write:admin-users", "delete:admin-users", "read:admin-sessions-history", "read:day-journal", "read:tickets-history", "read:admin-item-barcodes",
			"read:admin-item-management", "read:admin-print-product-labels", "read:admin-item-families",
			"read:admin-item-subfamilies", "read:admin-customers", "write:admin-customers", "delete:admin-customers",
			"read:admin-vendors", "write:admin-vendors", "read:admin-locations", "read:admin-sales-prices",
			"read:admin-sales-discounts", "read:admin-promotions", "read:admin-payment-methods",
			"write:admin-payment-methods", "read:admin-general-setup", "read:admin-sales", "read:admin-returns",
			"read:admin-statistics", "read:admin-purchases", "read:purchase-history", "read:purchase-new",
			"write:purchase-new", "read:admin-purchase-invoices", "read:admin-warranty",
			"write:admin-warranty", "read:admin-erp-jobs", "read:admin-erp-communications", "read:admin-invoices",
			"read:admin-badge-scan-history", "read:admin-loyalty-members", "write:admin-loyalty-members",
			"read:admin-loyalty-programs", "write:admin-loyalty-programs", "write:admin-loyalty-levels-run",
			"read:admin-loyalty-transactions", "read:admin-loyalty-member-functions", "write:admin-loyalty-member-functions",
			"read:admin-data-import",
			"write:admin-data-import", "read:admin-report-sales", "read:admin-report-purchases",
			"read:admin-report-stock", "read:admin-report-stock-movements", "read:admin-report-loyalty",
			"read:admin-report-sessions", "read:admin-report-promotions",
			"read:admin-company-information", "write:admin-company-information", "read:admin-license", "read:admin-roles",
			"write:admin-roles", "delete:admin-roles", "read:change-payment-method", "read:view-session-amounts",
			"read:verify-session", "read:prepare-invoice", "read:admin-scanned-tickets"));

	private static final java.util.Set<String> RESPONSIBLE_PERMISSIONS = new java.util.HashSet<>(
			java.util.Arrays.asList("read:home",
					"read:admin-sessions-history", "read:day-journal", "read:tickets-history", "read:admin-item-barcodes",
					"read:admin-item-management", "read:admin-item-families", "read:admin-item-subfamilies",
					"read:admin-print-product-labels", "read:admin-sales-prices", "read:admin-sales-discounts",
					"read:admin-promotions", "read:admin-customers", "write:admin-customers", "delete:admin-customers",
					"read:admin-vendors", "write:admin-vendors", "read:admin-sales", "read:admin-returns",
					"read:admin-statistics", "read:admin-purchases", "read:purchase-history", "read:purchase-new",
					"write:purchase-new", "read:admin-purchase-invoices", "read:admin-warranty",
					"write:admin-warranty", "read:admin-badge-scan-history", "read:admin-loyalty-members",
					"write:admin-loyalty-members", "read:admin-loyalty-programs", "write:admin-loyalty-programs",
					"read:admin-loyalty-transactions", "read:admin-loyalty-member-functions",
					"write:admin-loyalty-member-functions", "read:admin-report-sales", "read:admin-report-loyalty",
					"read:admin-report-sessions", "read:admin-report-promotions",
					"read:verify-session", "read:admin-scanned-tickets"));
	static {
		RESPONSIBLE_PERMISSIONS.addAll(TILL_PERMISSIONS); // step C: a role of a store only
		RESPONSIBLE_PERMISSIONS.addAll(CASH_MOVEMENT_PERMISSIONS); // 3.2.0, POS machines step 5 (not the cashier's)
		RESPONSIBLE_PERMISSIONS.addAll(GIFT_RETURN_PERMISSIONS); // 3.12.0 (not the cashier's)
		RESPONSIBLE_PERMISSIONS.add(OPEN_MACHINE_SESSION_PERMISSION); // 3.9.0: not the cashier's
		RESPONSIBLE_PERMISSIONS.addAll(CART_PERMISSIONS); // 3.6.0: removing a cart line, emptying the cart
		RESPONSIBLE_PERMISSIONS.addAll(RETURN_TYPE_PERMISSIONS); // 3.9.1: a return in cash, as a voucher
	}

	private static final java.util.Set<String> POS_PERMISSIONS = new java.util.HashSet<>(
			java.util.Arrays.asList("read:cashier-interface"));
	static {
		POS_PERMISSIONS.addAll(TILL_PERMISSIONS); // step C: the cashier's too; the store restricts them on the Roles page
		POS_PERMISSIONS.addAll(CART_PERMISSIONS); // 3.6.0: the cashier's too, as the five
		POS_PERMISSIONS.addAll(RETURN_TYPE_PERMISSIONS); // 3.9.1: the cashier's too, as till:make-return
	}

	/**
	 * 3.13.0: the roles a head office starts with for its stores (docs/modules/store-users.md): the ones of a new store, by their
	 * name; the Responsable with "Réception transfert", which a store with that module gives him. ADMIN is each store's.
	 */
	public static java.util.List<AppRole> defaultStoreRoles() {
		AppRole responsible = new AppRole("RESPONSIBLE", "Responsable", false);
		responsible.setPermissions(new HashSet<>(RESPONSIBLE_PERMISSIONS));
		responsible.getPermissions().addAll(TRANSFER_RECEPTION_PERMISSIONS);
		AppRole cashier = new AppRole("POS_USER", "Caissier", true);
		cashier.setPermissions(new HashSet<>(POS_PERMISSIONS));
		return Arrays.asList(responsible, cashier);
	}

	/**
	 * An empty database: the administrator alone (3.12.0; before, a responsible and a cashier too, with passwords everybody knew). They
	 * choose their own password at their first sign-in, then create the other users on the Users page.
	 */
	private void initUsers() {
		UserAccount admin = new UserAccount();
		admin.setUsername(FactoryPasswords.ADMIN);
		admin.setFullName("System Administrator");
		admin.setPassword(passwordEncoder.encode(FactoryPasswords.OF_ADMIN));
		admin.setEmail("admin@zsretail.tn");
		admin.setActive(true);
		admin.setAppRole(appRoleRepository.findByName("ADMIN").orElse(null));
		admin.setCreatedBy("System");
		admin.setUpdatedBy("System");
		userRepository.save(admin);
		log.info("First start: the user '{}' was created; they choose their password at the first sign-in, then create the others",
				admin.getUsername());
	}

	/**
	 * Create initial payment methods for Tunisia
	 */
	private void initPaymentMethods() {
		// Client Espèce - Order 1
		PaymentMethod clientCash = new PaymentMethod();
		clientCash.setCode("CLIENT_ESPECES");
		clientCash.setName("Client Espèce");
		clientCash.setType(PaymentMethodType.CLIENT_ESPECES);
		clientCash.setDescription("Paiement en espèces du client");
		clientCash.setActive(true);
		clientCash.setDisplayOrder(1);
		clientCash.setCreatedBy("System");
		clientCash.setUpdatedBy("System");
		paymentMethodRepository.save(clientCash);

		// Client TPE (Terminal de paiement électronique) - Order 2
		PaymentMethod clientTpe = new PaymentMethod();
		clientTpe.setCode("CLIENT_TPE");
		clientTpe.setName("Client TPE");
		clientTpe.setType(PaymentMethodType.CLIENT_TPE);
		clientTpe.setDescription("Paiement via terminal électronique (TPE)");
		clientTpe.setActive(true);
		clientTpe.setDisplayOrder(2);
		clientTpe.setAskTitleNumber(true); // 3.2.0, step 5: the slip number, optional
		clientTpe.setCreatedBy("System");
		clientTpe.setUpdatedBy("System");
		paymentMethodRepository.save(clientTpe);

		// 3.2.0: Ticket Restaurant (order 3) and Chèque Cadeau (order 4) are no longer fixed types: on a new store they
		// come at the end, scanned-tickets methods (step 3); an existing database keeps its rows, converted by
		// PaymentMethodsUpgrade (this seed runs on an empty table only)

		// Client Chèque - Order 5 (3.2.0: the N° titre length 7, before the setting PAYMENT_METHOD_CLIENT_CHEQUE_...)
		PaymentMethod clientCheque = new PaymentMethod();
		clientCheque.setCode("CLIENT_CHEQUE");
		clientCheque.setName("Client Chèque");
		clientCheque.setType(PaymentMethodType.CLIENT_CHEQUE);
		clientCheque.setDescription("Paiement par chèque client");
		clientCheque.setRequireTitleNumber(true);
		clientCheque.setTitleNumberLength(7);
		clientCheque.setRequireDrawerName(true);
		clientCheque.setRequireIssuingBank(true);
		clientCheque.setActive(true);
		clientCheque.setDisplayOrder(5);
		clientCheque.setCreatedBy("System");
		clientCheque.setUpdatedBy("System");
		paymentMethodRepository.save(clientCheque);

		// Client Traite - Order 6 (3.2.0: the N° titre length 7, before the setting PAYMENT_METHOD_CLIENT_TRAITE_...)
		PaymentMethod clientTraite = new PaymentMethod();
		clientTraite.setCode("CLIENT_TRAITE");
		clientTraite.setName("Client Traite");
		clientTraite.setType(PaymentMethodType.CLIENT_TRAITE);
		clientTraite.setDescription("Paiement par traite client");
		clientTraite.setRequireTitleNumber(true);
		clientTraite.setTitleNumberLength(7);
		clientTraite.setRequireDueDate(true);
		clientTraite.setRequireDrawerName(true);
		clientTraite.setRequireIssuingBank(true);
		clientTraite.setActive(true);
		clientTraite.setDisplayOrder(6);
		clientTraite.setCreatedBy("System");
		clientTraite.setUpdatedBy("System");
		paymentMethodRepository.save(clientTraite);

		// Dépôt en banque - Order 7
		PaymentMethod bankDeposit = new PaymentMethod();
		bankDeposit.setCode("DEPOT_BANQUE");
		bankDeposit.setName("Dépôt en banque");
		bankDeposit.setType(PaymentMethodType.DEPOT_BANQUE);
		bankDeposit.setDescription("Dépôt des fonds en banque");
		bankDeposit.setActive(true);
		bankDeposit.setDisplayOrder(7);
		bankDeposit.setCreatedBy("System");
		bankDeposit.setUpdatedBy("System");
		paymentMethodRepository.save(bankDeposit);

		// Return Voucher - Order 8
		PaymentMethod returnVoucher = new PaymentMethod();
		returnVoucher.setCode("RETURN_VOUCHER");
		returnVoucher.setName("Bon de Retour");
		returnVoucher.setType(PaymentMethodType.RETURN_VOUCHER);
		returnVoucher.setDescription("Bon de retour émis pour un retour de produit");
		returnVoucher.setActive(true);
		returnVoucher.setSendToErp(false); // 3.2.0, step 3b: a return voucher never goes to the ERP's payments
		returnVoucher.setDisplayOrder(8);
		returnVoucher.setCreatedBy("System");
		returnVoucher.setUpdatedBy("System");
		paymentMethodRepository.save(returnVoucher);

		// Virement Bancaire - Order 9
		PaymentMethod virementBancaire = new PaymentMethod();
		virementBancaire.setCode("VIREMENT_BANCAIRE");
		virementBancaire.setName("Virement Bancaire");
		virementBancaire.setType(PaymentMethodType.VIREMENT_BANCAIRE);
		virementBancaire.setDescription("Paiement par virement bancaire");
		virementBancaire.setActive(true);
		virementBancaire.setDisplayOrder(9);
		virementBancaire.setCreatedBy("System");
		virementBancaire.setUpdatedBy("System");
		paymentMethodRepository.save(virementBancaire);

		// Retenue à la source - Order 10, inactive: the admin switches it on and types the ERP code as its code
		PaymentMethod retenueSource = new PaymentMethod();
		retenueSource.setCode("RETENUE_SOURCE");
		retenueSource.setName("Retenue à la source");
		retenueSource.setType(PaymentMethodType.RETENUE_SOURCE);
		retenueSource.setDescription("Paiement par retenue à la source");
		retenueSource.setActive(false);
		retenueSource.setDisplayOrder(10);
		retenueSource.setCreatedBy("System");
		retenueSource.setUpdatedBy("System");
		paymentMethodRepository.save(retenueSource);

		// 3.2.0, step 3: a new store gets two scanned-tickets methods, inactive, with the common issuers (inactive too,
		// CommonTicketIssuers). 3.14.0: a new head office too, with the same codes: its list then finds the stores' own
		// methods. An existing database gets nothing: its admin adds the issuers.
		seedScannedTickets("TICKET_RESTAURANT", "Ticket Restaurant", "Paiement par tickets restaurant scannés", 3,
				CommonTicketIssuers.Kind.MEAL);
		seedScannedTickets("CHEQUE_CADEAU", "Chèque Cadeau", "Paiement par chèques cadeaux scannés", 4,
				CommonTicketIssuers.Kind.GIFT);
	}

	private void seedScannedTickets(String code, String name, String description, int order,
			CommonTicketIssuers.Kind kind) {
		PaymentMethod method = new PaymentMethod();
		method.setCode(code);
		method.setName(name);
		method.setDescription(description);
		method.setBehaviour(PaymentMethodBehaviour.SCANNED_TICKETS);
		method.setActive(false);
		method.setDisplayOrder(order);
		method.setCreatedBy("System");
		method.setUpdatedBy("System");
		method = paymentMethodRepository.save(method);
		for (CommonTicketIssuers.Issuer issuer : CommonTicketIssuers.of(kind)) {
			acceptedTicketRepository.save(CommonTicketIssuers.line(issuer, method));
		}
	}

	/**
	 * Create initial customers for Hammai Group Tunisia
	 */
//	private void initDefaultCustomer() {
//		// Passenger customer (for POS tickets when no customer selected)
//		Customer passengerCustomer = new Customer();
//		passengerCustomer.setCustomerCode("PASSENGER");
//		passengerCustomer.setName("Passenger Customer");
//		passengerCustomer.setEmail("passenger@pos.local");
//		passengerCustomer.setPhone("0000000000"); // Required field, use placeholder
//		passengerCustomer.setAddress("");
//		passengerCustomer.setCity("");
//		passengerCustomer.setCountry("");
//		passengerCustomer.setActive(true);
//		passengerCustomer.setCreatedBy("System");
//		passengerCustomer.setUpdatedBy("System");
//		customerRepository.save(passengerCustomer);
//	}
//
//	/**
//	 * Create initial item families
//	 */
//	private void initItemFamilies() {
//		ItemFamily electronics = new ItemFamily();
//		electronics.setCode("FAM_ELECTRONICS");
//		electronics.setName("Électronique");
//		electronics.setDescription("Produits électroniques et accessoires");
//		electronics.setDisplayOrder(1);
//		electronics.setCreatedBy("System");
//		electronics.setUpdatedBy("System");
//		itemFamilyRepository.save(electronics);
//
//		ItemFamily services = new ItemFamily();
//		services.setCode("FAM_SERVICES");
//		services.setName("Services");
//		services.setDescription("Prestations de service");
//		services.setDisplayOrder(2);
//		services.setCreatedBy("System");
//		services.setUpdatedBy("System");
//		itemFamilyRepository.save(services);
//
//		ItemFamily promotions = new ItemFamily();
//		promotions.setCode("FAM_PROMOTIONS");
//		promotions.setName("Promotions");
//		promotions.setDescription("Offres promotionnelles et packs");
//		promotions.setDisplayOrder(3);
//		promotions.setCreatedBy("System");
//		promotions.setUpdatedBy("System");
//		itemFamilyRepository.save(promotions);
//	}
//
//	/**
//	 * Create initial item sub-families
//	 */
//	private void initItemSubFamilies() {
//		ItemFamily electronics = itemFamilyRepository.findByCode("FAM_ELECTRONICS").orElse(null);
//		ItemFamily services = itemFamilyRepository.findByCode("FAM_SERVICES").orElse(null);
//		ItemFamily promotions = itemFamilyRepository.findByCode("FAM_PROMOTIONS").orElse(null);
//
//		if (electronics != null) {
//			ItemSubFamily smartphones = new ItemSubFamily();
//			smartphones.setCode("SUB_ELECTRONICS_MOBILE");
//			smartphones.setName("Smartphones");
//			smartphones.setDescription("Téléphones intelligents et mobiles");
//			smartphones.setDisplayOrder(1);
//			smartphones.setItemFamily(electronics);
//			smartphones.setCreatedBy("System");
//			smartphones.setUpdatedBy("System");
//			itemSubFamilyRepository.save(smartphones);
//
//			ItemSubFamily accessories = new ItemSubFamily();
//			accessories.setCode("SUB_ELECTRONICS_ACCESSORIES");
//			accessories.setName("Accessoires");
//			accessories.setDescription("Accessoires électroniques divers");
//			accessories.setDisplayOrder(2);
//			accessories.setItemFamily(electronics);
//			accessories.setCreatedBy("System");
//			accessories.setUpdatedBy("System");
//			itemSubFamilyRepository.save(accessories);
//		}
//
//		if (services != null) {
//			ItemSubFamily installations = new ItemSubFamily();
//			installations.setCode("SUB_SERVICES_INSTALL");
//			installations.setName("Installation");
//			installations.setDescription("Services d'installation et configuration");
//			installations.setDisplayOrder(1);
//			installations.setItemFamily(services);
//			installations.setCreatedBy("System");
//			installations.setUpdatedBy("System");
//			itemSubFamilyRepository.save(installations);
//		}
//
//		if (promotions != null) {
//			ItemSubFamily bundles = new ItemSubFamily();
//			bundles.setCode("SUB_PROMOTIONS_BUNDLES");
//			bundles.setName("Packs Promotionnels");
//			bundles.setDescription("Packs combinant plusieurs produits");
//			bundles.setDisplayOrder(1);
//			bundles.setItemFamily(promotions);
//			bundles.setCreatedBy("System");
//			bundles.setUpdatedBy("System");
//			itemSubFamilyRepository.save(bundles);
//		}
//	}
//
//	/**
//	 * Create initial items/products for Hammai Group Tunisia
//	 */
//	private void initItems() {
//		ItemFamily electronics = itemFamilyRepository.findByCode("FAM_ELECTRONICS").orElse(null);
//		ItemFamily servicesFamily = itemFamilyRepository.findByCode("FAM_SERVICES").orElse(null);
//		ItemFamily promotionsFamily = itemFamilyRepository.findByCode("FAM_PROMOTIONS").orElse(null);
//
//		ItemSubFamily smartphones = itemSubFamilyRepository.findByCode("SUB_ELECTRONICS_MOBILE").orElse(null);
//		ItemSubFamily accessories = itemSubFamilyRepository.findByCode("SUB_ELECTRONICS_ACCESSORIES").orElse(null);
//		ItemSubFamily installations = itemSubFamilyRepository.findByCode("SUB_SERVICES_INSTALL").orElse(null);
//		ItemSubFamily bundles = itemSubFamilyRepository.findByCode("SUB_PROMOTIONS_BUNDLES").orElse(null);
//
//		// Product 1
//		Item item1 = new Item();
//		item1.setItemCode("PROD001");
//		item1.setName("Produit Premium");
//		item1.setDescription("Produit de haute qualité premium");
//		item1.setType(ItemType.PRODUCT);
//		item1.setUnitPrice(250.00);
//		item1.setCostPrice(180.00);
//		item1.setStockQuantity(150);
//		item1.setMinStockLevel(20);
//		item1.setBarcode("1234567890123");
//		item1.setTaxable(true);
//		item1.setTaxRate(0.19); // 19% VAT in Tunisia
//		item1.setUnitOfMeasure("PIECE");
//		item1.setCategory("Électronique");
//		item1.setBrand("Hammai Brand");
//		item1.setItemFamily(electronics);
//		item1.setItemSubFamily(smartphones);
//		item1.setActive(true);
//		item1.setCreatedBy("System");
//		item1.setUpdatedBy("System");
//		itemRepository.save(item1);
//
//		// Product 2
//		Item item2 = new Item();
//		item2.setItemCode("PROD002");
//		item2.setName("Produit Standard");
//		item2.setDescription("Produit standard de qualité");
//		item2.setType(ItemType.PRODUCT);
//		item2.setUnitPrice(150.00);
//		item2.setCostPrice(100.00);
//		item2.setStockQuantity(300);
//		item2.setMinStockLevel(50);
//		item2.setBarcode("1234567890124");
//		item2.setTaxable(true);
//		item2.setTaxRate(0.19);
//		item2.setUnitOfMeasure("PIECE");
//		item2.setCategory("Électronique");
//		item2.setBrand("Hammai Brand");
//		item2.setItemFamily(electronics);
//		item2.setItemSubFamily(accessories);
//		item2.setActive(true);
//		item2.setCreatedBy("System");
//		item2.setUpdatedBy("System");
//		itemRepository.save(item2);
//
//		// Product 3
//		Item item3 = new Item();
//		item3.setItemCode("PROD003");
//		item3.setName("Produit Économique");
//		item3.setDescription("Produit économique pour tous");
//		item3.setType(ItemType.PRODUCT);
//		item3.setUnitPrice(75.00);
//		item3.setCostPrice(50.00);
//		item3.setStockQuantity(500);
//		item3.setMinStockLevel(100);
//		item3.setBarcode("1234567890125");
//		item3.setTaxable(true);
//		item3.setTaxRate(0.19);
//		item3.setUnitOfMeasure("PIECE");
//		item3.setCategory("Électronique");
//		item3.setBrand("Hammai Brand");
//		item3.setItemFamily(electronics);
//		item3.setItemSubFamily(accessories);
//		item3.setActive(true);
//		item3.setCreatedBy("System");
//		item3.setUpdatedBy("System");
//		itemRepository.save(item3);
//
//		// Service
//		Item service = new Item();
//		service.setItemCode("SERV001");
//		service.setName("Service Installation");
//		service.setDescription("Service d'installation professionnel");
//		service.setType(ItemType.SERVICE);
//		service.setUnitPrice(350.00);
//		service.setCostPrice(200.00);
//		service.setStockQuantity(999999); // Unlimited for services
//		service.setTaxable(true);
//		service.setTaxRate(0.19);
//		service.setUnitOfMeasure("SERVICE");
//		service.setCategory("Services");
//		service.setBrand("Hammai Services");
//		service.setItemFamily(servicesFamily);
//		service.setItemSubFamily(installations);
//		service.setActive(true);
//		service.setCreatedBy("System");
//		service.setUpdatedBy("System");
//		itemRepository.save(service);
//
//		// Package Deal
//		Item packageDeal = new Item();
//		packageDeal.setItemCode("PKG001");
//		packageDeal.setName("Pack Promo");
//		packageDeal.setDescription("Pack promotionnel spécial");
//		packageDeal.setType(ItemType.PACKAGE);
//		packageDeal.setUnitPrice(800.00);
//		packageDeal.setCostPrice(600.00);
//		packageDeal.setStockQuantity(50);
//		packageDeal.setMinStockLevel(10);
//		packageDeal.setTaxable(true);
//		packageDeal.setTaxRate(0.19);
//		packageDeal.setUnitOfMeasure("PACK");
//		packageDeal.setCategory("Offres Promotionnelles");
//		packageDeal.setBrand("Hammai Promo");
//		packageDeal.setItemFamily(promotionsFamily);
//		packageDeal.setItemSubFamily(bundles);
//		packageDeal.setActive(true);
//		packageDeal.setCreatedBy("System");
//		packageDeal.setUpdatedBy("System");
//		itemRepository.save(packageDeal);
//	}
//
//	/**
//	 * Create initial item barcodes
//	 */
//	private void initItemBarcodes() {
//		// Get items
//		Item item1 = itemRepository.findByItemCode("PROD001").orElse(null);
//		Item item2 = itemRepository.findByItemCode("PROD002").orElse(null);
//		Item item3 = itemRepository.findByItemCode("PROD003").orElse(null);
//		Item packageDeal = itemRepository.findByItemCode("PKG001").orElse(null);
//
//		if (item1 != null) {
//			// Primary barcode for item1
//			ItemBarcode barcode1 = new ItemBarcode();
//			barcode1.setItem(item1);
//			barcode1.setBarcode("1234567890123");
//			barcode1.setDescription("Primary barcode");
//			barcode1.setIsPrimary(true);
//			barcode1.setActive(true);
//			barcode1.setCreatedBy("System");
//			barcode1.setUpdatedBy("System");
//			itemBarcodeRepository.save(barcode1);
//
//			// Additional barcode for item1
//			ItemBarcode barcode1a = new ItemBarcode();
//			barcode1a.setItem(item1);
//			barcode1a.setBarcode("1234567890123-ALT");
//			barcode1a.setDescription("Alternative barcode");
//			barcode1a.setIsPrimary(false);
//			barcode1a.setActive(true);
//			barcode1a.setCreatedBy("System");
//			barcode1a.setUpdatedBy("System");
//			itemBarcodeRepository.save(barcode1a);
//		}
//
//		if (item2 != null) {
//			// Primary barcode for item2
//			ItemBarcode barcode2 = new ItemBarcode();
//			barcode2.setItem(item2);
//			barcode2.setBarcode("1234567890124");
//			barcode2.setDescription("Primary barcode");
//			barcode2.setIsPrimary(true);
//			barcode2.setActive(true);
//			barcode2.setCreatedBy("System");
//			barcode2.setUpdatedBy("System");
//			itemBarcodeRepository.save(barcode2);
//
//			// Additional barcodes for item2
//			ItemBarcode barcode2a = new ItemBarcode();
//			barcode2a.setItem(item2);
//			barcode2a.setBarcode("1234567890124-A");
//			barcode2a.setDescription("Alternative barcode A");
//			barcode2a.setIsPrimary(false);
//			barcode2a.setActive(true);
//			barcode2a.setCreatedBy("System");
//			barcode2a.setUpdatedBy("System");
//			itemBarcodeRepository.save(barcode2a);
//
//			ItemBarcode barcode2b = new ItemBarcode();
//			barcode2b.setItem(item2);
//			barcode2b.setBarcode("1234567890124-B");
//			barcode2b.setDescription("Alternative barcode B");
//			barcode2b.setIsPrimary(false);
//			barcode2b.setActive(true);
//			barcode2b.setCreatedBy("System");
//			barcode2b.setUpdatedBy("System");
//			itemBarcodeRepository.save(barcode2b);
//		}
//
//		if (item3 != null) {
//			// Primary barcode for item3
//			ItemBarcode barcode3 = new ItemBarcode();
//			barcode3.setItem(item3);
//			barcode3.setBarcode("1234567890125");
//			barcode3.setDescription("Primary barcode");
//			barcode3.setIsPrimary(true);
//			barcode3.setActive(true);
//			barcode3.setCreatedBy("System");
//			barcode3.setUpdatedBy("System");
//			itemBarcodeRepository.save(barcode3);
//		}
//
//		if (packageDeal != null) {
//			// Barcode for package deal
//			ItemBarcode pkgBarcode = new ItemBarcode();
//			pkgBarcode.setItem(packageDeal);
//			pkgBarcode.setBarcode("9876543210987");
//			pkgBarcode.setDescription("Package barcode");
//			pkgBarcode.setIsPrimary(true);
//			pkgBarcode.setActive(true);
//			pkgBarcode.setCreatedBy("System");
//			pkgBarcode.setUpdatedBy("System");
//			itemBarcodeRepository.save(pkgBarcode);
//		}
//	}

//	/**
//	 * Create initial locations/stores
//	 */
//	private void initLocations() {
//		// Main Store / Headquarters
//		Location mainStore = new Location();
//		mainStore.setLocationCode("LOC001");
//		mainStore.setName("Magasin Principal");
//		mainStore.setDescription("Magasin principal et siège social");
//		mainStore.setAddress("Zone Industrielle");
//		mainStore.setCity("Tunis");
//		mainStore.setState("Tunis");
//		mainStore.setCountry("Tunisie");
//		mainStore.setPostalCode("1000");
//		mainStore.setPhone("+216 71 234 567");
//		mainStore.setEmail("store1@hammai-group.tn");
//		mainStore.setContactPerson("Manager Principal");
//		mainStore.setIsDefault(true);
//		mainStore.setActive(true);
//		mainStore.setCreatedBy("System");
//		mainStore.setUpdatedBy("System");
//		locationRepository.save(mainStore);
//
//		// Branch Store 1
//		Location branch1 = new Location();
//		branch1.setLocationCode("LOC002");
//		branch1.setName("Succursale Sfax");
//		branch1.setDescription("Succursale dans la ville de Sfax");
//		branch1.setAddress("Avenue Habib Bourguiba");
//		branch1.setCity("Sfax");
//		branch1.setState("Sfax");
//		branch1.setCountry("Tunisie");
//		branch1.setPostalCode("3000");
//		branch1.setPhone("+216 74 345 678");
//		branch1.setEmail("store2@hammai-group.tn");
//		branch1.setContactPerson("Manager Sfax");
//		branch1.setIsDefault(false);
//		branch1.setActive(true);
//		branch1.setCreatedBy("System");
//		branch1.setUpdatedBy("System");
//		locationRepository.save(branch1);
//
//		// Branch Store 2
//		Location branch2 = new Location();
//		branch2.setLocationCode("LOC003");
//		branch2.setName("Succursale Ariana");
//		branch2.setDescription("Succursale dans la région d'Ariana");
//		branch2.setAddress("Avenue de la République");
//		branch2.setCity("Ariana");
//		branch2.setState("Ariana");
//		branch2.setCountry("Tunisie");
//		branch2.setPostalCode("2080");
//		branch2.setPhone("+216 71 456 789");
//		branch2.setEmail("store3@hammai-group.tn");
//		branch2.setContactPerson("Manager Ariana");
//		branch2.setIsDefault(false);
//		branch2.setActive(true);
//		branch2.setCreatedBy("System");
//		branch2.setUpdatedBy("System");
//		locationRepository.save(branch2);
//
//		// Warehouse
//		Location warehouse = new Location();
//		warehouse.setLocationCode("LOC004");
//		warehouse.setName("Entrepôt Central");
//		warehouse.setDescription("Entrepôt central pour stockage");
//		warehouse.setAddress("Zone Logistique");
//		warehouse.setCity("Ben Arous");
//		warehouse.setState("Ben Arous");
//		warehouse.setCountry("Tunisie");
//		warehouse.setPostalCode("2013");
//		warehouse.setPhone("+216 71 567 890");
//		warehouse.setEmail("warehouse@hammai-group.tn");
//		warehouse.setContactPerson("Responsable Entrepôt");
//		warehouse.setIsDefault(false);
//		warehouse.setActive(true);
//		warehouse.setCreatedBy("System");
//		warehouse.setUpdatedBy("System");
//		locationRepository.save(warehouse);
//	}

	/**
	 * First run without an ERP: creates the "Passenger Customer" and writes its code
	 * into the PASSENGER_CUSTOMER general-setup entry so the POS can use it
	 * immediately without any manual configuration.
	 */
	private void ensurePassengerCustomer() {
		final String code = "PASSENGER";
		if (customerRepository.findByCustomerCode(code).isPresent()) {
			return;
		}
		com.digithink.zsretail.core.model.Customer passenger = new com.digithink.zsretail.core.model.Customer();
		passenger.setCustomerCode(code);
		passenger.setName("Passenger Customer");
		passenger.setPhone("00000000");
		passenger.setActive(true);
		passenger.setCreatedBy("System");
		passenger.setUpdatedBy("System");
		customerRepository.save(passenger);

		// Wire the code into PASSENGER_CUSTOMER config (override the empty default)
		generalSetupRepository.findByCode("PASSENGER_CUSTOMER").ifPresent(cfg -> {
			cfg.setValeur(code);
			cfg.setUpdatedBy("System");
			generalSetupRepository.save(cfg);
		});
	}

	// ─────────────────────────────────────────────────────────────────────────
	// General Setup — idempotent ensure (runs on every startup)
	// ─────────────────────────────────────────────────────────────────────────

	/**
	 * Ensures every known GeneralSetup config key exists in the database. Called
	 * unconditionally on every startup — each key is individually guarded by a
	 * findByCode check, so already-existing entries are never touched.
	 * Mode-specific keys are only inserted when the matching mode is active.
	 */
	private void ensureAllGeneralSetupConfigs() {

		// ── POS / Location ────────────────────────────────────────────────────
		ensureConfig("DEFAULT_LOCATION", "", "Default location code for the system", false, ConfigType.STRING);
		ensureConfig("PASSENGER_CUSTOMER", "", "Passenger customer code for POS tickets when no customer is selected",
				false, ConfigType.STRING);
		// Step C (3.1.0): ALWAYS_SHOW_BADGE_SCAN_POPUP is retired (TillRightsMigration reads it once, then deletes it)
		ensureConfig("POS_SHOW_IMAGES", "true",
				"Show product/family/subfamily images in POS cashier screen. Set to false to disable images if the system is slow.",
				false, ConfigType.BOOLEAN);
		ensureConfig("POS_SHOW_STOCK", "false",
				"Show stock quantity on item cards in the POS cashier screen. Only relevant without an ERP.",
				false, ConfigType.BOOLEAN);
		if (!applicationModeService.isHeadOffice()) { // 2.2.2: the POS screen of a store (a head office never sells)
			ensureConfig(PosCatalogueService.HIDE_EMPTY_FAMILIES, "false",
					"Hide the families without an item to sell in the POS screen (an item counts when it is active, shown in the POS and has a price). Other pages keep every family.",
					false, ConfigType.BOOLEAN);
			ensureConfig(PosCatalogueService.HIDE_EMPTY_SUB_FAMILIES, "false",
					"Hide the sub-families without an item to sell in the POS screen (same rule as the families). Other pages keep every sub-family.",
					false, ConfigType.BOOLEAN);
			ensureConfig("POS_AMOUNTS_3_DECIMALS", "false",
					"Show amounts with 3 decimals on the POS screens (POS, payment and return screens) instead of 2. Display only: admin pages, reports and printed documents do not change.",
					false, ConfigType.BOOLEAN);
			// 3.1.1: how the POS screen opens on a till that has no choice of its own yet (docs/modules/general-setup.md)
			ensureConfig(AppConfigAPI.POS_CATALOGUE_VISIBLE, "false",
					"Show the item catalogue (families and tiles) when the POS screen opens. Off: the screen opens on the ticket, the icon at the top left shows the catalogue. Each till then keeps the cashier's choice; table management always shows it.",
					false, ConfigType.BOOLEAN);
			// 3.13.0: one tile per article in the POS screen (docs/modules/pos-variants.md)
			ensureConfig(AppConfigAPI.POS_GROUP_VARIANTS, "false",
					"One tile per article in the POS screen, its sizes and colours in a popup. Off: one tile per variant. Nothing changes for a catalogue without variants.",
					false, ConfigType.BOOLEAN);
			// 3.1.0: the ticket printed when the cashier closes the session (docs/modules/cash-sessions.md)
			ensureConfigWithOptions(AppConfigAPI.CASHIER_CLOSING_TICKET, "Z",
					"Ticket printed when the cashier closes the session: Z = the full ticket Z (sales, VAT, returns, payments, control), DECLARED = the amounts declared only.",
					false, ConfigType.SELECT, "Z,DECLARED");
			// Step D (3.1.0): how long a badge scan's grant stays good (TillGrantService, docs/modules/badge-permissions.md)
			ensureConfig("TILL_GRANT_MAX_MINUTES", "240",
					"Minutes a badge scan's authorisation stays good at the till when no ticket used it (one action, once, while the cashier's session is open). A value that is not a positive number counts as 240.",
					false, ConfigType.NUMBER);
			// 3.2.0, POS machines step 2: who the cash drawer belongs to (docs/modules/pos-machines.md); a store only
			ensureConfigWithOptions(AppConfigAPI.CASH_DRAWER_OWNER, "CASHIER",
					// description: general_setup.description is varchar(255); the full text is the page's help
					"Who the cash drawer belongs to: CASHIER (nothing refused) or POS_MACHINE (sessions only on registered, active POS machines, one each; selling only on the session's one). Not changed while a session is open.",
					false, ConfigType.SELECT, "CASHIER,POS_MACHINE");
			// 3.9.0, "passation de caisse": off by default; a store only
			ensureConfigWithOptions(AppConfigAPI.CASHIER_CHANGE, "OFF",
					"Change of cashier during an open session: OFF (a session keeps its cashier) or WITHOUT_COUNT (on). On only when CASH_DRAWER_OWNER is POS_MACHINE. Not changed while a session is open.",
					false, ConfigType.SELECT, "OFF,WITHOUT_COUNT");
			ensureConfigWithOptions(AppConfigAPI.CASHIER_CHANGE_COUNT, "NEVER",
					"Count of the cash by the cashier who gives up the drawer: NEVER, OPTIONAL (it may be skipped, which is kept) or MANDATORY. Only with CASHIER_CHANGE on. Not changed while a session is open.",
					false, ConfigType.SELECT, "NEVER,OPTIONAL,MANDATORY");
			ensureConfig(AppConfigAPI.FIXED_OPENING_AMOUNT, "",
					"Fixed opening amount of a session, proposed when the last final closing left nothing in the drawer. Only with CASHIER_CHANGE on. Empty: none. An amount above 0, 3 decimals at most.",
					false, ConfigType.NUMBER);
			// 3.9.0: the button "Ouvrir le tiroir" of the closing and the clôture (docs/modules/drawer-opening.md); a store only
			ensureConfig(AppConfigAPI.DRAWER_OPEN_BUTTON, "false",
					"If true, a button opens the cash drawer from the closing and the final closing of a session, by printing a small slip. Each opening is recorded in the event log first; on only where the event log is.",
					false, ConfigType.BOOLEAN);
			// 3.9.1: the pending tickets (docs/modules/pending-tickets.md), on by default: nothing changes; a store only
			ensureConfig(AppConfigAPI.PENDING_TICKETS_ENABLED, "true",
					"If false, the till puts no ticket on hold any more; the tickets already on hold can still be paid or cancelled. Not turned off with table management, whose open tables are pending tickets.",
					false, ConfigType.BOOLEAN);
			// 3.9.1: the rules of a prélèvement at the till (docs/modules/cash-sessions.md), nothing asked by default; a store only
			ensureConfig(AppConfigAPI.WITHDRAWAL_NOTE_REQUIRED, "false",
					"If true, a cash withdrawal (PRELEVEMENT) recorded at the till during a session needs a note. The withdrawal of the final closing is not concerned.",
					false, ConfigType.BOOLEAN);
			ensureConfigWithOptions(AppConfigAPI.WITHDRAWAL_AUTHORISATION_NUMBER, "NOT_ASKED",
					"Authorisation number of a cash withdrawal (PRELEVEMENT) recorded at the till: NOT_ASKED, OPTIONAL or MANDATORY. A trace only, checked nowhere. The withdrawal of the final closing is not concerned.",
					false, ConfigType.SELECT, AppConfigAPI.WITHDRAWAL_AUTHORISATION_OPTIONS);
			// 3.11.0: how the cash is counted (docs/modules/cash-count.md), a total by default: nothing changes; a store only
			ensureConfigWithOptions(AppConfigAPI.CASH_COUNT_INPUT, "TOTAL",
					"How the cash is counted at the closing, the change of cashier and the final closing: TOTAL (one amount typed) or NOTES_AND_COINS (the number of each note and coin of the store's list, at least one active).",
					false, ConfigType.SELECT, AppConfigAPI.CASH_COUNT_INPUT_OPTIONS);
			// 3.2.0, the differences, step A: off by default (an existing store keeps opening as before); a store only
			ensureConfig(AppConfigAPI.VERIFY_PREVIOUS_SESSION_BEFORE_OPENING, "false",
					"If true, a session does not open while the previous session of its drawer (the POS machine or the cashier, as CASH_DRAWER_OWNER) is closed and its final closing not yet done.",
					false, ConfigType.BOOLEAN);
			// 3.6.0, "Gestion" from a POS machine (docs/modules/pos-management-access.md); a store only
			ensureConfig(PosManagementSettings.FOR_CASHIERS, PosManagementSettings.FOR_CASHIERS_DEFAULT,
					PosManagementSettings.FOR_CASHIERS_DESCRIPTION, false, ConfigType.BOOLEAN);
			ensureConfig(PosManagementSettings.BADGE, PosManagementSettings.BADGE_DEFAULT,
					PosManagementSettings.BADGE_DESCRIPTION, false, ConfigType.BOOLEAN);
			ensureConfig(PosManagementSettings.IDLE_MINUTES, String.valueOf(PosManagementSettings.DEFAULT_IDLE_MINUTES),
					PosManagementSettings.IDLE_MINUTES_DESCRIPTION, false, ConfigType.NUMBER);
			// 3.4.0, event log step 8: the tab "Journal des événements" (shown where eventlog.enabled is on; a store only)
			ensureConfigWithOptions(com.digithink.zsretail.core.eventlog.service.EventLogSettings.STORE_FROM, "STEP",
					"Event log: STEP stores every event; NOTABLE stores only the Notables and the Alerts (the Steps are not written).",
					false, ConfigType.SELECT, "STEP,NOTABLE");
			ensureConfig(com.digithink.zsretail.core.eventlog.service.EventLogSettings.KEEP_STEP_MONTHS, "3",
					"Event log: months the Steps are kept (empty: forever). The last 30 days are never deleted.", false, ConfigType.NUMBER);
			ensureConfig(com.digithink.zsretail.core.eventlog.service.EventLogSettings.KEEP_NOTABLE_MONTHS, "24",
					"Event log: months the Notables are kept (empty: forever). The last 30 days are never deleted.", false, ConfigType.NUMBER);
			ensureConfig(com.digithink.zsretail.core.eventlog.service.EventLogSettings.KEEP_ALERT_MONTHS, "24",
					"Event log: months the Alerts are kept (empty: forever). The last 30 days are never deleted.", false, ConfigType.NUMBER);
			// 3.7.0, sellers (docs/modules/sellers.md): the mode, only where the module is on (nothing shown elsewhere)
			if (applicationModeService.isSellerEnabled()) {
				ensureConfigWithOptions(SellerSettings.MODE, SellerSettings.OPTIONAL, SellerSettings.MODE_DESCRIPTION, false,
						ConfigType.SELECT, SellerSettings.MODE_OPTIONS);
			}
			ensureConfig(com.digithink.zsretail.core.eventlog.service.EventLogSettings.AUTO_CLEANUP, "false",
					"Event log: if true, each night at 03:30 the events older than their duration are deleted.", false, ConfigType.BOOLEAN);
		}

		// Table management: the properties pos.table-management.* since 3.2.0 (AppConfigAPI), no General setup row (the
		// rows of before are deleted by PaymentMethodsUpgrade.TABLE_MANAGEMENT_SETTINGS and db/3.2.0/update.sql)

		// ── Returns ───────────────────────────────────────────────────────────
		ensureConfig("MAX_DAYS_FOR_RETURN", "10", "Maximum number of days allowed for product returns", false,
				ConfigType.NUMBER);
		ensureConfig("ENABLE_SIMPLE_RETURN", "true", "Enable simple return (cash refund without voucher)", false,
				ConfigType.BOOLEAN);
		ensureConfig("RETURN_VOUCHER_VALIDITY_DAYS", "30", "Number of days a return voucher remains valid", false,
				ConfigType.NUMBER);
		ensureConfig("BLOCK_RETURN_FOR_PROMOTION", "false",
				"Block returns for items sold via a promotion. When enabled: lines with discount source PROMOTION cannot be returned; tickets with a cart-level promotion are fully blocked.",
				false, ConfigType.BOOLEAN);
		if (!applicationModeService.isHeadOffice()) { // 3.7.0, exchange part 1a (docs/roadmap/exchange.md): a store only
			ensureConfig(ReturnSettings.VOUCHER, ReturnSettings.VOUCHER_DEFAULT, ReturnSettings.VOUCHER_DESCRIPTION, false,
					ConfigType.BOOLEAN);
			ensureConfig(ReturnSettings.EXCHANGE, ReturnSettings.EXCHANGE_DEFAULT, ReturnSettings.EXCHANGE_DESCRIPTION,
					false, ConfigType.BOOLEAN);
		}

		// ── Payment methods ───────────────────────────────────────────────────
		ensureConfig("AUTO_ADD_CASH_PAYMENT_ON_PAYMENT_PAGE", "true",
				"If true, automatically add empty \"Client Espèce\" payment method when opening payment page. If false, keep payment page empty with no selected payment method.",
				false, ConfigType.BOOLEAN);
		ensureConfig("ENABLE_CASH_DISCREPANCY_CHECK", "false",
				"Enable cash discrepancy check when closing session. If true, system validates closing amount matches expected real cash.",
				false, ConfigType.BOOLEAN);
		ensureConfig("ENABLE_PAYMENT_METHOD_CHANGE", "false",
				"Allow an admin to change a ticket's payment method (without changing amounts) from Ticket History, while the ticket's session is not yet synchronized with the ERP. Disabled by default.",
				false, ConfigType.BOOLEAN);
		ensureConfig("PLAFOND_ESPECE", "",
				"Plafond espèce (TND). Empty = no limit. When set (e.g. 1000), maximum cash amount allowed per sale in TND.",
				false, ConfigType.STRING);
		// 3.2.0: no PAYMENT_METHOD_<type>_TITLE_NUMBER_LENGTH any more: the length is the method's
		// (payment_method.title_number_length, copied and the four settings deleted by PaymentMethodsUpgrade)

		// ── Tax stamp (timbre fiscal) ─────────────────────────────────────────
		ensureConfig("ENABLE_TAX_STAMP", "false",
				"Enable tax stamp (timbre fiscal) per receipt. When true, adds configured amount (e.g. 100 millimes in Tunisia) as a line per sale.",
				false, ConfigType.BOOLEAN);
		ensureConfig("TAX_STAMP_VALUE_MILLIMES", "100",
				"Tax stamp amount in millimes (e.g. 100 = 0.100 TND per receipt).", false, ConfigType.NUMBER);
		if (applicationModeService.isHeadOffice()) { // step 7B: head office only, a store never sees it
			ensureConfig("SUPPLY_INVOICE_TAX_STAMP", "false",
					"Add the tax stamp (SUPPLY_INVOICE_TAX_STAMP_MILLIMES, VAT 0) as one line to each supply invoice to a store.",
					false, ConfigType.BOOLEAN);
			ensureConfig("SUPPLY_INVOICE_TAX_STAMP_MILLIMES", "1000",
					"Tax stamp of a supply invoice, in millimes (1000 = 1.000 TND); not the till ticket's stamp.", false,
					ConfigType.NUMBER);
		}
		ensureConfig("TAX_STAMP_ERP_ITEM_CODE", "",
				"ERP item code for the tax stamp line. Used when exporting ticket lines to ERP. Leave empty if not configured.",
				false, ConfigType.STRING);

		// ── Loyalty ───────────────────────────────────────────────────────────
		ensureConfig("LOYALTY_ENABLED", "false",
				"Enable the loyalty (fidélité) program. When true, cashiers can attach loyalty cards to sales and customers earn/redeem points. Configure rates in Loyalty Programs admin page.",
				false, ConfigType.BOOLEAN);
		// 3.5.0, ticket templates step 6: the two loyalty ticket rows (and the renderer switch) are no longer created:
		// the sale ticket's template decides (their values were carried at the upgrade); an old row stays in the table,
		// hidden by GeneralSetupService.RETIRED_CODES, until db/3.6.0/update.sql deleted it
		ensureConfig("TOMBOLA_ENABLED", "false",
				"When enabled, a small tombola slip (ticket number + barcode + customer name + phone) is automatically printed alongside the main receipt for tickets attached to a loyalty member.",
				false, ConfigType.BOOLEAN);

		// ── Stock ─────────────────────────────────────────────────────────────
		ensureConfig("ALLOW_NEGATIVE_STOCK", "true",
				"Allow stock to go negative during sales. Applies only without an ERP. When false, sale is blocked if stock is insufficient.",
				false, ConfigType.BOOLEAN);
		if (!applicationModeService.isHeadOffice()) { // 2.2.1: a store setting, a head office never sells
			ensureConfig(QuantityPolicy.SETTING, "false",
					"Allow decimal quantities (up to 3 decimals, e.g. 0.2 of an item sold by the litre) at the till. When false, a quantity must be a whole number.",
					false, ConfigType.BOOLEAN);
		}

		// ── ERP-only configs ──────────────────────────────────────────────────
		if (applicationModeService.hasErp()) {
			ensureConfigWithOptions("ERP_SYNC_TRACKING_LEVEL", "ALL",
					"ERP communication tracking level (ERRORS_ONLY | ERRORS_AND_WARNINGS | ALL)", false,
					ConfigType.SELECT, "ERRORS_ONLY,ERRORS_AND_WARNINGS,ALL");
			// 3.2.0, step 3b: no ERP_SKIP_CHEQUE_PAYMENTS any more: each method says whether it goes to the ERP
			// (payment_method.send_to_erp; PaymentMethodsUpgrade converted the setting and deleted it)
		}
	}

	/**
	 * Inserts a GeneralSetup entry if the code does not yet exist.
	 */
	private void ensureConfig(String code, String defaultValue, String description, boolean readOnly, ConfigType type) {
		ensureConfigWithOptions(code, defaultValue, description, readOnly, type, null);
	}

	/**
	 * Inserts a GeneralSetup entry if the code does not yet exist (SELECT variant
	 * with comma-separated options).
	 */
	private void ensureConfigWithOptions(String code, String defaultValue, String description, boolean readOnly,
			ConfigType type, String options) {
		if (generalSetupRepository.findByCode(code).isPresent()) {
			return;
		}
		GeneralSetup setup = new GeneralSetup();
		setup.setCode(code);
		setup.setValeur(defaultValue);
		setup.setDescription(description);
		setup.setReadOnly(readOnly);
		setup.setConfigType(type);
		setup.setConfigOptions(options);
		setup.setActive(true);
		setup.setCreatedBy("System");
		setup.setUpdatedBy("System");
		generalSetupRepository.save(setup);
	}

	/**
	 * Ensures the system Tax Stamp item exists (hidden in POS, used for timbre
	 * fiscal line). Run on every startup so new deployments get the item even if
	 * migration already ran.
	 */
	private void ensureTaxStampItem() {
		if (itemRepository.findByItemCode("TAX_STAMP").isPresent()) {
			return;
		}
		Item taxStamp = new Item();
		taxStamp.setItemCode("TAX_STAMP");
		taxStamp.setName("Timbre Fiscal");
		taxStamp.setDescription(
				"Tax stamp (timbre fiscal) added automatically per sale when ENABLE_TAX_STAMP is true.");
		taxStamp.setType(ItemType.SERVICE);
		taxStamp.setUnitPrice(0.0);
		taxStamp.setDefaultVAT(0);
		taxStamp.setShowInPos(false);
		taxStamp.setActive(true);
		taxStamp.setCreatedBy("System");
		taxStamp.setUpdatedBy("System");
		itemRepository.save(taxStamp);
	}

	private void ensureErpSyncCheckpointConfigs() {
		ErpSyncCheckpointService.getCheckpointDescriptions().forEach((code, description) -> {
			if (generalSetupRepository.findByCode(code).isPresent()) {
				return;
			}
			GeneralSetup checkpoint = new GeneralSetup();
			checkpoint.setCode(code);
			checkpoint.setValeur("");
			checkpoint.setDescription(description);
			checkpoint.setReadOnly(true);
			checkpoint.setConfigType(ConfigType.DATETIME);
			checkpoint.setActive(true);
			checkpoint.setCreatedBy("System");
			checkpoint.setUpdatedBy("System");
			generalSetupRepository.save(checkpoint);
		});
		// 3.7.0: the last reference of the items (a text, not a timestamp), created as the checkpoints, empty
		if (!generalSetupRepository.findByCode(ErpSyncCheckpointService.ITEMS_REFERENCE).isPresent()) {
			GeneralSetup reference = new GeneralSetup();
			reference.setCode(ErpSyncCheckpointService.ITEMS_REFERENCE);
			reference.setValeur("");
			reference.setDescription(ErpSyncCheckpointService.ITEMS_REFERENCE_DESCRIPTION);
			reference.setReadOnly(true);
			reference.setConfigType(ConfigType.STRING);
			reference.setActive(true);
			reference.setCreatedBy("System");
			reference.setUpdatedBy("System");
			generalSetupRepository.save(reference);
		}
	}

	private void initErpSyncJobs() {
		// 3.1.1: one job for the catalogue (was four: families, sub-families, items, barcodes), the cron of the items
		createErpJob("0 0 * * * *", ErpSyncJobType.IMPORT_CATALOGUE, ErpSyncJobTypesUpgrade.DESCRIPTION, false);
		createErpJob("0 20 2 * * *", ErpSyncJobType.IMPORT_LOCATIONS, "Daily import of locations", false);
		createErpJob("0 30 * * * *", ErpSyncJobType.IMPORT_CUSTOMERS, "Hourly import of customers", false);
		createErpJob("0 40 * * * *", ErpSyncJobType.IMPORT_SALES_PRICES_AND_DISCOUNTS,
				"Hourly import of sales prices and discounts", false);
		createErpJob("0 50 * * * *", ErpSyncJobType.SYNC_ERP_DELETIONS,
				"Sync deletions from ERP Log (Sales Price, Sales Discount)", false);
		// 3.14.0: no export starts by itself on a new database, whatever the connector (the returns and the sessions did, but for a
		// connector posting tickets whole): an administrator turns each one on. The tickets every hour too (they were planned once a year)
		createErpJob("0 0 * * * *", ErpSyncJobType.EXPORT_TICKETS, "Export tickets to ERP (runs every 1 hour)", false);
		createErpJob("0 0 * * * *", ErpSyncJobType.EXPORT_RETURNS, "Export returns to ERP (runs every 1 hour)", false);
		createErpJob("0 0 * * * *", ErpSyncJobType.EXPORT_SESSIONS, "Export sessions to ERP (runs every 1 hour)", false);
	}

	/**
	 * Seeds APP_VERSION and a single setup record on fresh install. On existing
	 * installs the row already exists — nothing is written. Detailed release notes
	 * are managed via db/X.Y.Z/update.sql on upgrades.
	 */
	private void ensureAppVersion() {
		if (appVersionRepository.count() > 0) {
			return;
		}
		appVersionRepository.save(new AppVersion(appVersion));
		appReleaseNoteRepository.save(new AppReleaseNote(appVersion, "SETUP", "Initial installation"));
	}

	private void createErpJob(String cron, ErpSyncJobType type, String description, boolean enabled) {
		if (erpSyncJobRepository.findByJobType(type).isPresent()) {
			return;
		}
		ErpSyncJob job = new ErpSyncJob();
		job.setJobType(type);
		job.setCronExpression(cron);
		job.setDescription(description);
		job.setEnabled(enabled);
		job.setCreatedBy("System");
		job.setUpdatedBy("System");
		erpSyncJobRepository.save(job);
	}
}
