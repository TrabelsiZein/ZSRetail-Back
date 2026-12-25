package com.digithink.zsretail.core.controller;

import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.digithink.zsretail.core.config.ApplicationModeService;
import com.digithink.zsretail.core.model.Item;
import com.digithink.zsretail.core.model.ItemFamily;
import com.digithink.zsretail.core.model.ItemSubFamily;
import com.digithink.zsretail.core.security.CurrentUserProvider;
import com.digithink.zsretail.core.service.ItemFamilyService;
import com.digithink.zsretail.core.service.ItemService;
import com.digithink.zsretail.core.service.ItemSubFamilyService;

import lombok.extern.log4j.Log4j2;

/**
 * Handles image upload, removal, and serving for ItemFamily, ItemSubFamily, and
 * Item.
 *
 * Upload resizes to max 400×400 px and saves as JPEG. Images are served with a
 * 24-hour browser cache header to minimise repeat requests.
 *
 * Endpoints: POST /item-image/{type}/{id}: upload (multipart "file"); DELETE /item-image/{type}/{id}: remove the image;
 * GET /item-image/{type}/{id}: serve the image (public, cached).
 *
 * {type} is one of: family | subfamily | item
 *
 * <p>
 * 3.12.0: the upload and the removal need a sign-in (SecurityConfig opens the GET only) and the right of the page that shows
 * the image: Articles, Familles or Sous-familles of a store or of a head office. Before, they asked for nothing at all. The
 * type is checked before a folder or a file is touched.
 */
@RestController
@RequestMapping("item-image")
@Log4j2
public class ItemImageController {

	private static final int MAX_DIMENSION = 400;
	private static final String FORMAT = "jpg";
	private static final long CACHE_SECONDS = TimeUnit.HOURS.toSeconds(24);

	@Value("${app.upload.dir:uploads/pos-images}")
	private String uploadBaseDir;

	/** The right that opens the page of each type, on a store and on a head office. */
	private static final Map<String, String> STORE_PAGES = Map.of("item", "read:admin-item-management", "family",
			"read:admin-item-families", "subfamily", "read:admin-item-subfamilies");
	private static final Map<String, String> HEAD_OFFICE_PAGES = Map.of("item", "read:admin-headoffice-items", "family",
			"read:admin-headoffice-item-families", "subfamily", "read:admin-headoffice-item-subfamilies");

	private final ItemFamilyService itemFamilyService;
	private final ItemSubFamilyService itemSubFamilyService;
	private final ItemService itemService;
	private final CurrentUserProvider users;
	private final ApplicationModeService applicationModeService;

	public ItemImageController(ItemFamilyService itemFamilyService, ItemSubFamilyService itemSubFamilyService,
			ItemService itemService, CurrentUserProvider users, ApplicationModeService applicationModeService) {
		this.itemFamilyService = itemFamilyService;
		this.itemSubFamilyService = itemSubFamilyService;
		this.itemService = itemService;
		this.users = users;
		this.applicationModeService = applicationModeService;
	}

	/** 400 for an unknown type, 403 without the right of its page; null when the write goes on. */
	private ResponseEntity<?> refused(String type) {
		String right = (applicationModeService.isHeadOffice() ? HEAD_OFFICE_PAGES : STORE_PAGES).get(type);
		if (right == null) {
			return ResponseEntity.badRequest().body(Map.of("error", "Unknown image type: " + type));
		}
		if (users.currentUserHasPermission(right)) {
			return null;
		}
		log.warn("ItemImageController: refused without the right {}", right);
		return ResponseEntity.status(HttpStatus.FORBIDDEN)
				.body(Map.of("error", "Changing this image needs the right " + right + "."));
	}

	// ── Upload ────────────────────────────────────────────────────────────────

	@PostMapping("/{type}/{id}")
	public ResponseEntity<?> upload(@PathVariable String type, @PathVariable Long id,
			@RequestParam MultipartFile file) {
		ResponseEntity<?> refusal = refused(type);
		if (refusal != null) {
			return refusal;
		}
		if (file.isEmpty()) {
			return ResponseEntity.badRequest().body(Map.of("error", "No file provided"));
		}
		String contentType = file.getContentType();
		if (contentType == null || !contentType.startsWith("image/")) {
			return ResponseEntity.badRequest().body(Map.of("error", "File must be an image"));
		}
		try {
			String filename = id + "." + FORMAT;
			Path dir = resolveDir(type);
			Files.createDirectories(dir);
			Path dest = dir.resolve(filename);

			// Read, resize, write as JPEG
			BufferedImage original = ImageIO.read(file.getInputStream());
			if (original == null) {
				return ResponseEntity.badRequest().body(Map.of("error", "Cannot read image file"));
			}
			BufferedImage resized = resize(original, MAX_DIMENSION);
			ImageIO.write(resized, FORMAT, dest.toFile());

			// Persist filename in entity
			persistFilename(type, id, filename);

			log.info("ItemImageController: uploaded image for {} id={} -> {}", type, id, dest);
			return ResponseEntity.ok(Map.of("imageFilename", filename));

		} catch (Exception e) {
			log.error("ItemImageController: upload failed for {} id={}: {}", type, id, e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
		}
	}

	// ── Delete ────────────────────────────────────────────────────────────────

	@DeleteMapping("/{type}/{id}")
	public ResponseEntity<?> delete(@PathVariable String type, @PathVariable Long id) {
		ResponseEntity<?> refusal = refused(type);
		if (refusal != null) {
			return refusal;
		}
		try {
			String filename = id + "." + FORMAT;
			Path file = resolveDir(type).resolve(filename);
			Files.deleteIfExists(file);
			persistFilename(type, id, null);
			log.info("ItemImageController: deleted image for {} id={}", type, id);
			return ResponseEntity.ok(Map.of("message", "Image removed"));
		} catch (Exception e) {
			log.error("ItemImageController: delete failed for {} id={}: {}", type, id, e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(Map.of("error", e.getMessage()));
		}
	}

	// ── Serve ─────────────────────────────────────────────────────────────────

	@GetMapping("/{type}/{id}")
	public ResponseEntity<Resource> serve(@PathVariable String type, @PathVariable Long id) {
		try {
			Path file = resolveDir(type).resolve(id + "." + FORMAT);
			if (!Files.exists(file)) {
				return ResponseEntity.notFound().build();
			}
			Resource resource = new FileSystemResource(file);
			return ResponseEntity.ok().contentType(MediaType.IMAGE_JPEG)
					.cacheControl(CacheControl.maxAge(CACHE_SECONDS, TimeUnit.SECONDS).cachePublic()).body(resource);
		} catch (Exception e) {
			log.error("ItemImageController: serve failed for {} id={}: {}", type, id, e.getMessage(), e);
			return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).build();
		}
	}

	// ── Helpers ───────────────────────────────────────────────────────────────

	private Path resolveDir(String type) {
		return Paths.get(uploadBaseDir, type);
	}

	/** Scale image to fit within maxDim×maxDim, preserving aspect ratio. */
	private BufferedImage resize(BufferedImage src, int maxDim) {
		int w = src.getWidth();
		int h = src.getHeight();
		if (w <= maxDim && h <= maxDim) {
			// Already small enough — just convert colour model to RGB (needed for JPEG)
			return toRgb(src);
		}
		double scale = Math.min((double) maxDim / w, (double) maxDim / h);
		int newW = (int) Math.round(w * scale);
		int newH = (int) Math.round(h * scale);
		BufferedImage result = new BufferedImage(newW, newH, BufferedImage.TYPE_INT_RGB);
		Graphics2D g = result.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
		g.drawImage(src, 0, 0, newW, newH, null);
		g.dispose();
		return result;
	}

	/** Convert to RGB (JPEG writer requires RGB, not ARGB). */
	private BufferedImage toRgb(BufferedImage src) {
		if (src.getType() == BufferedImage.TYPE_INT_RGB)
			return src;
		BufferedImage rgb = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_RGB);
		Graphics2D g = rgb.createGraphics();
		g.drawImage(src, 0, 0, null);
		g.dispose();
		return rgb;
	}

	/** Save the imageFilename (or null on delete) back to the entity. 
	 * @throws Exception */
	private void persistFilename(String type, Long id, String filename) throws Exception {
		switch (type) {
		case "family": {
			ItemFamily f = itemFamilyService.findById(id)
					.orElseThrow(() -> new IllegalArgumentException("Family not found: " + id));
			f.setImageFilename(filename);
			itemFamilyService.save(f);
			break;
		}
		case "subfamily": {
			ItemSubFamily sf = itemSubFamilyService.findById(id)
					.orElseThrow(() -> new IllegalArgumentException("SubFamily not found: " + id));
			sf.setImageFilename(filename);
			itemSubFamilyService.save(sf);
			break;
		}
		case "item": {
			Item item = itemService.findById(id)
					.orElseThrow(() -> new IllegalArgumentException("Item not found: " + id));
			item.setImageUrl(filename);
			itemService.save(item);
			break;
		}
		default:
			throw new IllegalArgumentException("Unknown type: " + type);
		}
	}
}
