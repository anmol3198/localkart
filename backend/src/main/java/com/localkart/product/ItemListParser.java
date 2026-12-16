package com.localkart.product;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads a pasted price list, one item per line, the way shopkeepers type them on WhatsApp:
 * "Toor dal 1kg - 150", "Milk 500ml ₹28", "Sugar 45/kg", "Eggs 6 pcs Rs 45", "1. Rice 62".
 * Returns rows to review; nothing is saved here.
 */
public final class ItemListParser {

	public static final int MAX_LINES = 100;

	/** problem is null when the row is ready to add. */
	public record Row(int line, String text, String name, String unit, BigDecimal price, String problem) {
	}

	private static final String UNITS = "kg|kgs|g|gm|gms|gram|grams|mg|l|ltr|litre|litres|liter|ml|pc|pcs|piece|pieces|pack|packs|packet|packets|"
			+ "dozen|doz|box|bottle|bottles|strip|strips|bunch|tray|roll|rolls|pair|pairs|set|sets|metre|meter|m|sachet|sachets";
	// "500 ml", "1kg", "6 pcs", "2.5 kg"
	private static final Pattern QUANTITY = Pattern.compile("(?<![\\p{L}\\d.])(\\d+(?:\\.\\d+)?)\\s*(" + UNITS + ")(?![\\p{L}])", Pattern.CASE_INSENSITIVE);
	// "/kg", "per kg", "a dozen"
	private static final Pattern PER_UNIT = Pattern.compile("(?:/|\\bper\\s+)(" + UNITS + ")\\b", Pattern.CASE_INSENSITIVE);
	private static final Pattern MONEY = Pattern.compile("(?:₹|\\brs\\.?|\\binr)?\\s*(?<![\\d.])(\\d{1,7}(?:\\.\\d{1,2})?)(?![\\d.])\\s*(?:/-|₹|\\brs\\b\\.?)?", Pattern.CASE_INSENSITIVE);
	private static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*•·]+|\\d{1,3}[.)])\\s*");

	private ItemListParser() {
	}

	public static List<Row> parse(String text) {
		List<Row> rows = new ArrayList<>();
		if (text == null) return rows;
		String[] lines = text.replace("\r", "").split("\n");
		int n = 0;
		for (int i = 0; i < lines.length && n < MAX_LINES; i++) {
			String raw = lines[i].strip();
			if (raw.isEmpty()) continue;
			n++;
			rows.add(parseLine(i + 1, raw.length() > 200 ? raw.substring(0, 200) : raw));
		}
		return rows;
	}

	static Row parseLine(int lineNo, String raw) {
		String s = BULLET.matcher(raw).replaceFirst("");
		String unit = null;

		Matcher per = PER_UNIT.matcher(s);
		if (per.find()) {
			unit = normalizeUnit(per.group(1));
			s = s.substring(0, per.start()) + " " + s.substring(per.end());
		}
		Matcher q = QUANTITY.matcher(s);
		if (q.find()) {
			if (unit == null) unit = trimNumber(q.group(1)) + " " + normalizeUnit(q.group(2));
			s = s.substring(0, q.start()) + " " + s.substring(q.end());
		}

		// The price is the last number left once the quantity is taken out.
		BigDecimal price = null;
		int priceStart = -1, priceEnd = -1;
		Matcher m = MONEY.matcher(s);
		while (m.find()) {
			if (m.group(1) == null) continue;
			price = new BigDecimal(m.group(1));
			priceStart = m.start();
			priceEnd = m.end();
		}
		if (priceStart >= 0) s = s.substring(0, priceStart) + " " + s.substring(priceEnd);

		String name = s.replaceAll("[\\s\\-–—:=,|@]+$", "").replaceAll("^[\\s\\-–—:=,|@]+", "").replaceAll("\\s+", " ").strip();
		name = name.replaceAll("\\s*[\\-–—:=|]\\s*$", "").strip();
		if (!name.isEmpty()) name = Character.toUpperCase(name.charAt(0)) + name.substring(1);

		String problem = null;
		if (name.length() < 2 || !name.matches("(?s).*[\\p{L}\\p{N}].*")) problem = "Couldn't find the item name";
		else if (name.length() > 150) problem = "Item name is too long";
		else if (price == null) problem = "No price found";
		else if (price.compareTo(new BigDecimal("1000000")) > 0) problem = "Price looks too high";
		return new Row(lineNo, raw, name, unit == null ? "piece" : unit, price, problem);
	}

	private static String trimNumber(String n) {
		return n.contains(".") ? n.replaceAll("0+$", "").replaceAll("\\.$", "") : n;
	}

	private static String normalizeUnit(String u) {
		return switch (u.toLowerCase(Locale.ROOT)) {
			case "kgs" -> "kg";
			case "gm", "gms", "gram", "grams" -> "g";
			case "ltr", "litres", "liter", "l" -> "litre";
			case "pc", "pieces" -> "piece";
			case "packs", "packet", "packets" -> "pack";
			case "doz" -> "dozen";
			case "bottles" -> "bottle";
			case "strips" -> "strip";
			case "rolls" -> "roll";
			case "pairs" -> "pair";
			case "sets" -> "set";
			case "meter", "m" -> "metre";
			case "sachets" -> "sachet";
			default -> u.toLowerCase(Locale.ROOT);
		};
	}
}
