package com.digithink.zsretail.connector.zen.mapper;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.digithink.zsretail.connector.zen.dto.ZenBarcodeRow;
import com.digithink.zsretail.connector.zen.dto.ZenCategoryRow;
import com.digithink.zsretail.connector.zen.dto.ZenClosing;
import com.digithink.zsretail.connector.zen.dto.ZenCustomerRow;
import com.digithink.zsretail.connector.zen.dto.ZenInvoiceLineRow;
import com.digithink.zsretail.connector.zen.dto.ZenInvoiceRow;
import com.digithink.zsretail.connector.zen.dto.ZenLocationRow;
import com.digithink.zsretail.connector.zen.dto.ZenSalesOrder;
import com.digithink.zsretail.connector.zen.dto.ZenSalesReturnOrder;
import com.digithink.zsretail.connector.zen.dto.ZenStoreStockLevelRow;
import com.digithink.zsretail.connector.zen.dto.ZenStockPointRow;
import com.digithink.zsretail.erp.api.ErpBarcodeRow;
import com.digithink.zsretail.erp.api.ErpCategories;
import com.digithink.zsretail.erp.api.ErpQuantities;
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
import com.digithink.zsretail.erp.api.dto.ErpSupplyInvoiceDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketDTO;
import com.digithink.zsretail.erp.api.dto.ErpTicketLineDTO;

/**
 * Item variants (ZEN), step 8: the rows of ZEN's API to the Erp*DTO classes, with the counts of each read. No Spring:
 * built with the default VAT.
 * <ul>
 * <li>Items (stockPoints, the rows of one location): one item of the ERP per item and variant, its code
 * {@link #itemCode} (itemNo~variantCode, itemNo alone without a variant). Name and description: itemDescription, never
 * the variant's. The 14 variant fields, blank as null, except the variant description: built here
 * ({@link #variantDescription}), NAV's variantDescription is not read (on ZEN's platform it is always the item
 * description). Brand: brandCode (blank: null, the head office keeps its own).
 * Family and sub-family by code. The price is unitPrice, before VAT (publicPrice is the price with VAT, never read as
 * the price); a null or zero price makes the item inactive (noted, as Happyness). itemBlocked, variantBlocked or
 * stockPointBlocked true makes it inactive, each noted (null: not blocked). VAT: vatPercent when the row gives it
 * (rounded to a whole number), else the default. A check only, the data untouched: publicPrice that is not
 * unitPrice × (1 + VAT / 100) at 3 decimals is noted, and the same for clearancePrice against clearancePriceExclVAT.
 * lastModifiedAt: lastModifiedDateTime, none for NAV's empty date 0001-01-01. The location's clearance (null: false)
 * and clearance price before VAT (clearancePriceExclVAT, never clearancePrice). Left out: a blank itemNo, a code
 * with ~ in itemNo or variantCode (it could not be read back), a row of another location, the same item and variant
 * twice (the first kept).</li>
 * <li>Categories (itemCategories), by indentation: 0 catégorie, 1 famille, 2 sous-famille, 3 section; the parent is
 * parentCategory. A famille keeps its catégorie when the parent is a catégorie of the read, else none (noted). A
 * sous-famille whose parent is not a famille of the read, and a section whose parent is not a sous-famille of the
 * read, are left out (the import would never save them, and the items would wait for them for ever). A blank code and
 * another indentation are left out. Display order: presentationOrder. As Happyness, each read counts every row of the
 * page, the rows of the other levels as left out by their indentation.</li>
 * <li>Barcodes (step 12a, ZEN's page barCodes): the item is {@link #itemCode} of itemNo and variantCode; the position
 * {@link #position} of lastModifiedDateTime. A blank barCode or itemNo, and a date not readable, are left out; the
 * position of every row read is kept. unitOfMeasureCode is not read: every row is kept whatever its unit.</li>
 * <li>Invoices (step 9, salesInvoices of ZEN's franchise API): see {@link #invoices}.</li>
 * </ul>
 */
public class ZenMapper {

	/** Between the item number and the variant code in an item code. */
	public static final String SEPARATOR = "~";

	/** Between the size and colour descriptions in a variant description. */
	public static final String VARIANT_PARTS = " / ";

	public static final String BLANK_ITEM_NO = "blank itemNo";
	public static final String SEPARATOR_IN_CODE = "~ in itemNo or variantCode";
	public static final String OTHER_LOCATION = "row of another location";
	public static final String SAME_ROW = "same item and variant twice";
	public static final String ZERO_PRICE = "null or zero unitPrice";
	public static final String ITEM_BLOCKED = "itemBlocked";
	public static final String VARIANT_BLOCKED = "variantBlocked";
	public static final String STOCK_POINT_BLOCKED = "stockPointBlocked";
	public static final String VAT_NOT_WHOLE = "vatPercent not a whole number (rounded)";
	public static final String PUBLIC_PRICE_INCONSISTENT = "publicPrice inconsistent with unitPrice × VAT";
	public static final String CLEARANCE_PRICE_INCONSISTENT = "clearancePrice inconsistent with clearancePriceExclVAT × VAT";
	public static final String NO_DATE = "no lastModifiedDateTime (0001-01-01)";
	public static final String BLANK_CODE = "blank code";
	public static final String FAMILY_WITHOUT_CATEGORY = "famille whose parent is not a catégorie";
	public static final String PARENT_NOT_FAMILY = "parent not a famille of the read";
	public static final String PARENT_NOT_SUB_FAMILY = "parent not a sous-famille of the read";
	public static final String BLANK_BARCODE = "blank barCode";
	public static final String BLANK_BARCODE_ITEM = "blank itemNo";
	public static final String UNREADABLE_DATE = "lastModifiedDateTime not readable";
	public static final String BLANK_NUMBER = "blank No";
	public static final String CANCELLED = "cancelled (cancelled true)";
	public static final String COMMENT_LINE = "line without type (comment)";
	public static final String ZERO_OTHER_LINE = "line of another type with amount 0";
	public static final String WITH_WARNINGS = "invoice with warnings";
	public static final String NO_LINE = "no line";
	public static final String CORRECTIVE = "corrective invoice (corrective true: it cancels a credit memo)";
	public static final String FOREIGN_CURRENCY = "invoice in a foreign currency";

	/** The lines and the header's amount may differ by this much (rounding of the ERP), as Happyness. */
	public static final BigDecimal TOTAL_TOLERANCE = new BigDecimal("0.005");
	static final String ITEM_TYPE = "Item";
	/** The blank option as some OData versions write it. */
	static final String BLANK_TYPE = "_x0020_";

	/**
	 * Step 12a: the position of a barcode row without a date: NAV's empty date 0001-01-01, a blank, a date before 1970
	 * or one not readable. Above 0, the cursor of nothing read yet (every row), so the cursor passes these rows too.
	 */
	public static final long EMPTY_DATE_POSITION = 1;

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	static final int CATEGORY = 0;
	static final int FAMILY = 1;
	static final int SUB_FAMILY = 2;
	static final int SECTION = 3;

	private final int defaultVat;

	public ZenMapper(int defaultVat) {
		this.defaultVat = defaultVat;
	}

	/** itemNo~variantCode, itemNo alone when the variant code is blank (both trimmed). */
	public static String itemCode(String itemNo, String variantCode) {
		String item = trimmed(itemNo);
		String variant = trimmed(variantCode);
		return variant.isEmpty() ? item : item + SEPARATOR + variant;
	}

	/**
	 * 3.7.0, ZEN own stores (step Z4): the reverse of {@link #itemCode}, an item code cut at its first ~ into { itemNo,
	 * variantCode } (both trimmed); a code without ~ (an item without a variant, the tax stamp's) is { code, null }, a
	 * blank variant after the ~ null too.
	 */
	public static String[] itemParts(String code) {
		String text = trimmed(code);
		int cut = text.indexOf(SEPARATOR);
		if (cut < 0) {
			return new String[] { text, null };
		}
		return new String[] { text.substring(0, cut).trim(), blankToNull(text.substring(cut + SEPARATOR.length())) };
	}

	/**
	 * The variant's description: the size and colour descriptions, trimmed, the blank ones left out, in that order, joined
	 * with {@link #VARIANT_PARTS}; "" when nothing is left. The choice, first or second, is never in it (3.13.0; 3.12.0 left
	 * out the first one only): no cashier and no customer sees it. It stays in choiceCode and choiceDescription.
	 * db/3.13.0/update.sql, section zen-choice, takes it out of the items saved before.
	 */
	public static String variantDescription(String size, String color) {
		StringBuilder text = new StringBuilder();
		for (String part : new String[] { size, color }) {
			String trimmed = trimmed(part);
			if (!trimmed.isEmpty()) {
				text.append(text.length() == 0 ? "" : VARIANT_PARTS).append(trimmed);
			}
		}
		return text.toString();
	}

	// ─── Items ──────────────────────────────────────────────────

	/** The rows of one location (locationCode null: any). */
	public ErpRead<ErpItemDTO> items(String locationCode, List<ZenStockPointRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpItemDTO> items = new ArrayList<>();
		Set<String> seen = new HashSet<>();
		String location = trimmed(locationCode);
		for (ZenStockPointRow row : rows) {
			String itemNo = trimmed(row.getItemNo());
			if (itemNo.isEmpty()) {
				count(leftOut, BLANK_ITEM_NO);
				continue;
			}
			if (itemNo.contains(SEPARATOR) || trimmed(row.getVariantCode()).contains(SEPARATOR)) {
				count(leftOut, SEPARATOR_IN_CODE);
				continue;
			}
			String rowLocation = trimmed(row.getLocationCode());
			if (!location.isEmpty() && !rowLocation.isEmpty() && !rowLocation.equalsIgnoreCase(location)) {
				count(leftOut, OTHER_LOCATION);
				continue;
			}
			String code = itemCode(itemNo, row.getVariantCode());
			if (!seen.add(code)) {
				count(leftOut, SAME_ROW);
				continue;
			}
			items.add(item(code, itemNo, row, notes));
		}
		return new ErpRead<>(items, rows.size(), leftOut, notes, null);
	}

	private ErpItemDTO item(String code, String itemNo, ZenStockPointRow row, Map<String, Integer> notes) {
		ErpItemDTO item = new ErpItemDTO();
		item.setExternalId(code);
		item.setCode(code);
		item.setName(trimmed(row.getItemDescription()));
		item.setDescription(trimmed(row.getItemDescription()));
		item.setFamilyExternalId(blankToNull(row.getFamilyCode()));
		item.setSubFamilyExternalId(blankToNull(row.getSubFamilyCode()));
		int vat = vat(row.getVatPercent(), notes);
		item.setDefaultVAT(vat);
		BigDecimal price = row.getUnitPrice();
		boolean active = true;
		if (price == null || price.signum() == 0) {
			// As Happyness: an item without a price is not sold; active again when the ERP gives it a price
			count(notes, ZERO_PRICE);
			item.setUnitPrice(BigDecimal.ZERO);
			active = false;
		} else {
			item.setUnitPrice(price);
		}
		// The engine makes the item active when one of its rows is: a row blocked only at its location keeps it elsewhere
		active &= !blocked(row.getItemBlocked(), ITEM_BLOCKED, notes);
		active &= !blocked(row.getVariantBlocked(), VARIANT_BLOCKED, notes);
		active &= !blocked(row.getStockPointBlocked(), STOCK_POINT_BLOCKED, notes);
		item.setActive(active);
		item.setLastModifiedAt(modifiedAt(row.getLastModifiedDateTime()));
		if (item.getLastModifiedAt() == null) {
			count(notes, NO_DATE);
		}
		item.setNavItemNo(itemNo);
		item.setVariantCode(blankToNull(row.getVariantCode()));
		item.setVariantDescription(variantDescription(row.getSizeDescription(), row.getColorDescription()));
		item.setSizeCode(blankToNull(row.getSizeCode()));
		item.setSizeDescription(blankToNull(row.getSizeDescription()));
		item.setSizeSortOrder(row.getSizeSortOrder());
		item.setColorCode(blankToNull(row.getColorCode()));
		item.setColorDescription(blankToNull(row.getColorDescription()));
		item.setChoiceCode(blankToNull(row.getChoiceCode()));
		item.setChoiceDescription(blankToNull(row.getChoiceDescription()));
		item.setSeasonCode(blankToNull(row.getSeasonCode()));
		item.setDivisionCode(blankToNull(row.getDivisionCode()));
		item.setCategoryCode(blankToNull(row.getCategoryCode()));
		item.setSectionCode(blankToNull(row.getSectionCode()));
		item.setBrand(blankToNull(row.getBrandCode()));
		item.setClearance(Boolean.TRUE.equals(row.getClearance()));
		item.setClearancePrice(row.getClearancePriceExclVAT());
		checkWithVat(price, row.getPublicPrice(), vat, PUBLIC_PRICE_INCONSISTENT, notes);
		checkWithVat(row.getClearancePriceExclVAT(), row.getClearancePrice(), vat, CLEARANCE_PRICE_INCONSISTENT, notes);
		return item;
	}

	/** True (noted) when the flag is true; null is not blocked. */
	private static boolean blocked(Boolean flag, String note, Map<String, Integer> notes) {
		if (Boolean.TRUE.equals(flag)) {
			count(notes, note);
			return true;
		}
		return false;
	}

	/**
	 * A check only: noted when both prices are above 0 and the price with VAT is not the one before VAT × (1 + vat / 100)
	 * at 3 decimals (HALF_UP).
	 */
	private static void checkWithVat(BigDecimal beforeVat, BigDecimal withVat, int vat, String note,
			Map<String, Integer> notes) {
		if (beforeVat == null || withVat == null || beforeVat.signum() == 0 || withVat.signum() == 0) {
			return;
		}
		BigDecimal computed = beforeVat.multiply(HUNDRED.add(BigDecimal.valueOf(vat))).divide(HUNDRED)
				.setScale(3, RoundingMode.HALF_UP);
		if (computed.compareTo(withVat) != 0) {
			count(notes, note);
		}
	}

	/** The row's vatPercent rounded to a whole number (noted when it was not one), else the default. */
	private int vat(BigDecimal vat, Map<String, Integer> notes) {
		if (vat == null) {
			return defaultVat;
		}
		BigDecimal whole = vat.setScale(0, RoundingMode.HALF_UP);
		if (whole.compareTo(vat) != 0) {
			count(notes, VAT_NOT_WHOLE);
		}
		return whole.intValue();
	}

	/** ISO with its offset; null when blank, not readable, or NAV's empty date (year 1). */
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

	// ─── Categories ─────────────────────────────────────────────

	/** The four levels from one read of the tree. */
	public ErpCategories categories(List<ZenCategoryRow> rows) {
		Map<String, Integer> levels = new HashMap<>();
		for (ZenCategoryRow row : rows) {
			Integer level = row.getIndentation();
			if (!trimmed(row.getCode()).isEmpty() && level != null && level >= CATEGORY && level <= SECTION) {
				levels.putIfAbsent(trimmed(row.getCode()), level);
			}
		}
		List<ErpItemCategoryDTO> categories = new ArrayList<>();
		List<ErpItemFamilyDTO> families = new ArrayList<>();
		List<ErpItemSubFamilyDTO> subFamilies = new ArrayList<>();
		List<ErpItemSectionDTO> sections = new ArrayList<>();
		List<Map<String, Integer>> leftOut = new ArrayList<>();
		List<Map<String, Integer>> notes = new ArrayList<>();
		for (int level = CATEGORY; level <= SECTION; level++) {
			leftOut.add(new LinkedHashMap<>());
			notes.add(new LinkedHashMap<>());
		}
		for (ZenCategoryRow row : rows) {
			String code = trimmed(row.getCode());
			Integer level = row.getIndentation();
			for (int read = CATEGORY; read <= SECTION; read++) {
				if (level == null || level != read) {
					count(leftOut.get(read), "indentation " + level);
				} else if (code.isEmpty()) {
					count(leftOut.get(read), BLANK_CODE);
				}
			}
			if (code.isEmpty() || level == null) {
				continue;
			}
			String parent = trimmed(row.getParentCategory());
			Integer parentLevel = levels.get(parent);
			switch (level) {
				case CATEGORY: {
					ErpItemCategoryDTO category = new ErpItemCategoryDTO();
					category.setExternalId(code);
					category.setCode(code);
					category.setName(trimmed(row.getDescription()));
					category.setDescription(trimmed(row.getDescription()));
					category.setDisplayOrder(row.getPresentationOrder());
					category.setActive(Boolean.TRUE);
					categories.add(category);
					break;
				}
				case FAMILY: {
					ErpItemFamilyDTO family = new ErpItemFamilyDTO();
					family.setExternalId(code);
					family.setCode(code);
					family.setName(trimmed(row.getDescription()));
					family.setDescription(trimmed(row.getDescription()));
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
					subFamily.setName(trimmed(row.getDescription()));
					subFamily.setDescription(trimmed(row.getDescription()));
					subFamily.setDisplayOrder(row.getPresentationOrder());
					subFamily.setActive(Boolean.TRUE);
					subFamily.setFamilyExternalId(parent);
					subFamilies.add(subFamily);
					break;
				}
				case SECTION: {
					if (parentLevel == null || parentLevel != SUB_FAMILY) {
						count(leftOut.get(SECTION), PARENT_NOT_SUB_FAMILY);
						break;
					}
					ErpItemSectionDTO section = new ErpItemSectionDTO();
					section.setExternalId(code);
					section.setCode(code);
					section.setName(trimmed(row.getDescription()));
					section.setDescription(trimmed(row.getDescription()));
					section.setDisplayOrder(row.getPresentationOrder());
					section.setActive(Boolean.TRUE);
					section.setSubFamilyExternalId(parent);
					sections.add(section);
					break;
				}
				default:
					break; // another indentation: counted above
			}
		}
		return new ErpCategories(new ErpRead<>(categories, rows.size(), leftOut.get(CATEGORY), notes.get(CATEGORY), null),
				new ErpRead<>(families, rows.size(), leftOut.get(FAMILY), notes.get(FAMILY), null),
				new ErpRead<>(subFamilies, rows.size(), leftOut.get(SUB_FAMILY), notes.get(SUB_FAMILY), null),
				new ErpRead<>(sections, rows.size(), leftOut.get(SECTION), notes.get(SECTION), null));
	}

	// ─── Barcodes ───────────────────────────────────────────────

	/**
	 * The rows of a barcode read, one by one, for the catalogue engine (its cursor, the highest position of the same
	 * barcode, the rows already at the head office): a blank barCode or itemNo, or a date not readable, left out; every
	 * other row kept with its {@link #position} and its item code built with the variant. The positions of every row
	 * read are kept.
	 */
	public ErpRead<ErpBarcodeRow> barcodeRows(List<ZenBarcodeRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		List<ErpBarcodeRow> kept = new ArrayList<>();
		List<Long> positions = new ArrayList<>();
		for (ZenBarcodeRow row : rows) {
			long position = position(row.getLastModifiedDateTime());
			positions.add(position);
			ErpItemBarcodeDTO dto = barcode(row, leftOut);
			if (dto != null) {
				kept.add(new ErpBarcodeRow(dto, position));
			}
		}
		return new ErpRead<>(kept, rows.size(), leftOut, positions);
	}

	/**
	 * One barcode row (the head office's rule, 3.7.0 shared with a ZEN own store): null, counted in leftOut, for a blank
	 * barCode or itemNo or a date not readable; else the barcode as its own external id, its item code with the variant.
	 */
	private static ErpItemBarcodeDTO barcode(ZenBarcodeRow row, Map<String, Integer> leftOut) {
		String barcode = trimmed(row.getBarCode());
		if (barcode.isEmpty()) {
			count(leftOut, BLANK_BARCODE);
		} else if (trimmed(row.getItemNo()).isEmpty()) {
			count(leftOut, BLANK_BARCODE_ITEM);
		} else if (!readableDate(row.getLastModifiedDateTime())) {
			count(leftOut, UNREADABLE_DATE);
		} else {
			ErpItemBarcodeDTO dto = new ErpItemBarcodeDTO();
			dto.setExternalId(barcode);
			dto.setBarcode(barcode);
			dto.setItemExternalId(itemCode(row.getItemNo(), row.getVariantCode()));
			return dto;
		}
		return null;
	}

	/**
	 * Step 12a: the position of a barcode row for the engine's cursor, its lastModifiedDateTime in epoch milliseconds
	 * (the instant rounded down to the millisecond: the rows of one millisecond share a position);
	 * {@link #EMPTY_DATE_POSITION} for NAV's empty date, a blank, a date before 1970 or one not readable.
	 */
	public static long position(String lastModifiedDateTime) {
		OffsetDateTime at = modifiedAt(lastModifiedDateTime);
		return at == null ? EMPTY_DATE_POSITION : Math.max(EMPTY_DATE_POSITION, at.toInstant().toEpochMilli());
	}

	/** Blank, NAV's empty date, or an ISO date with its offset. */
	private static boolean readableDate(String value) {
		String text = trimmed(value);
		return text.isEmpty() || text.startsWith("0001-01-01") || modifiedAt(text) != null;
	}

	// ─── 3.7.0, ZEN own stores (step Z2): the store's reads ──────

	public static final String SAME_CODE = "same code twice";
	public static final String OTHER_CUSTOMER = "another customer than the store's";
	/** Business Central's blank option of customers.blocked: not blocked. */
	public static final String NOT_BLOCKED = "_x0020_";

	/**
	 * The barcodes for a store's import (IMPORT_CATALOGUE): the rows of {@link #barcodeRows}, the same ones kept and left
	 * out for the same reasons, the item code built with the variant as the head office's; each with its
	 * lastModifiedDateTime (the job's checkpoint), none for NAV's empty date (noted).
	 */
	public ErpRead<ErpItemBarcodeDTO> barcodes(List<ZenBarcodeRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpItemBarcodeDTO> barcodes = new ArrayList<>();
		for (ZenBarcodeRow row : rows) {
			ErpItemBarcodeDTO barcode = barcode(row, leftOut);
			if (barcode == null) {
				continue;
			}
			OffsetDateTime modified = modifiedAt(row.getLastModifiedDateTime());
			if (modified == null) {
				count(notes, NO_DATE);
			}
			barcode.setLastModifiedAt(modified);
			barcodes.add(barcode);
		}
		return new ErpRead<>(barcodes, rows.size(), leftOut, notes, null);
	}

	/**
	 * The stores of the API to locations: a blank code or the same code twice (case ignored) left out. None is marked as
	 * the default: the admin picks the store's own on the Emplacements page, as for ParaFendri.
	 */
	public ErpRead<ErpLocationDTO> locations(List<ZenLocationRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		List<ErpLocationDTO> locations = new ArrayList<>();
		for (ZenLocationRow row : rows) {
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

	/**
	 * The store's customer: the one row of that number (case ignored); another number, the same number again or a blank
	 * one left out. Blocked unless its block is blank or {@link #NOT_BLOCKED}: then not active.
	 */
	public ErpRead<ErpCustomerDTO> customer(String customerNo, List<ZenCustomerRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpCustomerDTO> customers = new ArrayList<>();
		String wanted = trimmed(customerNo);
		for (ZenCustomerRow row : rows) {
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
			customer.setActive(!customerBlocked(row.getBlocked()));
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
	static boolean customerBlocked(String value) {
		String text = trimmed(value);
		return !text.isEmpty() && !NOT_BLOCKED.equals(text);
	}

	// ─── 3.7.0, ZEN own stores (step Z4): a ticket as a sales order ─

	/** Business Central's line numbers: 10000, 20000, ... (the step of its own pages). */
	public static final int LINE_NO_STEP = 10000;
	/** Decimals of a percentage sent (Business Central keeps 5 on Line Discount %). */
	static final int PERCENT_DECIMALS = 5;
	/**
	 * 3.13.1: the longest promotionNo and conventionNo sent, header and lines (Business Central's Code[20]; ours: 100 and
	 * 30). A longer code is left out, never cut (cut, it could be another promotion's), and never blocks the ticket.
	 */
	public static final int CODE_MAX = 20;
	/**
	 * The item code TicketExportService gives the tax stamp when the General Setup TAX_STAMP_ERP_ITEM_CODE is empty (the
	 * local item's code, unknown to Business Central).
	 */
	public static final String LOCAL_TAX_STAMP = "TAX_STAMP";
	public static final String NO_TAX_STAMP_ITEM = "no tax stamp line sent: the General Setup TAX_STAMP_ERP_ITEM_CODE is"
			+ " empty (set it to the stamp's item in BC); the ticket is sent, BC's amountIncludingVAT will be below"
			+ " ticketAmount by the stamp";

	/**
	 * One ticket to the body of POST salesOrders, its lines inside, as ParaFendri's (ParafendriMapper.salesOrder): the
	 * header's ticketNo, customerNo (the store's), locationCode (DEFAULT_LOCATION), orderDate and postingDate the ticket's
	 * date, ticketAmount its total TTC, the ticket-wide reduction as invoiceDiscountPercent (and discountPercent, the
	 * same %) of the goods' TTC (stamp left out), invoiceDiscountAmount never sent, fenceNo the cashier session, the
	 * invoice's name and fiscal registration only on a ticket prepared for an invoice. ZEN's differences:
	 * pricesIncludingVAT false, sent (the prices are before VAT); each line's item code cut into itemNo and variantCode
	 * ({@link #itemParts}; no ~: no variantCode). Each line: lineNo 10000 × its position, quantity, unitPrice before VAT
	 * as stored, lineDiscountPercent, promotionNo (else ""); the local stamp (no ERP item) left out, warned once.
	 * 3.13.1: the header's promotionNo and conventionNo, left out of the body without one; a code longer than
	 * {@link #CODE_MAX} is left out, header or line ("" on a line), warned once ({@link #sentCode}).
	 */
	public ZenSalesOrder salesOrder(ErpTicketDTO ticket, String customerNo, String locationCode, List<String> warnings) {
		ZenSalesOrder order = new ZenSalesOrder();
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
		order.setPricesIncludingVAT(Boolean.FALSE);
		if (Boolean.TRUE.equals(ticket.getPosInvoice())) {
			order.setBillToName(blankToNull(ticket.getInvoiceCustomerName()));
			order.setVatRegistrationNo(blankToNull(ticket.getFiscalRegistration()));
		}
		int position = 0;
		for (ErpTicketLineDTO line : ticket.getLines()) {
			if (LOCAL_TAX_STAMP.equals(trimmed(line.getItemExternalId()))) {
				if (warnings != null && !warnings.contains(NO_TAX_STAMP_ITEM)) {
					warnings.add(NO_TAX_STAMP_ITEM);
				}
				continue;
			}
			position++;
			String[] parts = itemParts(line.getItemExternalId());
			ZenSalesOrder.Line orderLine = new ZenSalesOrder.Line();
			orderLine.setLineNo(position * LINE_NO_STEP);
			orderLine.setItemNo(parts[0]);
			orderLine.setVariantCode(parts[1]);
			orderLine.setQuantity(line.getQuantity());
			orderLine.setUnitPrice(orZero(line.getUnitPrice()));
			orderLine.setLineDiscountPercent(percent(line.getDiscountPercentage()));
			orderLine.setPromotionNo(trimmed(sentCode("promotionNo", line.getPromotionCode(), warnings)));
			order.getSalesOrderLines().add(orderLine);
		}
		return order;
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

	static boolean isTaxStamp(ErpTicketLineDTO line) {
		return Boolean.TRUE.equals(line.getTaxStamp()) || LOCAL_TAX_STAMP.equals(trimmed(line.getItemExternalId()));
	}

	/** The reduction as a % of the base, at most 100, {@link #PERCENT_DECIMALS} decimals; 0 without one. */
	static BigDecimal reductionPercent(BigDecimal reduction, BigDecimal base) {
		if (reduction == null || base == null || reduction.signum() <= 0 || base.signum() <= 0) {
			return BigDecimal.ZERO;
		}
		BigDecimal pct = reduction.multiply(HUNDRED).divide(base, 10, RoundingMode.HALF_UP);
		return percent(pct.compareTo(HUNDRED) > 0 ? HUNDRED : pct);
	}

	private static BigDecimal percent(BigDecimal value) {
		if (value == null) {
			return BigDecimal.ZERO;
		}
		BigDecimal rounded = value.setScale(PERCENT_DECIMALS, RoundingMode.HALF_UP).stripTrailingZeros();
		return rounded.scale() < 0 ? rounded.setScale(0) : rounded;
	}

	private static BigDecimal orZero(BigDecimal value) {
		return value == null ? BigDecimal.ZERO : value;
	}

	// ─── 3.7.0, ZEN own stores (steps Z6 and Z7): a return, a closing ─

	/**
	 * Step Z6: one return to the body of POST salesReturnOrders, its lines inside, as ParaFendri's
	 * (ParafendriMapper.salesReturnOrder): ticketNo as given (the store's code, "-", the return number); originalTicketNo
	 * the number of the sale it returns (the ticketNo that sale was posted with); customerNo the store's customer and
	 * locationCode DEFAULT_LOCATION; orderDate and postingDate the return's date; fenceNo its cashier session;
	 * ticketAmount the return's total TTC (the amount refunded); invoiceDiscountPercent and discountPercent the
	 * reduction it carries, (1 − ticketAmount / the returned lines' TTC) × 100, so that Business Central's
	 * amountIncludingVAT is the amount refunded; invoiceDiscountAmount never sent. Each line: lineNo 10000 × its
	 * position, quantity, unitPrice before VAT as stored, lineDiscountPercent the original line's, promotionNo (else "").
	 * ZEN's differences: pricesIncludingVAT false, sent; each line's code cut into itemNo and variantCode ({@link
	 * #itemParts}; no ~: no variantCode); returnReasonCode not sent. A missing amount or percentage is 0.
	 * 3.13.1: the header's promotionNo and conventionNo, the original ticket's, left out of the body without one; a code longer than
	 * {@link #CODE_MAX} is left out, header or line ("" on a line), warned once ({@link #sentCode}).
	 */
	public ZenSalesReturnOrder salesReturnOrder(ErpReturnDTO ret, String ticketNo, String customerNo,
			String locationCode, List<String> warnings) {
		ZenSalesReturnOrder order = new ZenSalesReturnOrder();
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
		order.setPricesIncludingVAT(Boolean.FALSE);
		int position = 0;
		for (ErpReturnLineDTO line : ret.getLines()) {
			position++;
			String[] parts = itemParts(line.getItemExternalId());
			ZenSalesOrder.Line orderLine = new ZenSalesOrder.Line();
			orderLine.setLineNo(position * LINE_NO_STEP);
			orderLine.setItemNo(parts[0]);
			orderLine.setVariantCode(parts[1]);
			orderLine.setQuantity(line.getQuantity());
			orderLine.setUnitPrice(orZero(line.getUnitPrice()));
			orderLine.setLineDiscountPercent(percent(line.getDiscountPercentage()));
			orderLine.setPromotionNo(trimmed(sentCode("promotionNo", line.getPromotionCode(), warnings)));
			order.getSalesReturnOrderLines().add(orderLine);
		}
		return order;
	}

	/**
	 * Step Z7: one session to the body of POST posClosings, its payments inside, copied as is from ParaFendri's
	 * (ParafendriMapper.closing). The store gives the closing as it is sent (SessionExportService.wholeClosing: the
	 * totals, the cashed returns, the cashier and the responsible, one line per payment with its ticket, its paymentClass
	 * the payment method's code); here: locationCode and fenceNo (the session number), the dates as yyyy-MM-dd, the
	 * amounts as decimals, and every payment's customerNo the store's customer. Blank texts are left out.
	 */
	public ZenClosing closing(ErpSessionDTO session, String customerNo, String locationCode) {
		ZenClosing closing = new ZenClosing();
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
			ZenClosing.Payment line = new ZenClosing.Payment();
			line.setPaymentClass(trimmed(payment.getPaymentClass()));
			line.setCustomerNo(trimmed(customerNo));
			line.setAmount(payment.getAmount());
			line.setTitleNo(blankToNull(payment.getTitleNo()));
			line.setDueDate(payment.getDueDate() == null ? null : payment.getDueDate().toString());
			line.setDrawerName(blankToNull(payment.getDrawerName()));
			line.setTicketNo(blankToNull(payment.getTicketNo()));
			closing.getPayments().add(line);
		}
		return closing;
	}

	private static BigDecimal decimal(Double value) {
		return value == null ? null : BigDecimal.valueOf(value);
	}

	// ─── 3.7.0, ZEN own stores (step Z8): stock in all locations ─

	/** A storeStockLevels row of another item, or of another variant than the one asked. */
	public static final String OTHER_ITEM = "another itemNo or variantCode";
	/** A storeStockLevels row of a location already given (the first kept). */
	public static final String SAME_LOCATION = "same location twice";

	/**
	 * Step Z8: the storeStockLevels rows of one store item to its stock by location, in the ERP's order, as ParaFendri's
	 * (ParafendriMapper.storeStockLevels). The item code is cut by {@link #itemParts}: rows of another itemNo, or, when the
	 * code has a variant, of another variantCode (case ignored), are left out; a code without ~ keeps every row of its
	 * itemNo. Also left out: a blank locationCode, the same location twice (the first kept). The quantity as given (null
	 * stays null: unknown, never 0).
	 */
	public ErpRead<ErpLocationStockDTO> storeStockLevels(String itemCode, List<ZenStoreStockLevelRow> rows) {
		String[] parts = itemParts(itemCode);
		String wantedItem = trimmed(parts[0]);
		String wantedVariant = parts[1];
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Set<String> seen = new HashSet<>();
		List<ErpLocationStockDTO> stock = new ArrayList<>();
		for (ZenStoreStockLevelRow row : rows) {
			String code = trimmed(row.getLocationCode());
			if (code.isEmpty()) {
				count(leftOut, BLANK_CODE);
				continue;
			}
			String rowItem = trimmed(row.getItemNo());
			String rowVariant = trimmed(row.getVariantCode());
			if ((!rowItem.isEmpty() && !rowItem.equalsIgnoreCase(wantedItem))
					|| (wantedVariant != null && !rowVariant.isEmpty() && !rowVariant.equalsIgnoreCase(wantedVariant))) {
				count(leftOut, OTHER_ITEM);
				continue;
			}
			if (!seen.add(code.toUpperCase(Locale.ROOT))) {
				count(leftOut, SAME_LOCATION);
				continue;
			}
			stock.add(new ErpLocationStockDTO(code, row.getInventory(), modifiedAt(row.getLastModifiedDateTime())));
		}
		return new ErpRead<>(stock, rows.size(), leftOut, new LinkedHashMap<>(), null);
	}

	// ─── Invoices (step 9) ──────────────────────────────────────

	/**
	 * Step 9: ZEN's posted sales invoices (salesInvoices) to {@link ErpSupplyInvoiceDTO}, in the order read, as
	 * Happyness's (NavPosPagesMapper.invoices). A row without a number, and a cancelled one (cancelled true, once the page
	 * gives it: never handed, never saved), are left out. Customer: sellToCustomerNo. pricesIncludingVat stays null (ZEN's
	 * prices are before VAT; the page has no such field). Lines: lineType Item with an item number is ITEM, its item code
	 * {@link #itemCode} of number and variantCode (the code the catalogue writes); another type with an amount is OTHER
	 * (no item code: a G/L account, a resource, the rounding line); a line without type (a comment, _x0020_) and a line of
	 * another type at amount 0 are left out. Totals from the header: before VAT amount, with VAT amountIncludingVAT, the
	 * VAT their difference. Warnings: a corrective invoice (corrective true: it cancels a credit memo; read as any other,
	 * also noted), a currencyCode that is not blank (also noted), an item quantity with more than 3 decimals, lines whose
	 * lineAmount differs from the header's amount by more than {@link #TOTAL_TOLERANCE} (an invoice discount, a line
	 * left out), an Item line without item number, no line.
	 */
	public ErpRead<ErpSupplyInvoiceDTO> invoices(List<ZenInvoiceRow> rows) {
		Map<String, Integer> leftOut = new LinkedHashMap<>();
		Map<String, Integer> notes = new LinkedHashMap<>();
		List<ErpSupplyInvoiceDTO> invoices = new ArrayList<>();
		for (ZenInvoiceRow row : rows) {
			String number = row.getNumber();
			if (number.isEmpty()) {
				count(leftOut, BLANK_NUMBER);
				continue;
			}
			if (row.isCancelled()) {
				count(leftOut, CANCELLED);
				continue;
			}
			ErpSupplyInvoiceDTO invoice = new ErpSupplyInvoiceDTO();
			invoice.setNumber(number);
			invoice.setCustomerNo(blankToNull(row.text(ZenInvoiceRow.CUSTOMER_NO)));
			invoice.setCustomerName(blankToNull(row.text(ZenInvoiceRow.CUSTOMER_NAME)));
			invoice.setDocumentDate(invoiceDate(row.text(ZenInvoiceRow.DOCUMENT_DATE)));
			invoice.setPostingDate(invoiceDate(row.text(ZenInvoiceRow.POSTING_DATE)));
			invoice.setOrderNo(blankToNull(row.text(ZenInvoiceRow.ORDER_NO)));
			List<String> warnings = invoice.getWarnings();
			if (row.isCorrective()) {
				warnings.add(CORRECTIVE);
				count(notes, CORRECTIVE);
			}
			String currency = trimmed(row.text(ZenInvoiceRow.CURRENCY));
			if (!currency.isEmpty()) {
				warnings.add(FOREIGN_CURRENCY + " (currencyCode " + currency + ")");
				count(notes, FOREIGN_CURRENCY);
			}
			if (row.getLines().isEmpty()) {
				warnings.add(NO_LINE);
			}
			BigDecimal excl = row.decimal(ZenInvoiceRow.AMOUNT);
			BigDecimal incl = row.decimal(ZenInvoiceRow.AMOUNT_INCL_VAT);
			invoice.setTotalExclVat(excl);
			invoice.setTotalInclVat(incl);
			invoice.setTotalVat(excl == null || incl == null ? null : incl.subtract(excl));
			BigDecimal sum = BigDecimal.ZERO;
			for (ZenInvoiceLineRow source : row.getLines()) {
				String type = trimmed(source.getType());
				BigDecimal amount = source.getLineAmount() == null ? BigDecimal.ZERO : source.getLineAmount();
				if (type.isEmpty() || BLANK_TYPE.equals(type)) {
					count(leftOut, COMMENT_LINE);
					continue;
				}
				boolean item = ITEM_TYPE.equalsIgnoreCase(type);
				if (item && trimmed(source.getNo()).isEmpty()) {
					warnings.add("line " + source.getLineNo() + ": an Item line without an item number");
					item = false;
				}
				if (!item && amount.signum() == 0) {
					count(leftOut, ZERO_OTHER_LINE);
					continue;
				}
				ErpSupplyInvoiceDTO.Line line = new ErpSupplyInvoiceDTO.Line();
				line.setLineNo(source.getLineNo());
				line.setType(item ? ErpSupplyInvoiceDTO.LineType.ITEM : ErpSupplyInvoiceDTO.LineType.OTHER);
				line.setItemCode(item ? itemCode(source.getNo(), source.getVariantCode()) : null);
				line.setDescription(blankToNull(source.getDescription()));
				line.setQuantity(source.getQuantity());
				line.setUnitOfMeasure(blankToNull(source.getUnitOfMeasureCode()));
				line.setUnitPrice(source.getUnitPrice());
				line.setLineDiscountPercent(source.getLineDiscountPercent());
				line.setLineAmount(source.getLineAmount());
				// As Happyness (2.2.1): a decimal quantity is read as the ERP sends it; more than 3 decimals cannot be kept
				if (item && source.getQuantity() != null
						&& ErpQuantities.decimals(source.getQuantity()) > ErpQuantities.SCALE) {
					warnings.add("line " + source.getLineNo() + ": quantity " + source.getQuantity().toPlainString()
							+ " of item " + line.getItemCode() + " has more than " + ErpQuantities.SCALE + " decimals");
				}
				sum = sum.add(amount);
				invoice.getLines().add(line);
			}
			if (excl != null && sum.subtract(excl).abs().compareTo(TOTAL_TOLERANCE) > 0) {
				warnings.add("the lines add up to " + sum.toPlainString() + ", amount is " + excl.toPlainString());
			}
			if (!warnings.isEmpty()) {
				count(notes, WITH_WARNINGS);
			}
			invoices.add(invoice);
		}
		return new ErpRead<>(invoices, rows.size(), leftOut, notes, null);
	}

	/** yyyy-MM-dd; null when blank, not a date, or NAV's empty date 0001-01-01. */
	private static LocalDate invoiceDate(String value) {
		String text = trimmed(value);
		if (text.isEmpty() || text.startsWith("0001-01-01")) {
			return null;
		}
		try {
			return LocalDate.parse(text.length() > 10 ? text.substring(0, 10) : text);
		} catch (DateTimeParseException e) {
			return null;
		}
	}

	// ─── Helpers ────────────────────────────────────────────────

	private static String trimmed(String value) {
		return value == null ? "" : value.trim();
	}

	private static String blankToNull(String value) {
		String trimmed = trimmed(value);
		return trimmed.isEmpty() ? null : trimmed;
	}

	private static void count(Map<String, Integer> counts, String reason) {
		counts.merge(reason, 1, Integer::sum);
	}
}
