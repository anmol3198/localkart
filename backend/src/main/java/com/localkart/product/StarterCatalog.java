package com.localkart.product;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Common items per shop category (resources/starter-catalog.json), so a new shop can list its basics in one tap
 * instead of typing them. Prices are suggestions the owner changes before saving.
 */
@Component
public class StarterCatalog {

	public record Item(String name, String unit, BigDecimal price, String section) {
	}

	private final Map<String, List<Item>> byCategory = new LinkedHashMap<>();

	public StarterCatalog() throws IOException {
		try (InputStream in = new ClassPathResource("starter-catalog.json").getInputStream()) {
			JsonNode root = JsonMapper.builder().build().readTree(in);
			for (String category : root.propertyNames()) {
				if (category.startsWith("_")) continue;
				List<Item> items = new ArrayList<>();
				for (JsonNode n : root.get(category)) {
					items.add(new Item(n.get("name").asString(), n.get("unit").asString(), n.get("price").decimalValue(), n.get("section").asString()));
				}
				byCategory.put(category, List.copyOf(items));
			}
		}
	}

	/** Items for that shop category; an unknown category gets none. */
	public List<Item> forCategory(String category) {
		return byCategory.getOrDefault(category, List.of());
	}

	/** Categories that have items, for switching between lists. */
	public List<String> categories() {
		return byCategory.entrySet().stream().filter(e -> !e.getValue().isEmpty()).map(Map.Entry::getKey).toList();
	}
}
