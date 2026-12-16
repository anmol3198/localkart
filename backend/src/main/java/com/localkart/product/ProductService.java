package com.localkart.product;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.localkart.common.ApiException;

@Service
public class ProductService {

	private final ProductRepository products;
	private final com.localkart.shop.ShopRepository shops;

	public ProductService(ProductRepository products, com.localkart.shop.ShopRepository shops) {
		this.products = products;
		this.shops = shops;
	}

	private void requireEditable(UUID shopId) {
		shops.findById(shopId).ifPresent(com.localkart.shop.ShopService::requireNotSuspended);
	}

	@Transactional(readOnly = true)
	public List<Product> list(UUID shopId) {
		return products.findByShopIdOrderByNameAsc(shopId);
	}

	@Transactional(readOnly = true)
	public Product byBarcode(UUID shopId, String barcode) {
		return products.findByShopIdAndBarcode(shopId, Barcodes.normalize(barcode))
				.orElseThrow(() -> ApiException.notFound("No item with this barcode in your shop yet"));
	}

	@Transactional
	public Product create(UUID shopId, ProductRequest req) {
		requireEditable(shopId);
		Product p = new Product();
		p.setShopId(shopId);
		apply(req, p);
		checkBarcodeFree(shopId, p);
		return products.saveAndFlush(p);
	}

	public record BulkResult(int added, List<String> skipped) {
	}

	/**
	 * Adds many items at once (starter catalogue or a pasted list). An item with the same name and unit as one the
	 * shop already has, or repeated in the request, is skipped rather than duplicated.
	 */
	@Transactional
	public BulkResult createAll(UUID shopId, List<ProductRequest> items) {
		requireEditable(shopId);
		java.util.Set<String> seen = new java.util.HashSet<>();
		for (Product p : products.findByShopIdOrderByNameAsc(shopId)) seen.add(key(p.getName(), p.getUnit()));
		List<Product> toSave = new java.util.ArrayList<>();
		List<String> skipped = new java.util.ArrayList<>();
		for (ProductRequest req : items) {
			Product p = new Product();
			p.setShopId(shopId);
			// Bulk adds never carry barcodes; scan items one by one for that.
			apply(new ProductRequest(req.name(), req.category(), req.price(), req.unit(), req.inStock(), req.description(), null), p);
			if (!seen.add(key(p.getName(), p.getUnit()))) {
				skipped.add(p.getName());
				continue;
			}
			toSave.add(p);
		}
		products.saveAllAndFlush(toSave);
		return new BulkResult(toSave.size(), skipped);
	}

	private static String key(String name, String unit) {
		return (name.trim() + "|" + (unit == null ? "" : unit.trim())).toLowerCase(java.util.Locale.ROOT).replaceAll("\\s+", " ");
	}

	@Transactional
	public Product update(UUID shopId, UUID id, ProductRequest req) {
		requireEditable(shopId);
		Product p = owned(shopId, id);
		apply(req, p);
		checkBarcodeFree(shopId, p);
		return products.saveAndFlush(p);
	}

	@Transactional
	public void delete(UUID shopId, UUID id) {
		requireEditable(shopId);
		products.delete(owned(shopId, id));
	}

	/** Vendors can only touch their own shop's items; others look like they don't exist. */
	private Product owned(UUID shopId, UUID id) {
		return products.findByIdAndShopId(id, shopId).orElseThrow(() -> ApiException.notFound("Product not found"));
	}

	private void checkBarcodeFree(UUID shopId, Product p) {
		if (p.getBarcode() == null) return;
		products.findByShopIdAndBarcode(shopId, p.getBarcode())
				.filter(other -> !other.getId().equals(p.getId()))
				.ifPresent(other -> {
					throw new ApiException(HttpStatus.CONFLICT, "\"" + other.getName() + "\" already uses this barcode");
				});
	}

	private static void apply(ProductRequest req, Product p) {
		if (req.name() != null) p.setName(req.name().trim());
		if (req.category() != null) p.setCategory(req.category().isBlank() ? "General" : req.category().trim());
		if (req.price() != null) p.setPrice(req.price());
		if (req.unit() != null) p.setUnit(req.unit().isBlank() ? "piece" : req.unit().trim());
		if (req.inStock() != null) p.setInStock(req.inStock());
		if (req.description() != null) p.setDescription(req.description().isBlank() ? null : req.description().trim());
		if (req.barcode() != null) p.setBarcode(req.barcode().isBlank() ? null : Barcodes.validated(req.barcode()));
	}
}
