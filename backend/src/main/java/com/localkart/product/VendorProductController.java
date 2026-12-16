package com.localkart.product;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.localkart.common.OnCreate;

import jakarta.validation.Valid;
import jakarta.validation.groups.Default;

/** Inventory management for the logged-in vendor's shop. */
@RestController
@RequestMapping("/api/vendor/products")
public class VendorProductController {

	private final ProductService productService;
	private final StarterCatalog starter;
	private final com.localkart.shop.ShopRepository shops;

	public VendorProductController(ProductService productService, StarterCatalog starter, com.localkart.shop.ShopRepository shops) {
		this.productService = productService;
		this.starter = starter;
		this.shops = shops;
	}

	public record StarterResponse(String category, List<String> categories, List<StarterCatalog.Item> items) {
	}

	/** Common items for the shop's category (or the one asked for), to add in one tap. */
	@GetMapping("/starter")
	public StarterResponse starter(@AuthenticationPrincipal Jwt jwt, @org.springframework.web.bind.annotation.RequestParam(required = false) String category) {
		String c = category != null && !category.isBlank() ? category
				: shops.findById(shopId(jwt)).map(com.localkart.shop.Shop::getCategory).orElse("Grocery");
		return new StarterResponse(c, starter.categories(), starter.forCategory(c));
	}

	public record PasteRequest(@jakarta.validation.constraints.NotBlank(message = "Paste your item list first")
			@jakarta.validation.constraints.Size(max = 20000, message = "That list is too long; paste up to 100 items at a time") String text) {
	}

	/** Reads a pasted price list into rows to review. Saves nothing. */
	@PostMapping("/parse")
	public List<ItemListParser.Row> parse(@Valid @RequestBody PasteRequest req) {
		return ItemListParser.parse(req.text());
	}

	public record BulkRequest(
			@jakarta.validation.constraints.NotEmpty(message = "Pick at least one item")
			@jakarta.validation.constraints.Size(max = 100, message = "Add up to 100 items at a time") List<@Valid ProductRequest> items) {
	}

	@PostMapping("/bulk")
	@ResponseStatus(HttpStatus.CREATED)
	public ProductService.BulkResult createAll(@AuthenticationPrincipal Jwt jwt,
			@Validated({ OnCreate.class, Default.class }) @RequestBody BulkRequest req) {
		return productService.createAll(shopId(jwt), req.items());
	}

	@GetMapping
	public List<ProductView> list(@AuthenticationPrincipal Jwt jwt) {
		return productService.list(shopId(jwt)).stream().map(ProductView::of).toList();
	}

	/** Scan-to-find: the item in this shop with that barcode, or 404. */
	@GetMapping("/barcode/{code}")
	public ProductView byBarcode(@AuthenticationPrincipal Jwt jwt, @PathVariable String code) {
		return ProductView.of(productService.byBarcode(shopId(jwt), code));
	}

	@PostMapping
	@ResponseStatus(HttpStatus.CREATED)
	public ProductView create(@AuthenticationPrincipal Jwt jwt,
			@Validated({ OnCreate.class, Default.class }) @RequestBody ProductRequest req) {
		return ProductView.of(productService.create(shopId(jwt), req));
	}

	@PutMapping("/{id}")
	public ProductView update(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id,
			@Valid @RequestBody ProductRequest req) {
		return ProductView.of(productService.update(shopId(jwt), id, req));
	}

	@DeleteMapping("/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		productService.delete(shopId(jwt), id);
	}

	private static UUID shopId(Jwt jwt) {
		return UUID.fromString(jwt.getSubject());
	}
}
