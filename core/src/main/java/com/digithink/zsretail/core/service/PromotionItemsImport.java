package com.digithink.zsretail.core.service;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Pattern;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.dto.ItemLookupLineDTO;
import com.digithink.zsretail.core.model.enumeration.ItemType;
import com.digithink.zsretail.core.repository.ItemBarcodeRepository;
import com.digithink.zsretail.core.repository.ItemRepository;

/**
 * 3.10.0 (ZEN): the items of a promotion's group read from an .xlsx file, for the promotion form (store and head
 * office). It only reads: the form adds the lines found to its group, the promotion is saved by the form as before.
 * <p>
 * The file as a convention's cards (ConventionCardExcel): the first sheet, the first row with content is the header, its
 * column found by name in French or English, the other columns ignored. Each value, in this order: an ERP item number
 * (the lookup's "all variants" line), an item code, a barcode (that one item). Only what the lookup offers: active items,
 * not packs. Refused whole: PROMOTION_IMPORT_EMPTY, _TOO_BIG (maxKb), _NOT_XLSX, _NO_HEADER (expected), _TOO_MANY_ROWS
 * (max); PROMOTION_OWNED_BY_HEAD_OFFICE (409). docs/modules/promotion.md, "Items from Excel".
 */
@Service
public class PromotionItemsImport {

	public static final int MAX_ROWS = 2000;
	public static final int MAX_BYTES = 2 * 1024 * 1024;

	/** The values sent per query (SQL Server takes 2,100 parameters at most). */
	private static final int CHUNK = 1000;
	private static final String HEADER_FR = "Numéro d'article";
	private static final String HEADER_EN = "Item number";
	/** The header names recognised, as ConventionCardExcel.normalised gives them. */
	private static final Set<String> NUMBER = new HashSet<>(Arrays.asList("numero d article", "numero article",
			"n d article", "n article", "no article", "numero", "article", "code article", "code", "code barres",
			"code a barres", "reference", "item number", "item no", "item", "item code", "barcode", "number"));
	/** "1,23E+15": a long number a spreadsheet saved as it showed it. */
	private static final Pattern SCIENTIFIC = Pattern.compile("\\d([.,]\\d+)?E\\+\\d+", Pattern.CASE_INSENSITIVE);

	private final ItemRepository items;
	private final ItemBarcodeRepository barcodes;
	private final ApplicationModeService mode;

	public PromotionItemsImport(ItemRepository items, ItemBarcodeRepository barcodes, ApplicationModeService mode) {
		this.items = items;
		this.barcodes = barcodes;
		this.mode = mode;
	}

	/** The empty file, its header in French or English, its column formatted as text. */
	public static byte[] template(boolean english) {
		return ConventionCardExcel.template(english ? "Items" : "Articles",
				Collections.singletonList(english ? HEADER_EN : HEADER_FR), new int[] { 26 });
	}

	/**
	 * The file's lines: {lines, accepted, items: [lookup lines, in the file's order], refused: [{row, number, reason,
	 * firstRow?}]}. Reasons: EMPTY (a line with content but no number), CHANGED_BY_EXCEL, DUPLICATE_IN_FILE (the same
	 * value, or another value of the same target, on the line firstRow), NOT_FOUND, NOT_AVAILABLE (inactive, or a pack).
	 */
	@Transactional(readOnly = true)
	public Map<String, Object> read(byte[] file) {
		if (mode.isPromotionsOwnedByHeadOffice()) {
			throw new ConventionException(409, "PROMOTION_OWNED_BY_HEAD_OFFICE",
					"Promotions are managed by the head office: on this store they can only be consulted.");
		}
		List<Line> lines = lines(file);
		Set<String> values = new LinkedHashSet<>();
		lines.stream().filter(l -> !l.number.isEmpty() && !l.tooLong).forEach(l -> values.add(l.number));

		Map<String, ItemLookupLineDTO> found = new HashMap<>();
		Set<String> unavailable = new HashSet<>();
		for (Object[] r : inChunks(values, items::findTargetableNavItems)) {
			found.put(key(r[0]), new ItemLookupLineDTO("NAV_ITEM", (Long) r[1], (String) r[0], (String) r[2], null,
					(String) r[0], ((Number) r[3]).intValue(), null));
		}
		rows(inChunks(left(values, found), items::findTargetRowsByCode), found, unavailable);
		rows(inChunks(left(values, found), barcodes::findTargetRowsByBarcode), found, unavailable);
		// an ERP item number whose variants are all inactive
		inChunks(left(values, found), items::findNavItemNames).forEach(r -> unavailable.add(key(r[0])));

		List<ItemLookupLineDTO> accepted = new ArrayList<>();
		List<Map<String, Object>> refused = new ArrayList<>();
		Map<String, Integer> firstRow = new HashMap<>(); // by value, and by target
		for (Line line : lines) {
			String key = key(line.number);
			ItemLookupLineDTO item = found.get(key);
			String target = item == null ? null : item.getKind() + ' ' + item.getId();
			Integer first = firstRow.getOrDefault(key, firstRow.get(target));
			if (line.number.isEmpty()) {
				refused.add(refusal(line, "EMPTY", null));
			} else if (line.tooLong) {
				refused.add(refusal(line, "CHANGED_BY_EXCEL", null));
			} else if (first != null) {
				refused.add(refusal(line, "DUPLICATE_IN_FILE", first));
			} else {
				firstRow.put(key, line.row);
				if (item != null) {
					firstRow.put(target, line.row);
					accepted.add(item);
				} else {
					refused.add(refusal(line, unavailable.contains(key) ? "NOT_AVAILABLE"
							: SCIENTIFIC.matcher(line.number).matches() ? "CHANGED_BY_EXCEL" : "NOT_FOUND", null));
				}
			}
		}
		Map<String, Object> answer = new LinkedHashMap<>();
		answer.put("lines", lines.size());
		answer.put("accepted", accepted.size());
		answer.put("items", accepted);
		answer.put("refused", refused);
		return answer;
	}

	// ─── The items ───────────────────────────────────────────────────

	/** Rows of findTargetRowsByCode / ByBarcode: kept as lookup lines, an inactive item or a pack noted only. */
	private static void rows(List<Object[]> rows, Map<String, ItemLookupLineDTO> found, Set<String> unavailable) {
		for (Object[] r : rows) {
			if (Boolean.FALSE.equals(r[6]) || r[7] == ItemType.PACKAGE) {
				unavailable.add(key(r[0]));
			} else {
				found.put(key(r[0]), new ItemLookupLineDTO("ROW", (Long) r[1], (String) r[2], (String) r[3],
						(String) r[4], (String) r[5], 1, null));
			}
		}
	}

	private static List<String> left(Set<String> values, Map<String, ItemLookupLineDTO> found) {
		List<String> left = new ArrayList<>();
		values.stream().filter(v -> !found.containsKey(key(v))).forEach(left::add);
		return left;
	}

	private static List<Object[]> inChunks(Collection<String> values, Function<List<String>, List<Object[]>> query) {
		List<String> all = new ArrayList<>(values);
		List<Object[]> rows = new ArrayList<>();
		for (int from = 0; from < all.size(); from += CHUNK) {
			rows.addAll(query.apply(all.subList(from, Math.min(from + CHUNK, all.size()))));
		}
		return rows;
	}

	/** A value as SQL Server compares it: any case. */
	private static String key(Object value) {
		return value.toString().trim().toLowerCase(Locale.ROOT);
	}

	private static Map<String, Object> refusal(Line line, String reason, Integer firstRow) {
		Map<String, Object> refusal = new LinkedHashMap<>();
		refusal.put("row", line.row);
		refusal.put("number", line.number);
		refusal.put("reason", reason);
		if (firstRow != null) {
			refusal.put("firstRow", firstRow);
		}
		return refusal;
	}

	// ─── The file ────────────────────────────────────────────────────

	private static final class Line {
		final int row; // as Excel shows it
		final String number;
		final boolean tooLong; // more than 15 digits in a number cell: Excel has already changed the last ones

		Line(int row, String number, boolean tooLong) {
			this.row = row;
			this.number = number;
			this.tooLong = tooLong;
		}
	}

	private static List<Line> lines(byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			throw ConventionException.refused("PROMOTION_IMPORT_EMPTY", "The file is empty.");
		}
		if (bytes.length > MAX_BYTES) {
			throw ConventionException.refused("PROMOTION_IMPORT_TOO_BIG", "The file is over " + MAX_BYTES / 1024 + " KB.",
					"maxKb", MAX_BYTES / 1024);
		}
		Workbook workbook;
		try {
			workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes));
		} catch (IOException | RuntimeException notXlsx) {
			throw ConventionException.refused("PROMOTION_IMPORT_NOT_XLSX", "The file is not an Excel .xlsx file.");
		}
		try (Workbook opened = workbook) {
			return lines(opened.getNumberOfSheets() == 0 ? null : opened.getSheetAt(0));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	private static List<Line> lines(Sheet sheet) {
		List<Line> lines = new ArrayList<>();
		int column = -1;
		for (int r = sheet == null ? 0 : sheet.getFirstRowNum(); sheet != null && r <= sheet.getLastRowNum(); r++) {
			Row row = sheet.getRow(r);
			if (row == null || ConventionCardExcel.empty(row)) {
				continue;
			}
			if (column < 0) {
				column = numberColumn(row);
				continue;
			}
			if (lines.size() >= MAX_ROWS) {
				throw ConventionException.refused("PROMOTION_IMPORT_TOO_MANY_ROWS", "The file has more than " + MAX_ROWS
						+ " lines: split it.", "max", MAX_ROWS);
			}
			Cell cell = row.getCell(column);
			lines.add(new Line(r + 1, ConventionCardExcel.cellText(cell), ConventionCardExcel.tooLongForExcel(cell)));
		}
		if (lines.isEmpty()) { // nothing at all, or the header only
			throw ConventionException.refused("PROMOTION_IMPORT_EMPTY", "The file has no item line.");
		}
		return lines;
	}

	private static int numberColumn(Row header) {
		for (Cell cell : header) {
			if (NUMBER.contains(ConventionCardExcel.normalised(ConventionCardExcel.cellText(cell)))) {
				return cell.getColumnIndex();
			}
		}
		throw ConventionException.refused("PROMOTION_IMPORT_NO_HEADER", "The first line of the file is not a header with a"
				+ " column \"" + HEADER_FR + "\" (or \"" + HEADER_EN + "\"): start from the template.", "expected", HEADER_FR);
	}
}
