package com.localkart.product;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;

import org.junit.jupiter.api.Test;

class ItemListParserTest {

	private static ItemListParser.Row one(String line) {
		return ItemListParser.parse(line).get(0);
	}

	private static void reads(String line, String name, String unit, String price) {
		ItemListParser.Row r = one(line);
		assertThat(r.problem()).as(line).isNull();
		assertThat(r.name()).as(line).isEqualTo(name);
		assertThat(r.unit()).as(line).isEqualTo(unit);
		assertThat(r.price()).as(line).isEqualByComparingTo(new BigDecimal(price));
	}

	@Test
	void readsTheWaysShopkeepersWriteLists() {
		reads("Toor dal 1kg - 150", "Toor dal", "1 kg", "150");
		reads("Milk 500ml ₹28", "Milk", "500 ml", "28");
		reads("Sugar 45/kg", "Sugar", "kg", "45");
		reads("Eggs 6 pcs Rs 45", "Eggs", "6 pcs", "45");
		reads("1. Rice 62", "Rice", "piece", "62");
		reads("- atta 5 kg = 245/-", "Atta", "5 kg", "245");
		reads("Sunflower oil 1 ltr : 160", "Sunflower oil", "1 litre", "160");
		reads("Bananas per dozen 60", "Bananas", "dozen", "60");
		reads("7up 2 litre 90", "7up", "2 litre", "90");
		reads("Notebook 200 pages 60", "Notebook 200 pages", "piece", "60");
		reads("Paneer 200g 90.50", "Paneer", "200 g", "90.50");
		reads("दूध 500 ml 28", "दूध", "500 ml", "28");
	}

	@Test
	void flagsLinesItCannotRead() {
		assertThat(one("Bread").problem()).isEqualTo("No price found");
		assertThat(one("150").problem()).isEqualTo("Couldn't find the item name");
		assertThat(one("Gold chain 99999999").problem()).isNotNull();
	}

	@Test
	void skipsBlankLinesAndCapsTheList() {
		List<ItemListParser.Row> rows = ItemListParser.parse("Rice 62\n\n  \nSalt 28\n");
		assertThat(rows).hasSize(2);
		assertThat(rows.get(1).line()).isEqualTo(4);
		assertThat(ItemListParser.parse("Rice 62\n".repeat(150))).hasSize(ItemListParser.MAX_LINES);
	}
}
