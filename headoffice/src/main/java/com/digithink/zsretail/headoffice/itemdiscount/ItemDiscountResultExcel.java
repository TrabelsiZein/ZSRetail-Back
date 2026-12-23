package com.digithink.zsretail.headoffice.itemdiscount;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;

import com.digithink.zsretail.core.utils.ExcelSheets;
import com.digithink.zsretail.core.utils.ExportLabels.Lang;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountLineDTO.Status;
import com.digithink.zsretail.headoffice.itemdiscount.ItemDiscountPlan.Options;

/**
 * 3.12.0 (ZEN): the complete result of a preview of discounts per item as an Excel file, in the language asked: the dates, the
 * mode and the counts, then one row per line (one per variant too when a new price gave each its percentage).
 */
final class ItemDiscountResultExcel {

	private static final int[] WIDTHS = { 10, 22, 22, 34, 22, 14, 14, 14, 14, 14, 14, 14, 14, 14, 44, 60 };

	private ItemDiscountResultExcel() {
	}

	static void write(ItemDiscountPlan plan, Options options, String fileName, Lang lang, OutputStream out) throws IOException {
		try (ExcelSheets x = new ExcelSheets(lang)) {
			Sheet sheet = x.sheet(x.label("itemDiscount.sheet"), WIDTHS);
			int r = x.title(sheet, 0, x.label("itemDiscount.title"), 0, 0);
			r = x.pair(sheet, r, x.label("itemDiscount.file"), fileName);
			r = x.pair(sheet, r, x.label("common.from"), options.start);
			r = x.pair(sheet, r, x.label("common.to"), options.end == null ? x.label("itemDiscount.permanent") : options.end);
			r = x.pair(sheet, r, x.label("itemDiscount.mode"),
					x.label(options.replace ? "itemDiscount.mode.REPLACE" : "itemDiscount.mode.ADD"));
			for (Status status : Status.values()) {
				r = x.pair(sheet, r, x.label("itemDiscount.status." + status), String.valueOf(plan.count(status)));
			}
			r = options.replace ? x.pair(sheet, r, x.label("itemDiscount.notInFile"), String.valueOf(plan.notInFile())) : r;
			r = x.header(sheet, r + 1, Stream.of("row", "reference", "code", "name", "variant", "variants", "priceMin", "priceMax",
					"oldMin", "oldMax", "newMin", "newMax", "finalMin", "finalMax", "status", "reason", "warnings")
					.map(c -> x.label("itemDiscount." + c)).collect(Collectors.toList()));
			for (ItemDiscountLineDTO line : plan.lines()) {
				line(x, sheet.createRow(r++), line);
				for (ItemDiscountLineDTO.VariantLine v : line.getByVariant() == null || line.getStatus() == Status.REFUSED
						? new ArrayList<ItemDiscountLineDTO.VariantLine>() : line.getByVariant()) {
					Row row = sheet.createRow(r++);
					x.text(row, 2, v.getCode(), x.textCell);
					x.text(row, 4, v.getVariant(), null);
					x.money(row, 6, v.getCurrentPrice(), x.amount);
					number(x, row, 10, v.getPercentage());
					x.money(row, 12, v.getFinalPrice(), x.amount);
				}
			}
			x.write(out);
		}
	}

	private static void line(ExcelSheets x, Row row, ItemDiscountLineDTO line) {
		if (line.getRow() != null) {
			x.count(row, 0, line.getRow(), null);
		}
		x.text(row, 1, line.getReference(), x.textCell);
		x.text(row, 2, line.getCode(), x.textCell);
		x.text(row, 3, line.getName(), null);
		x.text(row, 4, line.getVariant(), null);
		if (line.getVariants() != null) {
			x.count(row, 5, line.getVariants(), null);
		}
		x.money(row, 6, line.getCurrentPriceMin(), x.amount);
		x.money(row, 7, other(line.getCurrentPriceMin(), line.getCurrentPriceMax()), x.amount);
		number(x, row, 8, line.getOldPercentageMin());
		number(x, row, 9, other(line.getOldPercentageMin(), line.getOldPercentageMax()));
		number(x, row, 10, line.getNewPercentageMin());
		number(x, row, 11, other(line.getNewPercentageMin(), line.getNewPercentageMax()));
		x.money(row, 12, line.getFinalPriceMin(), x.amount);
		x.money(row, 13, other(line.getFinalPriceMin(), line.getFinalPriceMax()), x.amount);
		x.text(row, 14, x.label("itemDiscount.status." + line.getStatus()) + (line.getRow() == null
				? " (" + x.label("itemDiscount.notInFile") + ")" : ""), null);
		if (line.getReason() != null) {
			x.text(row, 15, text(x, "reason", line.getReason(), line.getParams()), null);
		} else if (line.getStatus() == Status.REPEATED) {
			x.text(row, 15, x.label("itemDiscount.row") + " " + line.getParams().get("firstRow"), null);
		}
		List<String> warnings = line.getWarnings().stream().map(w -> text(x, "warning", w.getCode(), w.getParams()))
				.collect(Collectors.toList());
		x.text(row, 16, warnings.isEmpty() ? null : String.join(" ; ", warnings), null);
	}

	/** The largest, only when it is not the smallest. */
	private static BigDecimal other(BigDecimal min, BigDecimal max) {
		return min == null || max == null || min.compareTo(max) == 0 ? null : max;
	}

	private static void number(ExcelSheets x, Row row, int column, BigDecimal value) {
		if (value != null) {
			row.createCell(column).setCellValue(value.doubleValue());
		}
	}

	/** The text of a code, its {name} replaced by its values. */
	private static String text(ExcelSheets x, String kind, String code, Map<String, Object> params) {
		String text = x.label("itemDiscount." + kind + "." + code);
		for (Map.Entry<String, Object> param : params.entrySet()) {
			Object value = param.getValue();
			String shown = "startDate".equals(param.getKey()) ? LocalDate.parse(value.toString())
					.format(java.time.format.DateTimeFormatter.ofPattern("dd/MM/yyyy")) : value instanceof BigDecimal
							? ((BigDecimal) value).toPlainString() : value instanceof Boolean
									? x.label((Boolean) value ? "common.yes" : "common.no") : String.valueOf(value);
			text = text.replace("{" + param.getKey() + "}", shown);
		}
		return text;
	}
}
