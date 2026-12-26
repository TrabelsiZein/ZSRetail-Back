package com.digithink.zsretail.core.controller;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import javax.persistence.EntityManager;
import javax.persistence.PersistenceContext;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.dto.AdjustCostRequestDTO;
import com.digithink.zsretail.core.dto.ItemStockMovementDTO;
import com.digithink.zsretail.core.dto.AdjustStockRequestDTO;
import com.digithink.zsretail.core.dto.ItemLookupFilterDTO;
import com.digithink.zsretail.core.dto.ItemLookupLineDTO;
import com.digithink.zsretail.core.dto.ItemNamesDTO;
import com.digithink.zsretail.core.dto.PosLevelDTO;
import com.digithink.zsretail.core.dto.PricingResult;
import com.digithink.zsretail.core.dto.QuickProductRequestDTO;
import com.digithink.zsretail.core.model.Customer;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.StockMovement;
import com.digithink.zsretail.core.model.ItemBarcode;
import com.digithink.zsretail.core.model.ItemComposition;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.model.enumeration.StockMovementType;
import com.digithink.zsretail.core.repository.CustomerRepository;
import com.digithink.zsretail.core.repository.ItemCostHistoryRepository;
import com.digithink.zsretail.core.repository.ItemImageRepository;
import com.digithink.zsretail.core.repository.StockMovementRepository;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.CatalogueCodeChangeException;
import com.digithink.zsretail.core.service.CatalogueCodeTooLongException;
import com.digithink.zsretail.core.service.CatalogueEditGuard;
import com.digithink.zsretail.core.service.CustomerService;
import com.digithink.zsretail.core.service.GeneralSetupService;
import com.digithink.zsretail.core.service.ItemBarcodeService;
import com.digithink.zsretail.core.service.ItemCompositionService;
import com.digithink.zsretail.core.service.ItemDeletionCheck;
import com.digithink.zsretail.core.service.ItemMainImages;
import com.digithink.zsretail.core.service.ItemService;
import com.digithink.zsretail.core.service.PosCatalogueService;
import com.digithink.zsretail.core.service.PricingService;
import com.digithink.zsretail.core.service.QuantityPolicy;
import com.digithink.zsretail.core.utils.Quantities;

import java.util.Optional;

import lombok.extern.log4j.Log4j2;

@RestController
@RequestMapping("item")
@Log4j2
public class ItemAPI extends _BaseController<Item, Long, ItemService> {

	@Autowired
	private PricingService pricingService;

	/** 3.4.0, event log step 9: the administrator's gestures (absent in the hand-built tests: nothing written). */
	@Autowired(required = false)
	private com.digithink.zsretail.core.eventlog.service.AdminEvents adminEvents;

	@Autowired
	private CustomerRepository customerRepository;

	@Autowired
	private CustomerService customerService;

	@Autowired
	private ApplicationModeService applicationModeService;

	@Autowired
	private ItemBarcodeService itemBarcodeService;

	@Autowired
	private ItemCompositionService itemCompositionService;

	@Autowired
	private GeneralSetupService generalSetupService;

	@Autowired
	private QuantityPolicy quantityPolicy;

	/** CMP: the user and the right of "Ajuster le CMP". */
	@Autowired
	private CurrentUserProvider currentUserProvider;

	/** 3.1.2, the item card: the item's last stock movements. */
	@Autowired
	private StockMovementRepository stockMovementRepository;

	@Autowired
	private PosCatalogueService posCatalogue;

	/** 3.1.2: the till tiles' images given by address (item_image, ItemMainImages.forTiles). */
	@Autowired
	private ItemImageRepository itemImageRepository;

	/** 3.1.2: a till item whose imageUrl the answer changes is detached first (the change is never saved). */
	@PersistenceContext
	private EntityManager entityManager;

	@Value("${pos.pricing.enable-sales-price-group:false}")
	private boolean priceGroupEnabled;

	/** Step 6: the rules of a store whose catalogue is the head office's; no bean on every other installation. */
	@Autowired(required = false)
	private ObjectProvider<CatalogueEditGuard> catalogueGuard;

	/** What else holds an item and refuses its deletion (RFID: its tags); none by default. */
	@Autowired(required = false)
	private ObjectProvider<ItemDeletionCheck> deletionChecks;

	/** The first refusal of the deletion checks (ItemDeletionCheck); null when none holds the item. */
	private String deletionRefusal(Long id) {
		if (deletionChecks == null) {
			return null;
		}
		return deletionChecks.orderedStream().map(check -> check.refusal(id)).filter(java.util.Objects::nonNull).findFirst()
				.orElse(null);
	}

	/** The step 6 guard, or null: then every request runs exactly as before. */
	private CatalogueEditGuard catalogueGuard() {
		return catalogueGuard == null ? null : catalogueGuard.getIfAvailable();
	}

	/** The first refusal (409) among the guard's answers; null when all are null. */
	private ResponseEntity<?> refused(String... messages) {
		for (String message : messages) {
			if (message != null) {
				return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(message));
			}
		}
		return null;
	}

	/**
	 * Create a product with default family/subfamily and one barcode. Refused with an ERP.
	 */
	@PostMapping("/quick-product")
	public ResponseEntity<?> createQuickProduct(@RequestBody QuickProductRequestDTO request) {
		if (applicationModeService.isCatalogueFromErp()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("Product creation is not available with an ERP: products are synchronized from the ERP."));
		}
		CatalogueEditGuard guard = catalogueGuard();
		if (guard != null) { // step 6: an own item, only with the purchase right, never a head office code
			ItemBarcode wanted = new ItemBarcode();
			wanted.setBarcode(request.getBarcode());
			ResponseEntity<?> refusal = refused(guard.create(), guard.itemCodeTaken(request.getItemCode()),
					guard.barcodeCreate(wanted));
			if (refusal != null) {
				return refusal;
			}
		}
		try {
			if (request.getName() == null || request.getName().trim().isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("Product name is required"));
			}
			if (request.getUnitPrice() == null || request.getUnitPrice() < 0) {
				return ResponseEntity.badRequest().body(createErrorResponse("Unit price is required and must be >= 0"));
			}
			Item item = service.createQuickProduct(
					request.getName(),
					request.getItemCode(),
					request.getUnitPrice());
			String barcodeValue = (request.getBarcode() != null && !request.getBarcode().trim().isEmpty())
					? request.getBarcode().trim()
					: item.getItemCode();
			ItemBarcode barcode = new ItemBarcode();
			barcode.setItem(item);
			barcode.setBarcode(barcodeValue);
			barcode.setIsPrimary(true);
			barcode.setActive(true);
			itemBarcodeService.save(barcode);
			Map<String, Object> response = new HashMap<>();
			response.put("item", item);
			response.put("barcode", barcodeValue);
			return ResponseEntity.status(HttpStatus.CREATED).body(response);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("ItemAPI::createQuickProduct:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Create item. Refused when the catalogue comes from an ERP.
	 */
	@Override
	@PostMapping
	public ResponseEntity<?> create(@RequestBody Item entity) {
		if (applicationModeService.isCatalogueFromErp()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("Item creation is not available with an ERP: items are synchronized from the ERP."));
		}
		CatalogueEditGuard guard = catalogueGuard();
		if (guard != null) { // step 6: an own item, only with the purchase right, never a head office code
			ResponseEntity<?> refusal = refused(guard.create(), guard.itemCodeTaken(entity.getItemCode()));
			if (refusal != null) {
				return refusal;
			}
		}
		try {
			log.info("ItemAPI::create");
			Item created = service.create(entity,
					currentUserProvider == null ? null : currentUserProvider.getCurrentUserName());
			return ResponseEntity.status(HttpStatus.CREATED).body(created);
		} catch (CatalogueCodeTooLongException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage())); // step 6, head office
		} catch (Exception e) {
			log.error("ItemAPI::create:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Update item. Refused when the catalogue comes from an ERP.
	 */
	@Override
	@PutMapping("/{id}")
	public ResponseEntity<?> update(@PathVariable Long id, @RequestBody Item entity) {
		if (applicationModeService.isCatalogueFromErp()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("Item update is not available with an ERP: items are synchronized from the ERP."));
		}
		try {
			log.info("ItemAPI::update::" + id);
			Optional<Item> existing = service.findById(id);
			if (!existing.isPresent()) {
				return ResponseEntity.notFound().build();
			}
			Item existingItem = existing.get();
			CatalogueEditGuard guard = catalogueGuard();
			if (guard != null && guard.itemWrite(id) != null) { // step 6: the price has its own endpoint
				return refused(guard.itemWrite(id));
			}
			entity.setId(existingItem.getId());
			// These fields are computed automatically after each validated purchase.
			// The frontend modal shows them as read-only and may omit them from the update payload,
			// so we must preserve existing values to avoid wiping them to null.
			entity.setLastDirectCost(existingItem.getLastDirectCost());
			entity.setLastDirectNetCost(existingItem.getLastDirectNetCost());
			// CMP: the cost price is the weighted average written by the entries (read-only on the form, like the stock):
			// an edit made while a reception writes it must not put back the value the page loaded. "Ajuster le CMP"
			// (POST /{id}/adjust-cost) is the only hand change after the creation.
			entity.setCostPrice(existingItem.getCostPrice());
			// The stock changes only through sales, returns, purchases, adjustments and BLs (the form shows it read-only):
			// an edit made while the stock moves must not write back the quantity the page loaded
			entity.setStockQuantity(existingItem.getStockQuantity());
			// Step 6: never read from JSON; null on every store whose catalogue is not the head office's
			entity.setOwnPrice(existingItem.getOwnPrice());
			entity.setHeadOfficePrice(existingItem.getHeadOfficePrice());
			// Item variants (ZEN), clearance: written by the copies down only
			entity.setClearance(existingItem.getClearance());
			entity.setPublicPrice(existingItem.getPublicPrice());
			// 3.1.2, bulk sale: written by PUT /{id}/bulk-flag only (never read from JSON)
			entity.setSoldInBulk(existingItem.getSoldInBulk());
			Double priceBefore = existingItem.getUnitPrice(); // 3.4.0: before the merge over the loaded row
			Item updated = service.save(entity);
			if (adminEvents != null) { // 3.4.0, event log step 9: a local item's price changed on its card
				adminEvents.itemPriceChanged(updated.getId(), com.digithink.zsretail.core.utils.Quantities.itemLabel(updated.getItemCode(), updated.getName()), priceBefore,
						updated.getUnitPrice());
			}
			return ResponseEntity.ok(updated);
		} catch (CatalogueCodeChangeException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage())); // step 6
		} catch (CatalogueCodeTooLongException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage())); // step 6, head office
		} catch (Exception e) {
			log.error("ItemAPI::update:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Delete item. Refused when the catalogue comes from an ERP; 409 when something holds it (ItemDeletionCheck: RFID tags).
	 */
	@Override
	@DeleteMapping("/{id}")
	public ResponseEntity<?> deleteById(@PathVariable Long id) {
		if (applicationModeService.isCatalogueFromErp()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("Item deletion is not available with an ERP: items are synchronized from the ERP."));
		}
		try {
			log.info("ItemAPI::deleteById::" + id);
			Optional<Item> existing = service.findById(id);
			if (!existing.isPresent()) {
				return ResponseEntity.notFound().build();
			}
			CatalogueEditGuard guard = catalogueGuard();
			if (guard != null && guard.itemWrite(id) != null) { // step 6
				return refused(guard.itemWrite(id));
			}
			String held = deletionRefusal(id); // RFID: an item with tags
			if (held != null) {
				return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(held));
			}
			// Kit components block deletion (FK); a kit's own recipe is deleted with it
			if (!itemCompositionService.getCompositionsByComponentItemId(id).isEmpty()) {
				return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(
						"Cet article est un composant d'un pack — retirez-le du pack avant de le supprimer."));
			}
			for (ItemComposition composition : itemCompositionService.getCompositionsByParentItemId(id)) {
				itemCompositionService.deleteById(composition.getId());
			}
			service.deleteById(id);
			return ResponseEntity.noContent().build();
		} catch (Exception e) {
			log.error("ItemAPI::deleteById:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Toggle the Pack (kit) flag on an item. Intentionally allowed in ALL modes
	 * (including ERP): the pack concept is POS-only — ERP sync never reads or
	 * writes the type field, so flipping it does not conflict with NAV data.
	 * Only the type field is changed; every other field keeps its current value.
	 */
	@PutMapping("/{id}/package-flag")
	public ResponseEntity<?> setPackageFlag(@PathVariable Long id, @RequestBody Map<String, Object> body) {
		try {
			log.info("ItemAPI::setPackageFlag::" + id);
			boolean isPackage = Boolean.TRUE.equals(body.get("isPackage"));
			Optional<Item> existing = service.findById(id);
			if (!existing.isPresent()) {
				return ResponseEntity.notFound().build();
			}
			CatalogueEditGuard guard = catalogueGuard();
			if (guard != null && guard.itemWrite(id) != null) { // step 6: the head office decides the pack
				return refused(guard.itemWrite(id));
			}
			Item item = existing.get();
			if (isPackage) {
				if (!itemCompositionService.getCompositionsByComponentItemId(id).isEmpty()) {
					return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(
							"Cet article est un composant d'un pack — il ne peut pas devenir un pack lui-même."));
				}
				item.setType(ItemType.PACKAGE);
			} else {
				item.setType(ItemType.PRODUCT);
			}
			Item updated = service.save(item);
			return ResponseEntity.ok(updated);
		} catch (Exception e) {
			log.error("ItemAPI::setPackageFlag:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.1.2, bulk sale: sets or clears "vendu en vrac" on an item, body {"soldInBulk": true}. Built as the pack flag,
	 * allowed in every mode (ERP included: no connector reads or writes the field), but a decision of the installation
	 * itself: on a store whose catalogue is the head office's, a head office item takes it too (no catalogue guard; the
	 * copies down never change it once the item is here). Saved through ItemService.save (on a head office: the change
	 * is recorded for its stores, which take it only for an item they do not have yet). Only this field changes; false
	 * is stored as null (null = false).
	 */
	@PutMapping("/{id}/bulk-flag")
	public ResponseEntity<?> setBulkFlag(@PathVariable Long id, @RequestBody Map<String, Object> body) {
		try {
			log.info("ItemAPI::setBulkFlag::" + id);
			boolean soldInBulk = Boolean.TRUE.equals(body.get("soldInBulk"));
			Optional<Item> existing = service.findById(id);
			if (!existing.isPresent()) {
				return ResponseEntity.notFound().build();
			}
			Item item = existing.get();
			item.setSoldInBulk(soldInBulk ? Boolean.TRUE : null);
			Item updated = service.save(item);
			return ResponseEntity.ok(updated);
		} catch (Exception e) {
			log.error("ItemAPI::setBulkFlag:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Lightweight paginated item search for purchase forms and lookups.
	 * Returns id, itemCode, name, unitPrice only (lightweight for dropdowns).
	 */
	@GetMapping("/search")
	public ResponseEntity<?> searchItems(
			@RequestParam(defaultValue = "") String q,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "10") int size) {
		try {
			PageRequest pageable = PageRequest.of(page, Math.min(size, 50), Sort.by("name").ascending());
			Page<Item> result = service.searchItemsForPurchase(
					q.trim().isEmpty() ? null : q.trim(), pageable);
			List<Map<String, Object>> items = result.getContent().stream().map(item -> {
				Map<String, Object> dto = new HashMap<>();
				dto.put("id", item.getId());
				dto.put("itemCode", item.getItemCode());
				dto.put("name", item.getName());
				dto.put("unitPrice", item.getUnitPrice() != null ? item.getUnitPrice() : 0.0);
				dto.put("type", item.getType() != null ? item.getType().name() : null);
				dto.put("lastDirectCost", item.getLastDirectCost());
				dto.put("lastDirectNetCost", item.getLastDirectNetCost());
				dto.put("defaultVAT", item.getDefaultVAT() != null ? item.getDefaultVAT() : 0);
				// Step 6: HEAD_OFFICE for a head office item, null for an own item (read by the purchase item picker)
				dto.put("origin", item.getOrigin() != null ? item.getOrigin().name() : null);
				// Promotions for variants, step 1b: the ERP item number of a variant (ZEN), null elsewhere
				dto.put("navItemNo", item.getNavItemNo());
				return dto;
			}).collect(Collectors.toList());
			Map<String, Object> response = new HashMap<>();
			response.put("content", items);
			response.put("totalElements", result.getTotalElements());
			response.put("totalPages", result.getTotalPages());
			response.put("number", result.getNumber());
			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("ItemAPI::searchItems:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Promotions for variants, step 4 (2026-10-23): GET /item/lookup?scope&q&page&size, the target lookup of the
	 * promotion form, read only: {content, totalElements, totalPages, number, size}. scope ITEM: NAV_ITEM lines (every
	 * variant of an ERP item number) and ROW lines (one item) in one list; FAMILY, SUBFAMILY, CATEGORY, SECTION: their
	 * rows (ItemLookupQuery). size at most 100. An unknown scope: 400. 3.10.0, scope ITEM: &category&family&subFamily
	 * &section&division, optional, codes: only the items that meet them all (ItemLookupFilterDTO).
	 */
	@GetMapping("/lookup")
	public ResponseEntity<?> lookup(@RequestParam(defaultValue = "ITEM") String scope,
			@RequestParam(defaultValue = "") String q, ItemLookupFilterDTO filter,
			@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size) {
		try {
			Page<ItemLookupLineDTO> lines = service.lookup(scope, q, filter, page, size);
			Map<String, Object> response = new HashMap<>();
			response.put("content", lines.getContent());
			response.put("totalElements", lines.getTotalElements());
			response.put("totalPages", lines.getTotalPages());
			response.put("number", lines.getNumber());
			response.put("size", lines.getSize());
			return ResponseEntity.ok(response);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("ItemAPI::lookup:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.12.0: POST /item/names {itemCodes, navItemNos}: {items: [{id, code, name}], navItems: [{navItemNo, name}]}. Read only (a
	 * POST because an offer may name hundreds of articles): a logged user, as GET /item/lookup; both applications.
	 */
	@PostMapping("/names")
	public ResponseEntity<?> names(@RequestBody ItemNamesDTO.Request request) {
		try {
			return ResponseEntity.ok(service.names(request.getItemCodes(), request.getNavItemNos()));
		} catch (Exception e) {
			log.error("ItemAPI::names:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 3.10.0 (ZEN): the division codes the items carry, in order, the choices of a promotion on divisions; an empty list
	 * where no item has one (nothing is then offered).
	 */
	@GetMapping("/divisions")
	public ResponseEntity<?> divisions() {
		return ResponseEntity.ok(service.divisionCodes());
	}

	@GetMapping("/by-family/{familyId}")
	public ResponseEntity<?> getByFamily(@PathVariable Long familyId) {
		try {
			return ResponseEntity.ok(service.findActiveByFamilyId(familyId));
		} catch (Exception e) {
			return ResponseEntity.badRequest().body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	@GetMapping("/by-sub-family/{subFamilyId}")
	public ResponseEntity<?> getBySubFamily(@PathVariable Long subFamilyId) {
		try {
			List<Item> items = service.findActiveBySubFamilyId(subFamilyId);
			tileImages(items);
			return ResponseEntity.ok(items);
		} catch (Exception e) {
			return ResponseEntity.badRequest().body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * 2.2.2: the items of a family without a sub-family, as the POS grid lists them (ItemSelection.vue: one extra tile
	 * after the sub-families, or the family opens directly on them when it has no sub-family tile).
	 */
	/**
	 * 3.1.0: the till's search over the whole catalogue: {families, subFamilies: those whose name matches and that lead
	 * to something to sell (PosCatalogueService.search), content: the items as the grid gets them (ItemService.searchPos),
	 * more: true when more than ItemService.POS_SEARCH_LIMIT items matched, exactId: the item of the whole barcode or code
	 * typed, else null}. Under 2 characters: nothing. 3.1.0 (ZEN), with catégories or sections only (GET /config
	 * itemCategories, itemSections): categories and sections (each only with its level), and every family, sub-family,
	 * catégorie and section found carries its path (PosLevelDTO); without both, the answer above, unchanged.
	 */
	@GetMapping("/pos/search")
	public ResponseEntity<?> searchForPos(@RequestParam(defaultValue = "") String q) {
		try {
			PosCatalogueService.Found found = posCatalogue.search(q);
			ItemService.PosSearch search = service.searchPos(q);
			List<Item> items = search.getItems();
			if (!isPosShowImages()) {
				found.getFamilies().forEach(f -> f.setImageFilename(null));
				found.getSubFamilies().forEach(sf -> sf.setImageFilename(null));
			}
			tileImages(items);
			Map<String, Object> response = new HashMap<>();
			response.put("families", hits(found, found.getFamilies()));
			response.put("subFamilies", hits(found, found.getSubFamilies()));
			if (found.getCategories() != null) {
				response.put("categories", hits(found, found.getCategories()));
			}
			if (found.getSections() != null) {
				response.put("sections", hits(found, found.getSections()));
			}
			response.put("content", items);
			response.put("more", search.isMore());
			response.put("exactId", search.getExactId());
			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("ItemAPI::searchForPos:error: " + getDetailedMessage(e), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/** The search's hits as they are, or each with its path when the answer carries paths (3.1.0, ZEN). */
	private static List<?> hits(PosCatalogueService.Found found, List<?> entries) {
		if (!found.hasPaths()) {
			return entries;
		}
		return entries.stream().map(entry -> new PosLevelDTO.Hit<>(entry, found.pathOf(entry)))
				.collect(Collectors.toList());
	}

	@GetMapping("/pos/without-sub-family/{familyId}")
	public ResponseEntity<?> getWithoutSubFamilyForPos(@PathVariable Long familyId) {
		return posItems(() -> service.findPosItemsWithoutSubFamily(familyId));
	}

	/** 3.1.0 (ZEN): the items of a section (ItemService.findPosItemsOfSection); [] without sections. */
	@GetMapping("/pos/by-section/{sectionId}")
	public ResponseEntity<?> getBySectionForPos(@PathVariable Long sectionId) {
		return posItems(() -> service.findPosItemsOfSection(sectionId));
	}

	/** 3.1.0 (ZEN): the items of a sub-family that none of its sections holds; [] without sections. */
	@GetMapping("/pos/without-section/{subFamilyId}")
	public ResponseEntity<?> getWithoutSectionForPos(@PathVariable Long subFamilyId) {
		return posItems(() -> service.findPosItemsWithoutSection(subFamilyId));
	}

	/**
	 * 3.1.0 (ZEN): the items without famille of a catégorie (code as a parameter: an ERP code may hold a '/'); [] without
	 * catégories.
	 */
	@GetMapping("/pos/without-family")
	public ResponseEntity<?> getWithoutFamilyForPos(@RequestParam(name = "category", defaultValue = "") String category) {
		return posItems(() -> service.findPosItemsWithoutFamily(category));
	}

	/** The till's items of one tile, their images as tileImages gives them; 400 with the message on an error. */
	private ResponseEntity<?> posItems(Supplier<List<Item>> items) {
		try {
			List<Item> list = items.get();
			tileImages(list);
			return ResponseEntity.ok(list);
		} catch (Exception e) {
			return ResponseEntity.badRequest().body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * The till tiles' images (3.1.2, ItemMainImages.forTiles): none when POS_SHOW_IMAGES is off; else Item.imageUrl, and
	 * for an item without one its main URL image of item_image (ZEN). Each item changed is detached first.
	 */
	private void tileImages(List<Item> items) {
		ItemMainImages.forTiles(items, isPosShowImages(), itemImageRepository, entityManager::detach);
	}

	private boolean isPosShowImages() {
		String val = generalSetupService.findValueByCode("POS_SHOW_IMAGES");
		return val == null || !"false".equalsIgnoreCase(val);
	}

	/**
	 * Get pricing configuration (for frontend optimization)
	 * Frontend can check this to decide whether to call calculate-price API
	 */
	@GetMapping("/pricing-config")
	public ResponseEntity<?> getPricingConfig() {
		Map<String, Object> config = new HashMap<>();
		config.put("priceGroupEnabled", priceGroupEnabled);
		return ResponseEntity.ok(config);
	}

	/**
	 * Calculate price for an item (for POS cart) Returns calculated price,
	 * discount, and source
	 */
	@GetMapping("/{itemId}/calculate-price")
	public ResponseEntity<?> calculateItemPrice(@PathVariable Long itemId,
			@RequestParam(name = "customerId", required = false) Long customerId,
			@RequestParam(name = "quantity", defaultValue = "1") Integer quantity) {
		try {
			log.info("ItemAPI::calculateItemPrice: itemId={}, customerId={}, quantity={}", itemId, customerId,
					quantity);

			Item item = service.findById(itemId)
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + itemId));

			// Early exit: If pricing is disabled (3.12.0: and no item has a discount of its own), return item price without fetching customer
			// This avoids unnecessary database calls when feature is disabled
			if (!pricingService.mayDiscount()) {
				Map<String, Object> response = new HashMap<>();
				response.put("itemId", itemId);
				response.put("unitPrice", item.getUnitPrice() != null ? item.getUnitPrice() : 0.0);
				response.put("priceIncludesVat", false);
				response.put("discountPercentage", null);
				response.put("source", "ITEM");
				return ResponseEntity.ok(response);
			}

			// Pricing is enabled - fetch customer for price calculation
			Customer customer = null;
			if (customerId != null) {
				customer = customerRepository.findById(customerId).orElse(null);
			}
			// If no customer provided, use default customer from GeneralSetup
			if (customer == null) {
				customer = customerService.getDefaultCustomer();
			}

			PricingResult pricingResult = pricingService.calculateItemPrice(item, customer, Quantities.of(quantity), null);

			Map<String, Object> response = new HashMap<>();
			response.put("itemId", itemId);
			response.put("unitPrice", pricingResult.getUnitPrice());
			response.put("priceIncludesVat", pricingResult.getPriceIncludesVat());
			response.put("discountPercentage", pricingResult.getDiscountPercentage());
			response.put("source", pricingResult.getSource());

			return ResponseEntity.ok(response);
		} catch (Exception e) {
			log.error("ItemAPI::calculateItemPrice:error: " + e.getMessage(), e);
			return ResponseEntity.status(500).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/**
	 * Adjust stock for an item (without an ERP only). Delta can be positive or negative.
	 * Body: { "delta": number, "reason": "COUNT" | "CORRECTION" | "DAMAGE" }.
	 */
	@PostMapping("/{id}/adjust-stock")
	public ResponseEntity<?> adjustStock(@PathVariable Long id, @RequestBody AdjustStockRequestDTO request) {
		if (applicationModeService.isSupplyFromErp()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("Stock adjustment is not available with an ERP."));
		}
		try {
			if (request.getDelta() == null) {
				return ResponseEntity.badRequest().body(createErrorResponse("delta is required"));
			}
			if (request.getDelta().signum() == 0) {
				return ResponseEntity.badRequest().body(createErrorResponse("delta must not be zero"));
			}
			String reason = request.getReason() != null ? request.getReason().trim().toUpperCase() : "CORRECTION";
			if (reason.isEmpty()) {
				reason = "CORRECTION";
			}
			if (!reason.matches("COUNT|CORRECTION|DAMAGE")) {
				reason = "CORRECTION";
			}
			Item item = service.findById(id)
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + id));
			// 3.1.0: a decimal delta (1.82 L) with the store setting ALLOW_DECIMAL_QUANTITY, at most 3 decimals; without
			// it refused by name, nothing written (whole only in 2.2.1 to 3.0; 0.5 was read as 0 until 2.2.0)
			BigDecimal delta = request.getDelta();
			if (!Quantities.isWhole(delta) && !quantityPolicy.decimalAllowed()) {
				return ResponseEntity.badRequest()
						.body(createErrorResponse(Quantities.notAllowedInStore(item.getItemCode(), item.getName(), delta)));
			}
			quantityPolicy.check(delta, Quantities.itemLabel(item.getItemCode(), item.getName()));
			service.adjustStock(id, Quantities.normalize(delta), reason); // step 7A: with its stock movement
			Item updated = service.findById(id).orElse(item);
			return ResponseEntity.ok(updated);
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("ItemAPI::adjustStock:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/** CMP: the right of "Ajuster le CMP" (the frontend's $can('write', 'admin-item-cost')), checked here too. */
	public static final String ADJUST_COST_PERMISSION = "write:admin-item-cost";

	/**
	 * CMP: "Ajuster le CMP", the weighted average cost set by hand. Body {"costPrice": 12.5, "reason": "..."}. 200 the
	 * item; 403 where this installation keeps no stock of its own (the ERP keeps it, or a head office with
	 * headoffice.stock.enabled=false) or without the right write:admin-item-cost; 400 for a missing or negative cost, a
	 * missing reason or an unknown item. Writes the cost (rounded to 3 decimals) and one COST_ADJUSTMENT movement.
	 */
	@PostMapping("/{id}/adjust-cost")
	public ResponseEntity<?> adjustCost(@PathVariable Long id, @RequestBody(required = false) AdjustCostRequestDTO request) {
		if (!applicationModeService.keepsOwnStock()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("The average cost is not kept here: this installation keeps no stock of its own."));
		}
		if (currentUserProvider == null || !currentUserProvider.currentUserHasPermission(ADJUST_COST_PERMISSION)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("Adjusting the average cost needs the right " + ADJUST_COST_PERMISSION + "."));
		}
		try {
			if (request == null || request.getCostPrice() == null || request.getCostPrice() < 0
					|| request.getCostPrice().isNaN() || request.getCostPrice().isInfinite()) {
				return ResponseEntity.badRequest().body(createErrorResponse("costPrice must be a number, 0 or more."));
			}
			String reason = request.getReason() == null ? "" : request.getReason().trim();
			if (reason.isEmpty()) {
				return ResponseEntity.badRequest().body(createErrorResponse("A reason is required."));
			}
			double cost = BigDecimal.valueOf(request.getCostPrice()).setScale(3, java.math.RoundingMode.HALF_UP)
					.doubleValue();
			service.adjustCost(id, cost, reason, currentUserProvider.getCurrentUserName());
			return service.findById(id).<ResponseEntity<?>>map(ResponseEntity::ok)
					.orElseGet(() -> ResponseEntity.notFound().build());
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (Exception e) {
			log.error("ItemAPI::adjustCost:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}

	/** 3.1.2: the right to see the line costs of a ticket (the same value as the store's SalesHeaderAPI.MARGINS_PERMISSION). */
	public static final String MARGINS_PERMISSION = "read:admin-margins";

	/** 3.1.2, the item card: movements read at most. */
	public static final int MOVEMENTS_MAX = 100;

	/**
	 * 3.1.2, the item card's Stock tab: GET /item/{id}/stock-movements?size (20 by default, at most 100), the item's last
	 * stock movements, newest first. The unit prices and the CMP adjustments (COST_ADJUSTMENT, its notes name the costs)
	 * only for a role with write:admin-item-cost or read:admin-margins; without one, those rows are left out and every
	 * unitPriceHt is null. An empty list for an item without movement (or unknown).
	 */
	@GetMapping("/{id}/stock-movements")
	public ResponseEntity<List<ItemStockMovementDTO>> stockMovements(@PathVariable Long id,
			@RequestParam(name = "size", defaultValue = "20") int size) {
		int read = Math.min(Math.max(size, 1), MOVEMENTS_MAX);
		return ResponseEntity.ok(movementsOf(stockMovementRepository.findByItem_IdOrderByIdDesc(id, PageRequest.of(0, read)),
				mayReadCosts(currentUserProvider)));
	}

	/** 3.1.2: the cost history of the card. */
	@Autowired
	private ItemCostHistoryRepository costHistoryRepository;

	/**
	 * 3.1.2, the item card's "Historique du coût": GET /item/{id}/cost-history?size (20 by default, at most 100), the
	 * item's changes of CMP, newest first (date, old and new cost, source, document, user, the entry's quantity and unit
	 * cost). 403 where this installation keeps no stock of its own, and without write:admin-item-cost or
	 * read:admin-margins. An empty list for an item without a change (or unknown).
	 */
	@GetMapping("/{id}/cost-history")
	public ResponseEntity<?> costHistory(@PathVariable Long id, @RequestParam(name = "size", defaultValue = "20") int size) {
		if (!applicationModeService.keepsOwnStock()) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN)
					.body(createErrorResponse("The average cost is not kept here: this installation keeps no stock of its own."));
		}
		if (!mayReadCosts(currentUserProvider)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).body(createErrorResponse(
					"The cost history needs the right " + ADJUST_COST_PERMISSION + " or " + MARGINS_PERMISSION + "."));
		}
		int read = Math.min(Math.max(size, 1), MOVEMENTS_MAX);
		return ResponseEntity.ok(costHistoryRepository.findByItemIdOrderByIdDesc(id, PageRequest.of(0, read)));
	}

	/** A role that may see costs: "Ajuster le CMP" or the ticket line costs. */
	static boolean mayReadCosts(CurrentUserProvider users) {
		return users != null && (users.currentUserHasPermission(ADJUST_COST_PERMISSION)
				|| users.currentUserHasPermission(MARGINS_PERMISSION));
	}

	/** The movements as the card shows them; without the cost right no price and no CMP adjustment. */
	static List<ItemStockMovementDTO> movementsOf(List<StockMovement> movements, boolean withCosts) {
		List<ItemStockMovementDTO> rows = new ArrayList<>();
		for (StockMovement movement : movements) {
			if (!withCosts && movement.getMovementType() == StockMovementType.COST_ADJUSTMENT) {
				continue;
			}
			ItemStockMovementDTO row = new ItemStockMovementDTO();
			row.setId(movement.getId());
			row.setDate(movement.getCreatedAt());
			row.setType(movement.getMovementType() == null ? null : movement.getMovementType().name());
			row.setDirection(movement.getDirection() == null ? null : movement.getDirection().name());
			row.setQuantity(movement.getQuantity());
			row.setUnitPriceHt(withCosts ? movement.getUnitPriceHt() : null);
			row.setReferenceType(movement.getReferenceType());
			row.setReferenceId(movement.getReferenceId());
			row.setNotes(movement.getNotes());
			row.setCreatedBy(movement.getCreatedBy());
			rows.add(row);
		}
		return rows;
	}

	/**
	 * Step 6 (task 6.5): the store's own selling price on a head office item, kept across the pulls. Body {"unitPrice":
	 * 12.5}. 200 the item; 409 without the right "may change its selling prices"; 400 for a local item or a bad price; 404
	 * for an unknown item, or on a store whose catalogue is not the head office's.
	 */
	@PutMapping("/{id}/own-price")
	public ResponseEntity<?> setOwnPrice(@PathVariable Long id, @RequestBody(required = false) Map<String, Object> body) {
		CatalogueEditGuard guard = catalogueGuard();
		if (guard == null) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(createErrorResponse(NOT_FROM_HEAD_OFFICE));
		}
		Object raw = body == null ? null : body.get("unitPrice");
		if (raw != null && !(raw instanceof Number)) {
			return ResponseEntity.badRequest().body(createErrorResponse("unitPrice must be a number."));
		}
		return ownPrice(() -> guard.setOwnPrice(id, raw == null ? null : ((Number) raw).doubleValue()));
	}

	/**
	 * Step 6: the head office price back on a head office item (allowed whatever the right). 200 the item; 400 for a
	 * local item; 404 as above.
	 */
	@DeleteMapping("/{id}/own-price")
	public ResponseEntity<?> giveBackPrice(@PathVariable Long id) {
		CatalogueEditGuard guard = catalogueGuard();
		if (guard == null) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(createErrorResponse(NOT_FROM_HEAD_OFFICE));
		}
		return ownPrice(() -> guard.giveBackPrice(id));
	}

	private static final String NOT_FROM_HEAD_OFFICE = "The items of this store are not decided by a head office.";

	private ResponseEntity<?> ownPrice(Supplier<Item> call) {
		try {
			return ResponseEntity.ok(call.get());
		} catch (NoSuchElementException e) {
			return ResponseEntity.status(HttpStatus.NOT_FOUND).body(createErrorResponse(e.getMessage()));
		} catch (IllegalArgumentException e) {
			return ResponseEntity.badRequest().body(createErrorResponse(e.getMessage()));
		} catch (IllegalStateException e) {
			return ResponseEntity.status(HttpStatus.CONFLICT).body(createErrorResponse(e.getMessage()));
		} catch (RuntimeException e) {
			log.error("ItemAPI::ownPrice:error: " + e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(createErrorResponse(getDetailedMessage(e)));
		}
	}
}
