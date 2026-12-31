package com.digithink.zsretail.connector.parafendri.mapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.digithink.zsretail.connector.parafendri.dto.ParafendriBarcodeRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriClosing;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriCustomerRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriItemCategoryRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriLocationRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriSalesReturnOrder;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriStoreStockLevelRow;
import com.digithink.zsretail.connector.parafendri.dto.ParafendriStockPointRow;
import com.digithink.zsretail.erp.api.ErpBarcodeRow;
import com.digithink.zsretail.erp.api.ErpCategories;
import com.digithink.zsretail.erp.api.ErpRead;
import com.digithink.zsretail.erp.api.dto.ErpClosingPaymentDTO;
import com.digithink.zsretail.erp.api.dto.ErpCustomerDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemBarcodeDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemCategoryDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSectionDTO;
import com.digithink.zsretail.erp.api.dto.ErpItemSubFamilyDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationDTO;
import com.digithink.zsretail.erp.api.dto.ErpLocationStockDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnDTO;
import com.digithink.zsretail.erp.api.dto.ErpReturnLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpSessionDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketPaymentDTO;

/**
 * ParaFendri, step 2: the rows of the API to the Erp*DTO classes. The tree itemCategories, as ZEN's (same API family):
 * by indentation, 0 catégorie, 1 famille, 2 sous-famille, 3 section, the parent parentCategory; code and external id
 * the code, name and description the description, display order presentationOrder, active.
 * <ul>
 * <li>A famille keeps its catégorie (categoryExternalId) when its parent is a catégorie of the read, else it is kept
 * without one and noted ({@link #FAMILY_WITHOUT_CATEGORY}): its sous-familles and items keep their place.</li>
 * <li>Left out, each with its reason: a sous-famille whose parent is not a famille of the read, a section whose parent
 * is not a sous-famille of the read (the import would never save them), a blank code (counted at its level), and a row
 * without a level 0 to 3 (counted with the sections, the deepest level).</li>
 * </ul>
 * Each level's read counts the rows of that level only: a row of another level is not "left out" of it. Step 3: the
 * items of stockPoints ({@link #items}). Step 4: the barcodes of barCodes ({@link #barcodes}).
 */
public class ParafendriMapper {

	/** 3.13.1: the codes of the B2C payment methods (erp.parafendri.b2c-payment-classes), as {@link #classKey}. */
	private final Set<String> b2cPaymentClasses;

	/** No B2C payment method. */
	public ParafendriMapper() {
		this(Collections.emptyList());
	}

	/** 3.13.1: with the codes of the B2C payment methods; blank ones are ignored. */
	public ParafendriMapper(Collection<String> b2cPaymentClasses) {
		this.b2cPaymentClasses = b2cPaymentClasses.stream().map(ParafendriMapper::classKey)
				.filter(code -> !code.isEmpty()).collect(Collectors.toSet());
	}

	/** A payment method's code as it is compared: trimmed, whatever its case (as SQL Server compares the codes). */
	private static String classKey(String code) {
		return trimmed(code).toUpperCase(Locale.ROOT);
	}

	public static final String BLANK_CODE = "blank code";
	public static final String FAMILY_WITHOUT_CATEGORY = "famille whose parent is not a catégorie";
	public static final String PARENT_NOT_FAMILY = "parent not a famille of the read";
	public static final String PARENT_NOT_SUB_FAMILY = "parent not a sous-famille of the read";
	public static final String NO_INDENTATION = "no indentation";

	static final int CATEGORY = 0;
	static final int FAMILY = 1;
	static final int SUB_FAMILY = 2;
	static final int SECTION = 3;

	/** e.g. "indentation 4 (deeper than a section)": a row outside the four levels. */
	public static String outsideLevels(int indentation) {
		return "indentation " + indentation + (indentation > SECTION ? " (deeper than a section)" : " (not a level)");
	}

	/** The four levels of the tree from one read of the page. */
	public ErpCategories categories(List<ParafendriItemCategoryRow> rows) {
		Map<String, Integer> levels = new HashMap<>();
		for (ParafendriItemCategoryRow row : rows) {
			Integer level = row.getIndentation();
			if (!trimmed(row.getCode()).isEmpty() && level != null && level >= CATEGORY && level <= SECTION) {
				levels.putIfAbsent(trimmed(row.getCode()), level);
			}
		}
		List<ErpItemCategoryDTO> categories = new ArrayList<>();
		List<ErpItemFamilyDTO> families = new ArrayList<>();
		List<ErpItemSubFamilyDTO> subFamilies = new ArrayList<>();
		List<ErpItemSectionDTO> sections = new ArrayList<>();
		int[] read = new int[SECTION + 1];
		List<Map<String, Integer>> leftOut = new ArrayList<>();
		List<Map<String, Integer>> notes = new ArrayList<>();
		for (int level = CATEGORY; level <= SECTION; level++) {
			leftOut.add(new LinkedHashMap<>());
			notes.add(new LinkedHashMap<>());
		}
		for (ParafendriItemCategoryRow row : rows) {
			Integer level = row.getIndentation();
			if (level == null || level < CATEGORY || level > SECTION) {
				read[SECTION]++;
				count(leftOut.get(SECTION), level == null ? NO_INDENTATION : outsideLevels(level));
				continue;
			}
			read[level]++;
			String code = trimmed(row.getCode());
			if (code.isEmpty()) {
				count(leftOut.get(level), BLANK_CODE);
				continue;
			}
			String parent = trimmed(row.getParentCategory());
			Integer parentLevel = levels.get(parent);
			String name = trimmed(row.getDescription());
			switch (level) {
				case CATEGORY: {
					ErpItemCategoryDTO category = new ErpItemCategoryDTO();
					category.setExternalId(code);
					category.setCode(code);
					category.setName(name);
					category.setDescription(name);
					category.setDisplayOrder(row.getPresentationOrder());
					category.setActive(Boolean.TRUE);
					categories.add(category);
					break;
				}
				case FAMILY: {
					ErpItemFamilyDTO family = new ErpItemFamilyDTO();
					family.setExternalId(code);
					family.setCode(code);
					family.setName(name);
					family.setDescription(name);
					family.setDisplayOrder(row.getPresentationOrder());
					family.setActive(Boolean.TRUE);
					if (parentLevel != null && parentLevel == CATEGORY) {
						family.setCategoryExternalId(parent);
					} else {
						count(notes.get(FAMILY), FAMILY_WITHOUT_CATEGORY);
					}
					families.add(family);
					break;
				}
				case SUB_FAMILY: {
					if (parentLevel == null || parentLevel != FAMILY) {
						count(leftOut.get(SUB_FAMILY), PARENT_NOT_FAMILY);
						break;
					}
					ErpItemSubFamilyDTO subFamily = new ErpItemSubFamilyDTO();
					subFamily.setExternalId(code);
					subFamily.setCode(code);
					subFamily.setName(name);
					subFamily.setDescription(name);
					subFamily.setDisplayOrder(row.getPresentationOrder());
					subFamily.setActive(Boolean.TRUE);
					subFamily.setFamilyExternalId(parent);
					subFamilies.add(subFamily);
					break;
				}
				default: {
					if (parentLevel == null || parentLevel != SUB_FAMILY) {
						count(leftOut.get(SECTION), PARENT_NOT_SUB_FAMILY);
						break;
					}
					ErpItemSectionDTO section = new ErpItemSectionDTO();
					section.setExternalId(code);
					section.setCode(code);
					section.setName(name);
					section.setDescription(name);
					section.setDisplayOrder(row.getPresentationOrder());
					section.setActive(Boolean.TRUE);
					section.setSubFamilyExternalId(parent);
					sections.add(section);
					break;
				}
			}
		}
		return new ErpCategories(
				new ErpRead<>(categories, read[CATEGORY], leftOut.get(CATEGORY), notes.get(CATEGORY), null),
				new ErpRead<>(families, read[FAMILY], leftOut.get(FAMILY), notes.get(FAMILY), null),
				new ErpRead<>(subFamilies, read[SUB_FAMILY], leftOut.get(SUB_FAMILY), notes.get(SUB_FAMILY), null),
				new ErpRead<>(sections, read[SECTION], leftOut.get(SECTION), notes.get(SECTION), null));
	}

	// ─── Items (step 3, stockPoints) ────────────────────────────

	public static final String BLANK_ITEM_NO = "blank itemNo";
	public static final String OTHER_LOCATION = "row of another location";
	public static final String SAME_ITEM = "same itemNo twice";
	public static final String NO_VAT = "no vatPercent";
	public static final String ZERO_PRICE = "null or zero unitPrice";
	public static final String VAT_NOT_WHOLE = "vatPercent not a whole number (rounded)";
	public static final String ITEM_BLOCKED = "itemBlocked";
	public static final String ITEM_SALES_BLOCKED = "itemSalesBlocked";
	public static final String STOCK_POINT_BLOCKED = "stockPointBlocked";
	public static final String NO_DATE = "no lastModifiedDateTime (0001-01-01)";
	public static final String CATEGORY_NOT_IN_TREE = "categoryCode not a catégorie of the tree";
	public static final String FAMILY_NOT_IN_TREE = "familyCode not a famille of the tree";
	public static final String SUB_FAMILY_NOT_IN_TREE = "subFamilyCode not a sous-famille of the tree";
	public static final String SECTION_NOT_IN_TREE = "sectionCode not a section of the tree";

	/**
	 * Step 3: the rows of one point de vente to items. Code and external id itemNo; name and description
	 * stockPointDescription, else itemDescription; unit baseUnitOfMeasure (blank: none); the price unitPrice as received
	 * (before VAT, never rounded: the till adds the VAT); the VAT vatPercent (a whole number; else rounded and noted);
	 * lastModifiedAt lastModifiedDateTime (0001-01-01: none, noted). Inactive, kept and noted under its reason: itemBlocked,
	 * itemSalesBlocked, stockPointBlocked, a null or zero unitPrice. The four links (categoryCode, familyCode,
	 * subFamilyCode, sectionCode): a blank code none; a code that is not a row the tree keeps at its level ({@link
	 * #categories}) none and noted, the item kept. Left out with their reason: a blank itemNo, a row of another location,
	 * no vatPercent, the same itemNo twice (the first kept). Not read: itemCategoryCode, customerNo.
	 */
	public ErpRead<ErpItemDTO> items(String locationCode, List<ParafendriStockPointRow> rows, ErpCategories tree) {
		Set<String> categories = codes(tree.getCategories().getRows(), ErpItemCategoryDTO::getCode);
		Set<String> families = codes(tree.getFamilies().getRows(), ErpItemFamilyDTO::getCode);
		Set<String> subFamilies = codes(tree.getSubFamilies().getRows(), ErpItemSubFamilyDTO::getCode);
		Set<String> sections = codes(tree.getSections().getRows(), ErpItemSectionDTO::getCode);
		String location = trimmed(locationCode);
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		List<ErpItemDTO> items = new ArrayList<>();
		for (ParafendriStockPointRow row : rows) {
			String itemNo = trimmed(row.getItemNo());
			if (itemNo.isEmpty()) {
				count(leftOut, BLANK_ITEM_NO);
				continue;
			}
			if (!trimmed(row.getLocationCode()).equalsIgnoreCase(location)) {
				count(leftOut, OTHER_LOCATION);
				continue;
			}
			if (row.getVatPercent() == null) {
				count(leftOut, NO_VAT);
				continue;
			}
			if (!seen.add(itemNo)) {
				count(leftOut, SAME_ITEM);
				continue;
			}
			ErpItemDTO item = new ErpItemDTO();
			item.setExternalId(itemNo);
			item.setCode(itemNo);
			String description = trimmed(row.getStockPointDescription());
			if (description.isEmpty()) {
				description = trimmed(row.getItemDescription());
			}
			item.setName(blankToNull(description));
			item.setDescription(blankToNull(description));
			item.setUnitOfMeasure(blankToNull(row.getBaseUnitOfMeasure()));
			BigDecimal vat = row.getVatPercent().setScale(0, RoundingMode.HALF_UP);
			if (vat.compareTo(row.getVatPercent()) != 0) {
				count(notes, VAT_NOT_WHOLE);
			}
			item.setDefaultVAT(vat.intValue());
			boolean active = true;
			BigDecimal price = row.getUnitPrice();
			if (price == null || price.signum() <= 0) {
				count(notes, ZERO_PRICE);
				price = price == null ? BigDecimal.ZERO : price;
				active = false;
			}
			item.setUnitPrice(price);
			if (Boolean.TRUE.equals(row.getItemBlocked())) {
				count(notes, ITEM_BLOCKED);
				active = false;
			}
			if (Boolean.TRUE.equals(row.getItemSalesBlocked())) {
				count(notes, ITEM_SALES_BLOCKED);
				active = false;
			}
			if (Boolean.TRUE.equals(row.getStockPointBlocked())) {
				count(notes, STOCK_POINT_BLOCKED);
				active = false;
			}
			item.setActive(active);
			item.setCategoryCode(link(row.getCategoryCode(), categories, notes, CATEGORY_NOT_IN_TREE));
			item.setFamilyExternalId(link(row.getFamilyCode(), families, notes, FAMILY_NOT_IN_TREE));
			item.setSubFamilyExternalId(link(row.getSubFamilyCode(), subFamilies, notes, SUB_FAMILY_NOT_IN_TREE));
			item.setSectionCode(link(row.getSectionCode(), sections, notes, SECTION_NOT_IN_TREE));
			OffsetDateTime modified = modifiedAt(row.getLastModifiedDateTime());
			if (modified == null) {
				count(notes, NO_DATE);
			}
			item.setLastModifiedAt(modified);
			items.add(item);
		}
		return new ErpRead<>(items, rows.size(), leftOut, notes, null);
	}

	// ─── Barcodes (step 4, barCodes) ────────────────────────────

	public static final String BLANK_BARCODE = "blank barCode";
	public static final String BLANK_BARCODE_ITEM = "blank itemNo";

	/**
	 * Step 4: the rows of barCodes to barcodes: the value barCode, the item itemNo (item.erp_external_id since step 3),
	 * the row's external id its id (the GUID: a barcode changed in Business Central replaces the old one; no id: the
	 * value, as the import does), lastModifiedAt lastModifiedDateTime (0001-01-01: none, noted). The primary flag is not
	 * set (as EMTOP's: the import leaves it). Left out with their reason: a blank barCode, a blank itemNo. A barcode of an
	 * item this store does not have is kept: the import leaves it out.
	 */
	public ErpRead<ErpItemBarcodeDTO> barcodes(List<ParafendriBarcodeRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpItemBarcodeDTO> barcodes = new ArrayList<>();
		for (ParafendriBarcodeRow row : rows) {
			ErpItemBarcodeDTO barcode = barcode(row, leftOut, notes);
			if (barcode != null) {
				barcodes.add(barcode);
			}
		}
		return new ErpRead<>(barcodes, rows.size(), leftOut, notes, null);
	}

	/**
	 * Head office catalogue: the same rows for the catalogue engine, each kept row with its position, and the position of
	 * every row read (left out ones included) for the engine's cursor ({@link #position}).
	 */
	public ErpRead<ErpBarcodeRow> barcodeRows(List<ParafendriBarcodeRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpBarcodeRow> kept = new ArrayList<>();
		List<Long> positions = new ArrayList<>();
		for (ParafendriBarcodeRow row : rows) {
			long position = position(row.getLastModifiedDateTime());
			positions.add(position);
			ErpItemBarcodeDTO barcode = barcode(row, leftOut, notes);
			if (barcode != null) {
				kept.add(new ErpBarcodeRow(barcode, position));
			}
		}
		return new ErpRead<>(kept, rows.size(), leftOut, positions);
	}

	/** One barcode row: null (counted in leftOut) without a value or an item; its external id the GUID id, else the value. */
	private static ErpItemBarcodeDTO barcode(ParafendriBarcodeRow row, Map<String, Integer> leftOut,
			Map<String, Integer> notes) {
		String value = trimmed(row.getBarCode());
		String itemNo = trimmed(row.getItemNo());
		if (value.isEmpty()) {
			count(leftOut, BLANK_BARCODE);
			return null;
		}
		if (itemNo.isEmpty()) {
			count(leftOut, BLANK_BARCODE_ITEM);
			return null;
		}
		ErpItemBarcodeDTO barcode = new ErpItemBarcodeDTO();
		String id = trimmed(row.getId());
		barcode.setExternalId(id.isEmpty() ? value : id);
		barcode.setBarcode(value);
		barcode.setItemExternalId(itemNo);
		OffsetDateTime modified = modifiedAt(row.getLastModifiedDateTime());
		if (modified == null) {
			count(notes, NO_DATE);
		}
		barcode.setLastModifiedAt(modified);
		return barcode;
	}

	/** The position of Business Central's empty date (0001-01-01), a blank or an unreadable date: before every real one. */
	public static final long EMPTY_DATE_POSITION = 1;

	/**
	 * The position of a barcode row for the engine's cursor (ZEN's contract, step 12a): its lastModifiedDateTime in epoch
	 * milliseconds (the rows of one millisecond share a position); {@link #EMPTY_DATE_POSITION} for the empty date, a
	 * blank, one before 1970 or one not readable.
	 */
	public static long position(String lastModifiedDateTime) {
		OffsetDateTime at = modifiedAt(lastModifiedDateTime);
		return at == null ? EMPTY_DATE_POSITION : Math.max(EMPTY_DATE_POSITION, at.toInstant().toEpochMilli());
	}

	// ─── Locations and the point de vente's customer ───────────

	public static final String SAME_CODE = "same code twice";
	public static final String BLANK_NUMBER = "blank number";
	public static final String OTHER_CUSTOMER = "another customer than the point de vente's";
	/** Business Central's blank option of blocked (not blocked), as the API writes it. */
	public static final String NOT_BLOCKED = "_x0020_";

	/**
	 * Every location of the company (the points de vente), code and name; a blank code, or a code read twice (its case
	 * ignored), left out. None is marked as the default: the admin picks it on the Emplacements page (DEFAULT_LOCATION).
	 */
	public ErpRead<ErpLocationDTO> locations(List<ParafendriLocationRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		List<ErpLocationDTO> locations = new ArrayList<>();
		for (ParafendriLocationRow row : rows) {
			String code = trimmed(row.getCode());
			if (code.isEmpty()) {
				count(leftOut, BLANK_CODE);
				continue;
			}
			if (!seen.add(code.toUpperCase(Locale.ROOT))) {
				count(leftOut, SAME_CODE);
				continue;
			}
			ErpLocationDTO location = new ErpLocationDTO();
			location.setExternalId(code);
			location.setCode(code);
			location.setName(trimmed(row.getName()));
			locations.add(location);
		}
		return new ErpRead<>(locations, rows.size(), leftOut, new LinkedHashMap<>(), null);
	}

	/** 3.6.0 (stock in all locations): a storeStockLevels row of another item than the one asked. */
	public static final String OTHER_ITEM = "another itemNo";

	/**
	 * 3.6.0 (stock in all locations): the storeStockLevels rows of one item to its stock by location, in the ERP's order.
	 * Left out with their reason: a blank locationCode, a row of another itemNo (case ignored), the same location twice
	 * (the first kept). The quantity as given (null stays null: unknown, never 0).
	 */
	public ErpRead<ErpLocationStockDTO> storeStockLevels(String itemNo, List<ParafendriStoreStockLevelRow> rows) {
		String wanted = trimmed(itemNo);
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		List<ErpLocationStockDTO> stock = new ArrayList<>();
		for (ParafendriStoreStockLevelRow row : rows) {
			String code = trimmed(row.getLocationCode());
			if (code.isEmpty()) {
				count(leftOut, BLANK_CODE);
				continue;
			}
			String rowItem = trimmed(row.getItemNo());
			if (!rowItem.isEmpty() && !rowItem.equalsIgnoreCase(wanted)) {
				count(leftOut, OTHER_ITEM);
				continue;
			}
			if (!seen.add(code.toUpperCase(Locale.ROOT))) {
				count(leftOut, SAME_CODE);
				continue;
			}
			stock.add(new ErpLocationStockDTO(code, row.getInventory(), modifiedAt(row.getLastModifiedDateTime())));
		}
		return new ErpRead<>(stock, rows.size(), leftOut, new LinkedHashMap<>(), null);
	}

	/**
	 * The point de vente's customer only (customerNo of its stockPoints rows): the first row of that number (its case
	 * ignored), code and ERP id its number, active unless blocked; any other row (another point de vente's account, when
	 * the page was read whole) left out, never imported.
	 */
	public ErpRead<ErpCustomerDTO> customer(String customerNo, List<ParafendriCustomerRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpCustomerDTO> customers = new ArrayList<>();
		String wanted = trimmed(customerNo);
		for (ParafendriCustomerRow row : rows) {
			String number = trimmed(row.getNumber());
			if (number.isEmpty()) {
				count(leftOut, BLANK_NUMBER);
				continue;
			}
			if (!number.equalsIgnoreCase(wanted) || !customers.isEmpty()) {
				count(leftOut, number.equalsIgnoreCase(wanted) ? SAME_CODE : OTHER_CUSTOMER);
				continue;
			}
			ErpCustomerDTO customer = new ErpCustomerDTO();
			customer.setExternalId(number);
			customer.setCode(number);
			customer.setName(trimmed(row.getName()));
			customer.setActive(!blocked(row.getBlocked()));
			OffsetDateTime modified = modifiedAt(row.getLastModifiedDateTime());
			if (modified == null) {
				count(notes, NO_DATE);
			}
			customer.setLastModifiedAt(modified);
			customers.add(customer);
		}
		return new ErpRead<>(customers, rows.size(), leftOut, notes, null);
	}

	/** Blocked unless blank or {@link #NOT_BLOCKED} (Ship, Invoice and All all block the till's sale). */
	static boolean blocked(String value) {
		String text = trimmed(value);
		return !text.isEmpty() && !NOT_BLOCKED.equals(text);
	}

	// ─── Tickets (step 6, salesOrders) ──────────────────────────

	/** Business Central's line numbers: 10000, 20000, ... (the step of its own pages). */
	public static final int LINE_NO_STEP = 10000;
	/** Decimals of a percentage sent (Business Central keeps 5 on Line Discount %; the amounts and prices as stored). */
	static final int PERCENT_DECIMALS = 5;

	/**
	 * 3.13.1: the longest promotionNo and conventionNo sent, header and lines (Business Central's Code[20]; ours: 100 and
	 * 30). A longer code is left out, never cut (cut, it could be another promotion's), and never blocks the ticket.
	 */
	public static final int CODE_MAX = 20;
	/** 3.13.1: the longest N° titre sent as partnerOrderNo, in a ticket's header and in a closing's payment. */
	public static final int PARTNER_ORDER_NO_MAX = 35;
	/**
	 * The item code TicketExportService gives the tax stamp when the General Setup TAX_STAMP_ERP_ITEM_CODE is empty (the
	 * local item's code, unknown to Business Central).
	 */
	public static final String LOCAL_TAX_STAMP = "TAX_STAMP";
	public static final String NO_TAX_STAMP_ITEM = "no tax stamp line sent: the General Setup TAX_STAMP_ERP_ITEM_CODE is"
			+ " empty (set it to the stamp's item in BC); the ticket is sent, BC's amountIncludingVAT will be below"
			+ " ticketAmount by the stamp";

	/**
	 * Step 6: one ticket to the body of POST salesOrders, its lines inside (all to confirm with Sayf, ParaFendri's BC
	 * contact). The header: ticketNo the ticket number; customerNo the point de vente's customer (customerNo of its
	 * stockPoints rows); locationCode DEFAULT_LOCATION; orderDate and postingDate the ticket's date; ticketAmount the
	 * ticket's total TTC, stamp included (SalesHeader.totalAmount, 3.6.0: the HT before, API v1.2 § 4.2 asks the TTC);
	 * amountIncludingVAT never sent, header or line (Business Central computes it: read-only, its own in the answer).
	 * 3.6.0, the ticket-wide reduction (discount, cart promotion, loyalty points: ErpTicketDTO.ticketDiscountAmount, TTC)
	 * goes as invoiceDiscountPercent, its % of the goods' TTC (the lines' TTC without the stamp's, which it never
	 * reduces; {@link #reductionPercent}), so that Business Central's amountIncludingVAT is our total: the reduction is
	 * spread over every VAT rate in proportion to the lines' TTC, so the same % holds on the HT; discountPercent the same
	 * % (information); invoiceDiscountAmount never sent (it would win over the %); 0 without a reduction. fenceNo the
	 * cashier session number, as EMTOP's Fence_No. Each line: lineNo 10000 × its position among the lines sent; itemNo the
	 * item's ERP code (the tax stamp's TAX_STAMP_ERP_ITEM_CODE, as for EMTOP; without it no stamp line, warned once:
	 * {@link #NO_TAX_STAMP_ITEM}); quantity (decimals kept); unitPrice before VAT as stored, never rounded;
	 * lineDiscountPercent (a free line: 100, its price kept, as EMTOP's); promotionNo the promotion's code, else "". A
	 * missing amount or percentage is 0. warnings (may be null) gets what the run should say once.
	 * 3.13.1: the header's promotionNo and conventionNo, left out of the body without one; a code longer than
	 * {@link #CODE_MAX} is left out, header or line ("" on a line), warned once ({@link #sentCode}). The two B2C fields:
	 * {@link #b2cFields}.
	 */
	public ParafendriSalesOrder salesOrder(ErpTicketDTO ticket, String customerNo, String locationCode,
			List<String> warnings) {
		ParafendriSalesOrder order = new ParafendriSalesOrder();
		order.setTicketNo(trimmed(ticket.getTicketNumber()));
		order.setCustomerNo(trimmed(customerNo));
		order.setLocationCode(trimmed(locationCode));
		String date = ticket.getSaleDate() == null ? null : ticket.getSaleDate().toLocalDate().toString();
		order.setOrderDate(date);
		order.setPostingDate(date);
		order.setTicketAmount(orZero(ticket.getTotalAmount()));
		BigDecimal goods = BigDecimal.ZERO;
		for (ErpTicketLineDTO line : ticket.getLines()) {
			if (!isTaxStamp(line)) {
				goods = goods.add(orZero(line.getTotalAmountIncludingVat()));
			}
		}
		BigDecimal reduction = reductionPercent(ticket.getTicketDiscountAmount(), goods);
		order.setInvoiceDiscountPercent(reduction);
		order.setDiscountPercent(reduction);
		order.setInvoiceDiscountAmount(null);
		order.setFenceNo(blankToNull(ticket.getCashierSessionId()));
		order.setPromotionNo(sentCode("promotionNo", ticket.getPromotionCode(), warnings));
		order.setConventionNo(sentCode("conventionNo", ticket.getConventionCode(), warnings));
		b2cFields(order, ticket, warnings);
		// 3.6.0, step 3 part 4a: a ticket prepared for an invoice carries its name and fiscal registration (the order
		// cannot be changed once in BC); else neither is sent
		if (Boolean.TRUE.equals(ticket.getPosInvoice())) {
			order.setBillToName(blankToNull(ticket.getInvoiceCustomerName()));
			order.setVatRegistrationNo(blankToNull(ticket.getFiscalRegistration()));
		}
		int position = 0;
		for (ErpTicketLineDTO line : ticket.getLines()) {
			if (LOCAL_TAX_STAMP.equals(trimmed(line.getItemExternalId()))) {
				// The stamp without its item in Business Central (General Setup TAX_STAMP_ERP_ITEM_CODE empty): no line
				if (warnings != null && !warnings.contains(NO_TAX_STAMP_ITEM)) {
					warnings.add(NO_TAX_STAMP_ITEM);
				}
				continue;
			}
			position++;
			ParafendriSalesOrder.Line orderLine = new ParafendriSalesOrder.Line();
			orderLine.setLineNo(position * LINE_NO_STEP);
			orderLine.setItemNo(trimmed(line.getItemExternalId()));
			orderLine.setQuantity(line.getQuantity());
			orderLine.setUnitPrice(orZero(line.getUnitPrice()));
			orderLine.setLineDiscountPercent(percent(line.getDiscountPercentage()));
			orderLine.setPromotionNo(trimmed(sentCode("promotionNo", line.getPromotionCode(), warnings)));
			order.getSalesOrderLines().add(orderLine);
		}
		return order;
	}

	/**
	 * 3.6.0: one return to the body of POST salesReturnOrders, its lines inside (API v1.1, § 4.4). The header: ticketNo
	 * as given (the connector's: the store's code, "-", the return number); originalTicketNo the number of the sale it returns (the ticketNo that sale was posted with);
	 * customerNo the point de vente's customer and locationCode DEFAULT_LOCATION, as for a ticket; orderDate and
	 * postingDate the return's date; fenceNo the cashier session of the return; ticketAmount the return's total TTC (the
	 * amount refunded: the lines' TTC after the sale's ticket-wide reduction), as stored; 3.6.0: invoiceDiscountPercent
	 * and discountPercent the reduction it carries, (1 − ticketAmount / the returned lines' TTC) × 100 (derived from the
	 * amounts: ReturnHeader.discountPercentage is null after a sale reduced by an amount only), so that Business
	 * Central's amountIncludingVAT is the amount refunded; invoiceDiscountAmount never sent. Each
	 * line: lineNo 10000 × its position; itemNo the item's ERP code; quantity (decimals kept); unitPrice before VAT as
	 * stored; lineDiscountPercent the original sales line's; promotionNo its promotion's code, else "" (as a ticket's).
	 * returnReasonCode not sent. A missing amount or percentage is 0.
	 * 3.13.1: the header's promotionNo and conventionNo, the original ticket's, left out of the body without one; a code longer than
	 * {@link #CODE_MAX} is left out, header or line ("" on a line), warned once ({@link #sentCode}).
	 */
	public ParafendriSalesReturnOrder salesReturnOrder(ErpReturnDTO ret, String ticketNo, String customerNo,
			String locationCode, List<String> warnings) {
		ParafendriSalesReturnOrder order = new ParafendriSalesReturnOrder();
		order.setTicketNo(trimmed(ticketNo));
		order.setOriginalTicketNo(blankToNull(ret.getOriginalSalesNumber()));
		order.setCustomerNo(trimmed(customerNo));
		order.setLocationCode(trimmed(locationCode));
		String date = ret.getReturnDate() == null ? null : ret.getReturnDate().toLocalDate().toString();
		order.setOrderDate(date);
		order.setPostingDate(date);
		BigDecimal refunded = orZero(ret.getTotalReturnAmount());
		order.setTicketAmount(refunded);
		BigDecimal lines = BigDecimal.ZERO;
		for (ErpReturnLineDTO line : ret.getLines()) {
			lines = lines.add(orZero(line.getLineTotalIncludingVat()));
		}
		BigDecimal reduction = reductionPercent(lines.subtract(refunded), lines);
		order.setInvoiceDiscountPercent(reduction);
		order.setDiscountPercent(reduction);
		order.setInvoiceDiscountAmount(null);
		order.setFenceNo(blankToNull(ret.getCashierSessionId()));
		order.setPromotionNo(sentCode("promotionNo", ret.getPromotionCode(), warnings));
		order.setConventionNo(sentCode("conventionNo", ret.getConventionCode(), warnings));
		int position = 0;
		for (ErpReturnLineDTO line : ret.getLines()) {
			position++;
			ParafendriSalesOrder.Line orderLine = new ParafendriSalesOrder.Line();
			orderLine.setLineNo(position * LINE_NO_STEP);
			orderLine.setItemNo(trimmed(line.getItemExternalId()));
			orderLine.setQuantity(line.getQuantity());
			orderLine.setUnitPrice(orZero(line.getUnitPrice()));
			orderLine.setLineDiscountPercent(percent(line.getDiscountPercentage()));
			orderLine.setPromotionNo(trimmed(sentCode("promotionNo", line.getPromotionCode(), warnings)));
			order.getSalesReturnOrderLines().add(orderLine);
		}
		return order;
	}

	/**
	 * 3.6.0: one session to the body of POST posClosings (API v1.2 § 5.2), its payments inside (§ 5.3). The store gives
	 * the closing as it is sent (SessionExportService.wholeClosing: the totals, the cashier and the responsible, one line
	 * per payment with its ticket); here: locationCode and fenceNo (the session number), the dates as yyyy-MM-dd, the
	 * amounts as decimals, and every payment's customerNo the point de vente's customer (the account the tickets are
	 * invoiced to). Blank texts are left out. 3.13.1: a payment whose class is one of erp.parafendri.b2c-payment-classes
	 * also has creditSale true and partnerOrderNo, its own N° titre ({@link #partnerOrderNo}); titleNo is sent as for any
	 * payment. warnings may be null.
	 */
	public ParafendriClosing closing(ErpSessionDTO session, String customerNo, String locationCode,
			List<String> warnings) {
		ParafendriClosing closing = new ParafendriClosing();
		closing.setLocationCode(trimmed(locationCode));
		closing.setFenceNo(trimmed(session.getSessionNumber()));
		closing.setPostingDate(session.getPostingDate() == null ? null : session.getPostingDate().toString());
		closing.setClosingAmount(decimal(session.getClosingAmount()));
		closing.setTicketCount(session.getTicketCount());
		closing.setReturnCount(session.getReturnCount());
		closing.setCashedReturnCount(session.getReturnCashedCount());
		closing.setCashedReturnAmount(decimal(session.getReturnCashedAmount()));
		closing.setCashierName(blankToNull(session.getCashierName()));
		closing.setCashierClosingAmount(decimal(session.getCashierClosingAmount()));
		closing.setResponsibleName(blankToNull(session.getResponsibleName()));
		closing.setResponsibleClosingAmount(decimal(session.getResponsibleClosingAmount()));
		for (ErpClosingPaymentDTO payment : session.getPayments()) {
			ParafendriClosing.Payment line = new ParafendriClosing.Payment();
			line.setPaymentClass(trimmed(payment.getPaymentClass()));
			line.setCustomerNo(trimmed(customerNo));
			line.setAmount(payment.getAmount());
			line.setTitleNo(blankToNull(payment.getTitleNo()));
			line.setDueDate(payment.getDueDate() == null ? null : payment.getDueDate().toString());
			line.setDrawerName(blankToNull(payment.getDrawerName()));
			line.setTicketNo(blankToNull(payment.getTicketNo()));
			if (isB2c(payment.getPaymentClass())) {
				line.setCreditSale(true);
				line.setPartnerOrderNo(partnerOrderNo(payment.getTitleNo(), payment.getPaymentClass(), payment.getTicketNo(),
						"closing", warnings));
			}
			closing.getPayments().add(line);
		}
		return closing;
	}

	private static BigDecimal decimal(Double value) {
		return value == null ? null : BigDecimal.valueOf(value);
	}

	/**
	 * 3.13.1: a promotion's or a convention's code as it is sent: null without one, and null, warned once, when it is longer
	 * than {@link #CODE_MAX}. warnings may be null.
	 */
	static String sentCode(String field, String value, List<String> warnings) {
		String code = blankToNull(value);
		if (code == null || code.length() <= CODE_MAX) {
			return code;
		}
		String warning = codeTooLong(field, code);
		if (warnings != null && !warnings.contains(warning)) {
			warnings.add(warning);
		}
		return null;
	}

	/** 3.13.1: the warning of a code left out, naming it. */
	public static String codeTooLong(String field, String code) {
		return field + " not sent: the code " + code + " has " + code.length() + " characters, Business Central takes "
				+ CODE_MAX + "; the tickets and returns are sent without it";
	}

	/**
	 * 3.13.1: a ticket with a payment whose method is one of erp.parafendri.b2c-payment-classes: creditSale true, and
	 * partnerOrderNo the N° titre of that payment ({@link #partnerOrderNo}). Several such payments: the first recorded,
	 * warned. No such payment, or the key empty: neither field, the body as before. warnings may be null.
	 */
	private void b2cFields(ParafendriSalesOrder order, ErpTicketDTO ticket, List<String> warnings) {
		List<ErpTicketPaymentDTO> payments = ticket.getPayments().stream()
				.filter(payment -> isB2c(payment.getPaymentMethodExternalId()))
				.collect(Collectors.toList());
		if (payments.isEmpty()) {
			return;
		}
		ErpTicketPaymentDTO first = payments.get(0);
		order.setCreditSale(true);
		if (payments.size() > 1) {
			warn(warnings, "ticket " + order.getTicketNo() + " has " + payments.size() + " B2C payments: "
					+ ParafendriSalesOrder.PARTNER_ORDER_NO + " is the N° titre of the first recorded ("
					+ trimmed(first.getPaymentMethodExternalId()) + ")");
		}
		order.setPartnerOrderNo(partnerOrderNo(first.getTitleNumber(), first.getPaymentMethodExternalId(),
				order.getTicketNo(), "ticket", warnings));
	}

	/** 3.13.1: the code of a payment method is one of erp.parafendri.b2c-payment-classes. */
	private boolean isB2c(String code) {
		return b2cPaymentClasses.contains(classKey(code));
	}

	/**
	 * 3.13.1: the N° titre of a B2C payment as it is sent, trimmed; null, warned, when it is missing or longer than
	 * {@link #PARTNER_ORDER_NO_MAX} (never cut): the document (ticket, closing) is sent without it.
	 */
	private static String partnerOrderNo(String titleNumber, String method, String ticketNo, String document,
			List<String> warnings) {
		String number = blankToNull(titleNumber);
		if (number != null && number.length() <= PARTNER_ORDER_NO_MAX) {
			return number;
		}
		warn(warnings, ParafendriSalesOrder.PARTNER_ORDER_NO + " not sent: the " + trimmed(method) + " payment of ticket "
				+ trimmed(ticketNo) + (number == null ? " has no N° titre"
						: " has a N° titre of " + number.length() + " characters (" + number + "), Business Central takes "
								+ PARTNER_ORDER_NO_MAX)
				+ "; the " + document + " is sent without it");
		return null;
	}

	private static void warn(List<String> warnings, String warning) {
		if (warnings != null) {
			warnings.add(warning);
		}
	}

	/** 3.6.0: the fiscal stamp's line, flagged by the export or still under the local item's code. */
	static boolean isTaxStamp(ErpTicketLineDTO line) {
		return Boolean.TRUE.equals(line.getTaxStamp()) || LOCAL_TAX_STAMP.equals(trimmed(line.getItemExternalId()));
	}

	/**
	 * 3.6.0: a reduction as a % of its base, reduction ÷ base × 100 at {@link #PERCENT_DECIMALS} decimals, at most 100;
	 * 0 when there is no reduction (none, zero or negative) or no base.
	 */
	static BigDecimal reductionPercent(BigDecimal reduction, BigDecimal base) {
		if (reduction == null || base == null || reduction.signum() <= 0 || base.signum() <= 0) {
			return BigDecimal.ZERO;
		}
		BigDecimal pct = reduction.multiply(HUNDRED).divide(base, 10, RoundingMode.HALF_UP);
		return percent(pct.compareTo(HUNDRED) > 0 ? HUNDRED : pct);
	}

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	private static BigDecimal orZero(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}

	/** A percentage at {@link #PERCENT_DECIMALS} decimals, trailing zeros dropped; none: 0. */
	private static BigDecimal percent(BigDecimal value) {
		if (value == null) {
			return BigDecimal.ZERO;
		}
		BigDecimal rounded = value.setScale(PERCENT_DECIMALS, RoundingMode.HALF_UP).stripTrailingZeros();
		return rounded.scale() < 0 ? rounded.setScale(0) : rounded;
	}

	/** A blank code: none; a code the tree does not keep at its level: none, noted; else the code. */
	private static String link(String value, Set<String> tree, Map<String, Integer> notes, String reason) {
		String code = trimmed(value);
		if (code.isEmpty()) {
			return null;
		}
		if (!tree.contains(code)) {
			count(notes, reason);
			return null;
		}
		return code;
	}

	/** lastModifiedDateTime, null when blank, Business Central's empty date (0001-01-01) or not readable. */
	public static OffsetDateTime modifiedAt(String value) {
		String text = trimmed(value);
		if (text.isEmpty() || text.startsWith("0001-01-01")) {
			return null;
		}
		try {
			return OffsetDateTime.parse(text);
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	private static <T> Set<String> codes(List<T> rows, Function<T, String> code) {
		Set<String> codes = new HashSet<>();
		for (T row : rows) {
			codes.add(code.apply(row));
		}
		return codes;
	}

	private static String blankToNull(String value) {
		String text = trimmed(value);
		return text.isEmpty() ? null : text;
	}

	private static String trimmed(String value) {
		return value == null ? "" : value.trim();
	}

	private static void count(Map<String, Integer> counts, String reason) {
		counts.merge(reason, 1, Integer::sum);
	}
}
