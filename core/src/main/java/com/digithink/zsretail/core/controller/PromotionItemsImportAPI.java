package com.digithink.zsretail.core.controller;

import java.io.IOException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.digithink.zsretail.core.convention.ConventionException;
import com.digithink.zsretail.core.convention.service.ConventionCardExcel;
import com.digithink.zsretail.core.service.PromotionItemsImport;

import lombok.extern.log4j.Log4j2;

/**
 * 3.10.0 (ZEN): the items of a promotion's group from Excel, on a store and on a head office. The promotion API's right (a
 * logged user); a store whose promotions are its head office's is refused, as a save. Nothing is written.
 */
@RestController
@RequestMapping("promotion/group-items")
@Log4j2
public class PromotionItemsImportAPI {

	private final PromotionItemsImport itemsImport;

	public PromotionItemsImportAPI(PromotionItemsImport itemsImport) {
		this.itemsImport = itemsImport;
	}

	/** GET /promotion/group-items/template?lang=fr|en: the empty file (.xlsx). */
	@GetMapping("/template")
	public ResponseEntity<byte[]> template(@RequestParam(required = false) String lang) {
		boolean english = "en".equalsIgnoreCase(lang);
		return ResponseEntity.ok().contentType(MediaType.parseMediaType(ConventionCardExcel.CONTENT_TYPE))
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\""
						+ (english ? "promotion-items-template.xlsx" : "modele-articles-promotion.xlsx") + "\"")
				.body(PromotionItemsImport.template(english));
	}

	/** POST /promotion/group-items/import, multipart "file": PromotionItemsImport.read; a file refused: {error, code, params}. */
	@PostMapping("/import")
	public ResponseEntity<?> read(@RequestParam("file") MultipartFile file) throws IOException {
		try {
			return ResponseEntity.ok(itemsImport.read(file.getBytes()));
		} catch (ConventionException e) {
			log.warn("PromotionItemsImportAPI::read:refused: {} {}", e.getCode(), e.getMessage());
			return ResponseEntity.status(e.getStatus()).body(e.body());
		}
	}
}
