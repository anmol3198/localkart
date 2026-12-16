package com.localkart;

import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasItems;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;

/** End-to-end API tests against a real (embedded) PostgreSQL with the demo seed data. */
@SpringBootTest(properties = { "localkart.seed.enabled=true", "localkart.barcode-lookup.enabled=false",
		"localkart.jwt.secret=test-only-secret-for-integration-tests-0123456789",
		"localkart.admin.email=root@localkart.test", "localkart.admin.password=RootPass2026",
		// the suite logs in/registers far more than one real person would from one IP
		"localkart.rate-limit.auth=5000", "localkart.seed.lat=12.9352", "localkart.seed.lng=77.6245" })
@AutoConfigureMockMvc
class LocalkartApiApplicationTests {

	private static final String HERE = "lat=12.9352&lng=77.6245";
	private static final String[] SEEDED_WITHIN_5KM = { "Sharma Kirana Store", "Fresh Farm Veggies",
			"Nandini Milk Parlour", "Apollo Health Pharmacy", "Raju Hardware & Electricals" };
	private static EmbeddedPostgres pg;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) throws IOException {
		if (pg == null) {
			pg = EmbeddedPostgres.start();
		}
		registry.add("spring.datasource.url", () -> pg.getJdbcUrl("postgres", "postgres"));
		registry.add("spring.datasource.username", () -> "postgres");
		registry.add("spring.datasource.password", () -> "postgres");
	}

	@AfterAll
	static void stopDatabase() throws IOException {
		if (pg != null) {
			pg.close();
		}
	}

	@Autowired
	MockMvc mvc;

	@Autowired
	org.springframework.jdbc.core.JdbcTemplate jdbc;

	@Autowired
	com.localkart.admin.AdminRepository adminRepo;

	@Autowired
	org.springframework.security.crypto.password.PasswordEncoder passwordEncoder;

	@Autowired
	com.localkart.admin.AuditService auditService;

	@Autowired
	org.springframework.transaction.PlatformTransactionManager txManager;

	@Test
	void nearbyReturnsOnlyShopsWithin5KmNearestFirst() throws Exception {
		mvc.perform(get("/api/shops/nearby?" + HERE))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.radiusKm").value(5.0))
				.andExpect(jsonPath("$.shops[*].shopName", hasItems(SEEDED_WITHIN_5KM)))
				.andExpect(jsonPath("$.shops[0].shopName").value("Sharma Kirana Store"))
				.andExpect(jsonPath("$.shops[*].shopName", not(hasItem("Far Away Mart"))))
				.andExpect(jsonPath("$.shops[*].distanceKm", everyItem(lessThanOrEqualTo(5.0))))
				.andExpect(jsonPath("$.shops[0].email").doesNotExist());
	}

	@Test
	void radiusCannotExceedMaximum() throws Exception {
		mvc.perform(get("/api/shops/nearby?" + HERE + "&radiusKm=50"))
				.andExpect(jsonPath("$.radiusKm").value(5.0))
				.andExpect(jsonPath("$.shops[*].shopName", not(hasItem("Far Away Mart"))));
	}

	@Test
	void searchMatchesProductsInInventory() throws Exception {
		mvc.perform(get("/api/shops/nearby?" + HERE + "&q=RICE"))
				.andExpect(jsonPath("$.count").value(1))
				.andExpect(jsonPath("$.shops[0].shopName").value("Sharma Kirana Store"))
				.andExpect(jsonPath("$.shops[0].matchingProducts[0].name").value("Basmati Rice"));
	}

	@Test
	void deliveryFilterAndDeliversToYou() throws Exception {
		mvc.perform(get("/api/shops/nearby?" + HERE + "&delivery=true"))
				.andExpect(jsonPath("$.shops[*].shopName",
						hasItems("Sharma Kirana Store", "Fresh Farm Veggies", "Apollo Health Pharmacy")))
				.andExpect(jsonPath("$.shops[*].homeDelivery", everyItem(is(true))));
	}

	@Test
	void requiresValidLocation() throws Exception {
		mvc.perform(get("/api/shops/nearby?lat=abc&lng=77"))
				.andExpect(status().isBadRequest());
		mvc.perform(get("/api/shops/nearby"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Valid lat and lng are required"));
	}

	@Test
	void vendorEndpointsRequireLogin() throws Exception {
		mvc.perform(get("/api/vendor/shop"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.message").value("Login required"));
		mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer garbage"))
				.andExpect(status().isUnauthorized());
		// an expired/invalid vendor token must not block public browsing
		mvc.perform(get("/api/shops/nearby?" + HERE).header("Authorization", "Bearer garbage"))
				.andExpect(status().isOk());
	}

	@Test
	void vendorRegistersManagesInventoryAndAppearsNearby() throws Exception {
		String body = """
				{"ownerName":"Test Owner","email":"New.Vendor@Example.com","password":"secret12","acceptTerms":true,
				 "shopName":"Corner Bakery","phone":"9000000001","address":"Main Road","category":"Dairy & Bakery",
				 "homeDelivery":true,"deliveryRadiusKm":1,"lat":12.9400,"lng":77.6245}""";
		String token = JsonPath.read(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.shop.email").value("new.vendor@example.com"))
				.andReturn().getResponse().getContentAsString(), "$.token");
		approve(shopIdOf(token));

		mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isConflict());

		String auth = "Bearer " + token;
		String productId = JsonPath.read(mvc.perform(post("/api/vendor/products").header("Authorization", auth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Croissant\",\"price\":45,\"unit\":\"piece\"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.category").value("General"))
				.andReturn().getResponse().getContentAsString(), "$._id");

		mvc.perform(put("/api/vendor/products/" + productId).header("Authorization", auth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"inStock\":false}"))
				.andExpect(jsonPath("$.inStock").value(false))
				.andExpect(jsonPath("$.name").value("Croissant"));

		// customer ~0.5 km away finds it by product and is inside the 1 km delivery radius
		mvc.perform(get("/api/shops/nearby?" + HERE + "&q=croiss"))
				.andExpect(jsonPath("$.shops[0].shopName").value("Corner Bakery"))
				.andExpect(jsonPath("$.shops[0].deliversToYou").value(true));

		// partial update: pause delivery only
		mvc.perform(put("/api/vendor/shop").header("Authorization", auth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"homeDelivery\":false}"))
				.andExpect(jsonPath("$.homeDelivery").value(false))
				.andExpect(jsonPath("$.shopName").value("Corner Bakery"));

		mvc.perform(put("/api/vendor/shop").header("Authorization", auth)
				.contentType(MediaType.APPLICATION_JSON).content("{\"deliveryRadiusKm\":9,\"phone\":\"12\"}"))
				.andExpect(status().isBadRequest());

		mvc.perform(delete("/api/vendor/products/" + productId).header("Authorization", auth))
				.andExpect(status().isNoContent());
	}

	@Test
	void vendorCannotTouchAnotherShopsProducts() throws Exception {
		String token = JsonPath.read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"shop2@demo.local\",\"password\":\"demo1234\"}"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.token");

		String shop1Id = JsonPath.read(mvc.perform(get("/api/shops/nearby?" + HERE + "&q=Sharma"))
				.andReturn().getResponse().getContentAsString(), "$.shops[0]._id");
		String shop1ProductId = JsonPath.read(mvc.perform(get("/api/shops/" + shop1Id))
				.andExpect(jsonPath("$.shop.email").doesNotExist())
				.andReturn().getResponse().getContentAsString(), "$.products[0]._id");

		mvc.perform(delete("/api/vendor/products/" + shop1ProductId).header("Authorization", "Bearer " + token))
				.andExpect(status().isNotFound());
	}

	@Test
	void wrongPasswordIsRejected() throws Exception {
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"shop1@demo.local\",\"password\":\"nope\"}"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.message").value("Invalid email or password"));
	}

	private String registerPendingShop(String email) throws Exception {
		String body = """
				{"ownerName":"Insights Owner","email":"%s","password":"secret12","acceptTerms":true,
				 "shopName":"Insights Store","phone":"9000000009","address":"Test Road","lat":13.3000,"lng":77.9000}"""
				.formatted(email);
		return JsonPath.read(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.shop.status").value("PENDING"))
				.andReturn().getResponse().getContentAsString(), "$.token");
	}

	/** Registers a shop and approves it as an admin, so it is live for customers. */
	private String registerShop(String email) throws Exception {
		String token = registerPendingShop(email);
		approve(shopIdOf(token));
		return token;
	}

	private String adminToken;

	private String admin() throws Exception {
		if (adminToken == null) {
			adminToken = "Bearer " + JsonPath.read(mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
					.content("{\"email\":\"root@localkart.test\",\"password\":\"RootPass2026\"}"))
					.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
		}
		return adminToken;
	}

	private void approve(String shopId) throws Exception {
		mvc.perform(post("/api/admin/shops/" + shopId + "/approve").header("Authorization", admin()))
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
	}

	private String shopIdOf(String token) throws Exception {
		return JsonPath.read(mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer " + token))
				.andReturn().getResponse().getContentAsString(), "$._id");
	}

	private org.springframework.test.web.servlet.ResultActions event(String shopId, String json) throws Exception {
		return mvc.perform(post("/api/shops/" + shopId + "/events").contentType(MediaType.APPLICATION_JSON).content(json));
	}

	@Test
	void customerActivityIsValidatedAndCountedOncePerVisitor() throws Exception {
		String token = registerShop("events.owner@example.com");
		String shopId = shopIdOf(token);

		event(shopId, "{\"type\":\"VIEW\",\"source\":\"WEB\",\"visitorId\":\"visitor-aaaa-1111\"}").andExpect(status().isAccepted());
		// same visitor viewing again within 30 minutes is not counted twice
		event(shopId, "{\"type\":\"view\",\"source\":\"web\",\"visitorId\":\"visitor-aaaa-1111\"}").andExpect(status().isAccepted());
		event(shopId, "{\"type\":\"VIEW\",\"source\":\"ANDROID\",\"visitorId\":\"visitor-bbbb-2222\"}").andExpect(status().isAccepted());
		event(shopId, "{\"type\":\"CALL\",\"source\":\"ANDROID\",\"visitorId\":\"visitor-bbbb-2222\"}").andExpect(status().isAccepted());
		event(shopId, "{\"type\":\"WHATSAPP\",\"source\":\"IOS\",\"visitorId\":\"visitor-cccc-3333\"}").andExpect(status().isAccepted());
		// no visitor id: falls back to the client's IP + user agent
		event(shopId, "{\"type\":\"DIRECTIONS\"}").andExpect(status().isAccepted());
		// an order sent from the cart
		event(shopId, "{\"type\":\"ORDER\",\"source\":\"ANDROID\",\"visitorId\":\"visitor-dddd-4444\"}").andExpect(status().isAccepted());

		event(shopId, "{\"type\":\"LIKE\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Event type must be VIEW, CALL, WHATSAPP, DIRECTIONS or ORDER"));
		event(shopId, "{}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Event type is required"));
		event(shopId, "{\"type\":\"CALL\",\"source\":\"FAX\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Source must be WEB, ANDROID or IOS"));
		event(shopId, "{\"type\":\"CALL\",\"visitorId\":\"<script>\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Invalid visitor id"));
		event("00000000-0000-0000-0000-000000000000", "{\"type\":\"CALL\"}").andExpect(status().isNotFound())
				.andExpect(jsonPath("$.message").value("Shop not found"));
		event("not-a-uuid", "{\"type\":\"CALL\"}").andExpect(status().isBadRequest());

		mvc.perform(get("/api/vendor/insights?days=7").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.days").value(7))
				.andExpect(jsonPath("$.timezone").value("Asia/Kolkata"))
				.andExpect(jsonPath("$.totals.views").value(2))
				.andExpect(jsonPath("$.totals.calls").value(1))
				.andExpect(jsonPath("$.totals.whatsapp").value(1))
				.andExpect(jsonPath("$.totals.directions").value(1))
				.andExpect(jsonPath("$.totals.orders").value(1))
				.andExpect(jsonPath("$.totals.contacts").value(3))
				.andExpect(jsonPath("$.previous.views").value(0))
				.andExpect(jsonPath("$.daily.length()").value(7))
				.andExpect(jsonPath("$.daily[6].views").value(2))
				.andExpect(jsonPath("$.sources.web").value(2))
				.andExpect(jsonPath("$.sources.android").value(3))
				.andExpect(jsonPath("$.sources.ios").value(1));
	}

	@Test
	void insightsAreOwnerOnlyAndValidated() throws Exception {
		mvc.perform(get("/api/vendor/insights")).andExpect(status().isUnauthorized());
		String token = registerShop("insights.owner@example.com");
		mvc.perform(get("/api/vendor/insights?days=5").header("Authorization", "Bearer " + token))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("days must be 7, 30 or 90"));
		mvc.perform(get("/api/vendor/insights?days=abc").header("Authorization", "Bearer " + token))
				.andExpect(status().isBadRequest());
		// another shop's activity never shows up in a new shop's numbers
		mvc.perform(get("/api/vendor/insights?days=90").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.daily.length()").value(90))
				.andExpect(jsonPath("$.totals.views").value(0));
	}

	@Test
	void demoShopsComeWithSampleActivity() throws Exception {
		String token = JsonPath.read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"shop1@demo.local\",\"password\":\"demo1234\"}"))
				.andReturn().getResponse().getContentAsString(), "$.token");
		mvc.perform(get("/api/vendor/insights?days=30").header("Authorization", "Bearer " + token))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.totals.views", org.hamcrest.Matchers.greaterThan(100)));
	}

	@Test
	void simultaneousDuplicateEventsAreCountedOnce() throws Exception {
		String token = registerShop("race.owner@example.com");
		String shopId = shopIdOf(token);
		var pool = java.util.concurrent.Executors.newFixedThreadPool(6);
		try {
			var jobs = new java.util.ArrayList<java.util.concurrent.Future<Integer>>();
			for (int i = 0; i < 6; i++) {
				jobs.add(pool.submit(() -> event(shopId, "{\"type\":\"VIEW\",\"visitorId\":\"visitor-race-0001\"}")
						.andReturn().getResponse().getStatus()));
			}
			for (var job : jobs) {
				org.junit.jupiter.api.Assertions.assertEquals(202, job.get());
			}
		} finally {
			pool.shutdown();
		}
		mvc.perform(get("/api/vendor/insights?days=7").header("Authorization", "Bearer " + token))
				.andExpect(jsonPath("$.totals.views").value(1));
	}

	@Test
	void barcodesAreValidatedUniquePerShopAndScannable() throws Exception {
		String auth = "Bearer " + registerShop("barcode.owner@example.com");
		String valid = "4006381333931"; // a real EAN-13 with a correct check digit

		String id = JsonPath.read(mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Highlighter\",\"price\":40,\"barcode\":\" 4006381333931 \"}"))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.barcode").value(valid))
				.andReturn().getResponse().getContentAsString(), "$._id");

		// scan-to-find
		mvc.perform(get("/api/vendor/products/barcode/" + valid).header("Authorization", auth))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("Highlighter"));
		mvc.perform(get("/api/vendor/products/barcode/0000000000000").header("Authorization", auth))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.message").value("No item with this barcode in your shop yet"));

		// one item per code per shop
		mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Other pen\",\"price\":10,\"barcode\":\"" + valid + "\"}"))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.message").value("\"Highlighter\" already uses this barcode"));
		// re-saving the same item with its own code is fine
		mvc.perform(put("/api/vendor/products/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"barcode\":\"" + valid + "\",\"price\":42}"))
				.andExpect(status().isOk());

		// typo in a retail code (wrong check digit) and junk characters
		mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Typo\",\"price\":1,\"barcode\":\"4006381333932\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("This barcode looks mistyped: its last digit doesn't match. Please scan it again"));
		mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Junk\",\"price\":1,\"barcode\":\"ab$c\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Barcode can only have letters, numbers and dashes (4-32 characters)"));

		// shop's own (non-retail) codes are allowed, and "" clears the code
		mvc.perform(put("/api/vendor/products/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"barcode\":\"shop-0001\"}"))
				.andExpect(jsonPath("$.barcode").value("SHOP-0001"));
		mvc.perform(put("/api/vendor/products/" + id).header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"barcode\":\"\"}"))
				.andExpect(jsonPath("$.barcode").doesNotExist());

		// another shop can use the same code for its own item, and can't see this shop's
		String other = "Bearer " + registerShop("barcode.other@example.com");
		mvc.perform(post("/api/vendor/products").header("Authorization", other).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Their highlighter\",\"price\":45,\"barcode\":\"" + valid + "\"}"))
				.andExpect(status().isCreated());
		mvc.perform(get("/api/vendor/products/barcode/SHOP-0001").header("Authorization", other))
				.andExpect(status().isNotFound());
	}

	@Test
	void barcodeLookupIsOwnerOnlyAndExplainsMisses() throws Exception {
		mvc.perform(get("/api/vendor/barcode-lookup/4006381333931")).andExpect(status().isUnauthorized());
		String auth = "Bearer " + registerShop("lookup.owner@example.com");
		mvc.perform(get("/api/vendor/barcode-lookup/4006381333931").header("Authorization", auth))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.message").value("We don't know this product yet. Type its name once and it's saved for next time"));
		mvc.perform(get("/api/vendor/barcode-lookup/SHOP-1").header("Authorization", auth))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.message").value("Only product barcodes (8-14 digits) can be looked up. Type the item name instead"));
		mvc.perform(get("/api/vendor/barcode-lookup/4006381333932").header("Authorization", auth))
				.andExpect(status().isBadRequest());
	}

	private org.springframework.test.web.servlet.ResultActions register(String json) throws Exception {
		return mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(json));
	}

	private static String signup(String overrides) {
		// a valid registration, with some fields replaced
		String base = """
				"ownerName":"Asha Rao","email":"asha%d@example.com","password":"secret12","acceptTerms":true,"shopName":"Asha Stores",
				"phone":"9876543210","address":"12 MG Road, Indiranagar","lat":12.97,"lng":77.64""".formatted(System.nanoTime());
		return "{" + base + (overrides.isEmpty() ? "" : "," + overrides) + "}";
	}

	@Test
	void registrationRejectsBadPhoneEmailPasswordAndNames() throws Exception {
		String phoneMsg = "Enter a valid 10-digit mobile number starting with 6, 7, 8 or 9 (or a landline with STD code, e.g. 080 2345 6789)";
		for (String bad : new String[] { "1234567890", "0000000000", "9999999999", "98765", "+1 415 555 0101", "98765abcde" }) {
			register(signup("\"phone\":\"" + bad + "\"")).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.message").value(phoneMsg));
		}
		for (String bad : new String[] { "asha@", "asha@gmail", "asha@@gmail.com", "asha..rao@gmail.com", "asha rao@gmail.com", "@gmail.com", "asha@gmail.c" }) {
			register(signup("\"email\":\"" + bad + "\"")).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.message").value("Enter a valid email, like name@gmail.com"));
		}
		for (String bad : new String[] { "short1", "onlyletters", "12345678" }) {
			register(signup("\"password\":\"" + bad + "\"")).andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.message").value("Password must be 8-72 characters with at least one letter and one number"));
		}
		register(signup("\"ownerName\":\"12345\"")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Enter your name using letters (2-80 characters)"));
		register(signup("\"shopName\":\" a \"")).andExpect(status().isBadRequest());
		register(signup("\"address\":\"12\"")).andExpect(status().isBadRequest());
		register(signup("\"lat\":40.71,\"lng\":-74.0")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Shop location must be in India"));
		register(signup("\"alternatePhone\":\"+91 98765 43210\"")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Alternate phone must be different from the main phone"));
		register(signup("\"minOrderAmount\":12.345")).andExpect(status().isBadRequest());
	}

	@Test
	void phoneAndEmailAreCleanedUp() throws Exception {
		String email = "  Priya.Shop" + System.nanoTime() + "@Gmail.COM ";
		register("""
				{"ownerName":"  Priya   Nair ","email":"%s","password":"secret12","acceptTerms":true,"shopName":"Priya Mart",
				 "phone":"+91 98765-43211","alternatePhone":"080 2345 6789","address":"5 Church Street","lat":12.97,"lng":77.60}"""
				.formatted(email))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.shop.phone").value("9876543211"))
				.andExpect(jsonPath("$.shop.alternatePhone").value("08023456789"))
				.andExpect(jsonPath("$.shop.email").value(email.trim().toLowerCase()))
				.andExpect(jsonPath("$.shop.ownerName").value("Priya Nair"));
		register(signup("\"ownerName\":\"प्रिया शर्मा\"")).andExpect(status().isCreated());
		// leading 0 and 91 prefixes on mobiles are fine too
		register(signup("\"phone\":\"09876543212\"")).andExpect(status().isCreated()).andExpect(jsonPath("$.shop.phone").value("9876543212"));
		register(signup("\"phone\":\"919876543213\"")).andExpect(status().isCreated()).andExpect(jsonPath("$.shop.phone").value("9876543213"));
	}

	@Test
	void loginNeedsBothFieldsAndItemsAreChecked() throws Exception {
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"\",\"password\":\"x\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Enter your email"));
		String auth = "Bearer " + registerShop("items.rules@example.com");
		mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\" x \",\"price\":10}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Item name must be 2-150 characters"));
		mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Rice\",\"price\":10.555}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Price can have at most 2 decimal places"));
		mvc.perform(post("/api/vendor/products").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Gold\",\"price\":5000000}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Price can be at most ₹10,00,000"));
	}

	private String login(String email, String password) throws Exception {
		return JsonPath.read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
	}

	@Test
	void accountLocksAfterTooManyWrongPasswords() throws Exception {
		registerShop("lockout.owner@example.com");
		for (int i = 0; i < 10; i++) {
			// each attempt from a different IP: the per-account limit still applies
			final int n = i;
			mvc.perform(post("/api/auth/login").with(r -> { r.setRemoteAddr("10.1.0." + n); return r; })
					.contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"lockout.owner@example.com\",\"password\":\"wrong1234\"}"))
					.andExpect(status().isUnauthorized());
		}
		// even the right password is refused while locked
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"lockout.owner@example.com\",\"password\":\"secret12\"}"))
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.message", org.hamcrest.Matchers.startsWith("Too many wrong passwords for this account")));
		// other accounts are unaffected
		login("shop3@demo.local", "demo1234");
	}

	@Test
	void logoutEverywhereAndPasswordChangeInvalidateOldTokens() throws Exception {
		String first = registerShop("sessions.owner@example.com");
		String second = login("sessions.owner@example.com", "secret12");

		String fresh = JsonPath.read(mvc.perform(post("/api/vendor/logout-all").header("Authorization", "Bearer " + first))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
		mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer " + first)).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.message").value("Session expired, please login again"));
		mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer " + second)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer " + fresh)).andExpect(status().isOk());

		// change password: checks, then signs out everything else
		String pw = "/api/vendor/password";
		mvc.perform(put(pw).header("Authorization", "Bearer " + fresh).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"nope12345\",\"newPassword\":\"newpass123\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Current password is incorrect"));
		mvc.perform(put(pw).header("Authorization", "Bearer " + fresh).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"secret12\",\"newPassword\":\"weak\"}"))
				.andExpect(status().isBadRequest());
		mvc.perform(put(pw).header("Authorization", "Bearer " + fresh).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"secret12\",\"newPassword\":\"secret12\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("New password must be different from the current one"));
		String afterChange = JsonPath.read(mvc.perform(put(pw).header("Authorization", "Bearer " + fresh).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"secret12\",\"newPassword\":\"newpass123\"}"))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString(), "$.token");
		mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer " + fresh)).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/vendor/shop").header("Authorization", "Bearer " + afterChange)).andExpect(status().isOk());
		login("sessions.owner@example.com", "newpass123");
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"sessions.owner@example.com\",\"password\":\"secret12\"}"))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void signupNeedsConsentToTheTerms() throws Exception {
		String noConsent = signup("").replace("\"acceptTerms\":true,", "");
		register(noConsent).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("Terms of Use and Privacy Policy")));
		register(signup("\"acceptTerms\":false")).andExpect(status().isBadRequest());
		Integer saved = jdbc.queryForObject("SELECT count(*) FROM shops WHERE terms_accepted_at IS NOT NULL AND terms_version = ?",
				Integer.class, com.localkart.auth.Legal.TERMS_VERSION);
		org.assertj.core.api.Assertions.assertThat(saved).isPositive();
	}

	@Test
	void ownerCanDeleteTheirShopWithPassword() throws Exception {
		String token = "Bearer " + registerShop("delete.me@example.com");
		mvc.perform(post("/api/vendor/products").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Rice 1kg\",\"price\":60}")).andExpect(status().isCreated());
		String del = "/api/vendor/account/delete";
		mvc.perform(post(del).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"secret12\"}"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post(del).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"\"}"))
				.andExpect(status().isBadRequest());
		mvc.perform(post(del).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"wrong1234\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Password is incorrect"));
		mvc.perform(post(del).header("Authorization", token).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"secret12\"}"))
				.andExpect(status().isNoContent());
		// gone: the token stops working, the email can't log in, and items went with the shop
		mvc.perform(get("/api/vendor/shop").header("Authorization", token)).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"delete.me@example.com\",\"password\":\"secret12\"}")).andExpect(status().isUnauthorized());
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM products p LEFT JOIN shops s ON s.id = p.shop_id WHERE s.id IS NULL", Integer.class)).isZero();
	}

	/** Runs the start-up admin step as the server would with these SUPER_ADMIN_* settings. */
	private void bootstrapAdmin(String email, String password, boolean reset) {
		var bootstrap = new com.localkart.admin.AdminBootstrap(adminRepo, passwordEncoder, auditService, email, password, "Reset Test", reset);
		new org.springframework.transaction.support.TransactionTemplate(txManager).executeWithoutResult(t -> bootstrap.run(null));
	}

	private org.springframework.test.web.servlet.ResultActions adminLogin(String email, String password) throws Exception {
		return mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}"));
	}

	@Test
	void forgottenSuperAdminPasswordCanBeResetFromServerSettings() throws Exception {
		String email = "reset.test@localkart.test";
		bootstrapAdmin(email, "FirstPass2026", false);
		String oldToken = JsonPath.read(adminLogin(email, "FirstPass2026").andExpect(status().isOk())
				.andReturn().getResponse().getContentAsString(), "$.token");

		// Without the reset flag a different password changes nothing
		bootstrapAdmin(email, "SecondPass2026", false);
		adminLogin(email, "SecondPass2026").andExpect(status().isUnauthorized());

		// A weak password is refused even with the flag
		bootstrapAdmin(email, "short1", true);
		adminLogin(email, "FirstPass2026").andExpect(status().isOk());

		// Reset: new password works, old one and old sessions don't, and it is audited
		bootstrapAdmin(email, "SecondPass2026", true);
		adminLogin(email, "FirstPass2026").andExpect(status().isUnauthorized());
		adminLogin(email, "SecondPass2026").andExpect(status().isOk());
		mvc.perform(get("/api/admin/stats").header("Authorization", "Bearer " + oldToken)).andExpect(status().isUnauthorized());
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM audit_log WHERE action = 'ADMIN_PASSWORD_RESET' AND target_label = ?", Integer.class, email)).isEqualTo(1);

		// Restarting with the flag still set doesn't sign out again or log another reset
		String newToken = JsonPath.read(adminLogin(email, "SecondPass2026").andReturn().getResponse().getContentAsString(), "$.token");
		bootstrapAdmin(email, "SecondPass2026", true);
		mvc.perform(get("/api/admin/stats").header("Authorization", "Bearer " + newToken)).andExpect(status().isOk());
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM audit_log WHERE action = 'ADMIN_PASSWORD_RESET' AND target_label = ?", Integer.class, email)).isEqualTo(1);
	}

	@Test
	void adminCanIssueTemporaryShopPasswordAndOwnerMustChangeIt() throws Exception {
		String email = "forgot.owner@example.com";
		String oldToken = "Bearer " + registerShop(email);
		String shopId = JsonPath.read(mvc.perform(get("/api/vendor/shop").header("Authorization", oldToken))
				.andReturn().getResponse().getContentAsString(), "$._id");
		String reset = "/api/admin/shops/" + shopId + "/reset-password";

		// Owners and anonymous callers can't use it
		mvc.perform(post(reset)).andExpect(status().isUnauthorized());
		mvc.perform(post(reset).header("Authorization", oldToken)).andExpect(status().isForbidden());

		String temp = JsonPath.read(mvc.perform(post(reset).header("Authorization", admin()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.shopName").exists())
				.andReturn().getResponse().getContentAsString(), "$.temporaryPassword");
		org.assertj.core.api.Assertions.assertThat(temp).matches("[a-z2-9]{10}").containsPattern("[a-z]").containsPattern("[2-9]");

		// Old sessions and the old password stop working; the temporary one logs in, flagged
		mvc.perform(get("/api/vendor/shop").header("Authorization", oldToken)).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"secret12\"}")).andExpect(status().isUnauthorized());
		String tempToken = "Bearer " + JsonPath.read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"" + email + "\",\"password\":\"" + temp + "\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.shop.mustChangePassword").value(true))
				.andReturn().getResponse().getContentAsString(), "$.token");

		// Until they choose a password, only reading the shop and changing the password are allowed
		mvc.perform(get("/api/vendor/shop").header("Authorization", tempToken)).andExpect(status().isOk());
		mvc.perform(get("/api/vendor/products").header("Authorization", tempToken))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.code").value("PASSWORD_CHANGE_REQUIRED"));
		String fresh = "Bearer " + JsonPath.read(mvc.perform(put("/api/vendor/password").header("Authorization", tempToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"" + temp + "\",\"newPassword\":\"mynewpass9\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.shop.mustChangePassword").value(false))
				.andReturn().getResponse().getContentAsString(), "$.token");
		mvc.perform(get("/api/vendor/products").header("Authorization", fresh)).andExpect(status().isOk());

		// Customers never see the flag; the reset is audited without the password
		mvc.perform(get("/api/shops/" + shopId)).andExpect(jsonPath("$.mustChangePassword").doesNotExist());
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM audit_log WHERE action = 'SHOP_PASSWORD_RESET' AND target_id = ? AND details NOT LIKE ?",
				Integer.class, shopId, "%" + temp + "%")).isEqualTo(1);
	}

	@Test
	void ownersCanAddManyItemsFromStarterListOrPastedText() throws Exception {
		String auth = "Bearer " + registerShop("bulk.owner@example.com");
		mvc.perform(get("/api/vendor/products/starter").header("Authorization", auth))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.category").value("Grocery"))
				.andExpect(jsonPath("$.items.length()").value(org.hamcrest.Matchers.greaterThan(20)))
				.andExpect(jsonPath("$.categories").value(org.hamcrest.Matchers.hasItem("Pharmacy")));
		mvc.perform(get("/api/vendor/products/starter?category=Hardware").header("Authorization", auth))
				.andExpect(jsonPath("$.items[0].name").exists());

		mvc.perform(post("/api/vendor/products/parse").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"text\":\"Toor dal 1kg - 150\\nBread\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].name").value("Toor dal"))
				.andExpect(jsonPath("$[0].price").value(150))
				.andExpect(jsonPath("$[1].problem").value("No price found"));

		String body = """
				{"items":[{"name":"Toor dal","unit":"1 kg","price":150,"category":"Staples"},
				          {"name":"Sugar","unit":"kg","price":46},
				          {"name":"sugar","unit":"KG","price":47}]}""";
		mvc.perform(post("/api/vendor/products/bulk").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.added").value(2))
				.andExpect(jsonPath("$.skipped[0]").value("sugar"));
		// Sending them again adds nothing new
		mvc.perform(post("/api/vendor/products/bulk").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(jsonPath("$.added").value(0));
		mvc.perform(get("/api/vendor/products").header("Authorization", auth)).andExpect(jsonPath("$.length()").value(2));

		// Every item is still validated, and anonymous callers are refused
		mvc.perform(post("/api/vendor/products/bulk").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"items\":[{\"name\":\"Free\",\"price\":-1}]}")).andExpect(status().isBadRequest());
		mvc.perform(post("/api/vendor/products/bulk").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
				.content("{\"items\":[]}")).andExpect(status().isBadRequest());
		mvc.perform(get("/api/vendor/products/starter")).andExpect(status().isUnauthorized());
	}

	@Test
	void staffCanSetUpAShopForAnOwnerByPhone() throws Exception {
		String setup = """
				{"ownerName":"Ramesh Gupta","email":"Ramesh.Phone@Example.com","shopName":"Gupta General Store","phone":"9876501111",
				 "address":"14 Station Road, Market","lat":13.3010,"lng":77.9010,"category":"Grocery","ownerAgreed":%s,"goLive":true}""";
		mvc.perform(post("/api/admin/shops").contentType(MediaType.APPLICATION_JSON).content(setup.formatted("true"))).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/admin/shops").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON).content(setup.formatted("false")))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("agreed")));

		String res = mvc.perform(post("/api/admin/shops").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON).content(setup.formatted("true")))
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.email").value("ramesh.phone@example.com"))
				.andReturn().getResponse().getContentAsString();
		String shopId = JsonPath.read(res, "$.shopId");
		String temp = JsonPath.read(res, "$.login.temporaryPassword");
		mvc.perform(post("/api/admin/shops").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON).content(setup.formatted("true")))
				.andExpect(status().isConflict());

		// Live straight away for customers
		mvc.perform(get("/api/shops/" + shopId)).andExpect(status().isOk());

		// Owner's first login: must pick a password and confirm the Terms themselves
		String token = "Bearer " + JsonPath.read(mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"ramesh.phone@example.com\",\"password\":\"" + temp + "\"}"))
				.andExpect(jsonPath("$.shop.mustChangePassword").value(true))
				.andExpect(jsonPath("$.shop.termsPending").value(true))
				.andReturn().getResponse().getContentAsString(), "$.token");
		mvc.perform(put("/api/vendor/password").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"" + temp + "\",\"newPassword\":\"ramesh2026\"}"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.message").value("Please accept the Terms of Use and Privacy Policy"));
		mvc.perform(put("/api/vendor/password").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
				.content("{\"currentPassword\":\"" + temp + "\",\"newPassword\":\"ramesh2026\",\"acceptTerms\":true}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.shop.mustChangePassword").value(false))
				.andExpect(jsonPath("$.shop.termsPending").value(false));
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
				"SELECT terms_version FROM shops WHERE id = ?::uuid", String.class, shopId)).isEqualTo(com.localkart.auth.Legal.TERMS_VERSION);
		org.assertj.core.api.Assertions.assertThat(jdbc.queryForObject(
				"SELECT count(*) FROM audit_log WHERE action = 'SHOP_SET_UP' AND target_id = ?", Integer.class, shopId)).isEqualTo(1);
	}

	@Test
	void publicBrowsingIsRateLimitedPerVisitor() throws Exception {
		for (int i = 0; i < 600; i++) {
			mvc.perform(get("/api/meta").with(r -> { r.setRemoteAddr("10.2.0.1"); return r; })).andExpect(status().isOk());
		}
		mvc.perform(get("/api/meta").with(r -> { r.setRemoteAddr("10.2.0.1"); return r; }))
				.andExpect(status().isTooManyRequests())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().exists("Retry-After"));
		// a different visitor is not affected
		mvc.perform(get("/api/meta").with(r -> { r.setRemoteAddr("10.2.0.2"); return r; })).andExpect(status().isOk());
	}

	private org.springframework.test.web.servlet.ResultActions adminPost(String path, String json) throws Exception {
		var req = post(path).header("Authorization", admin());
		if (json != null) req = req.contentType(MediaType.APPLICATION_JSON).content(json);
		return mvc.perform(req);
	}

	private static final String FAR = "lat=13.3000&lng=77.9000"; // where registerPendingShop puts test shops

	@Test
	void newShopsStayHiddenUntilApprovedAndFollowTheReviewFlow() throws Exception {
		String owner = "Bearer " + registerPendingShop("review.flow@example.com");
		String id = shopIdOf(owner.substring(7));

		// pending: invisible to customers everywhere
		mvc.perform(get("/api/shops/nearby?" + FAR + "&q=Insights")).andExpect(jsonPath("$.shops[*]._id", not(hasItem(id))));
		mvc.perform(get("/api/shops/" + id)).andExpect(status().isNotFound());
		event(id, "{\"type\":\"VIEW\"}").andExpect(status().isNotFound());
		mvc.perform(get("/api/vendor/shop").header("Authorization", owner)).andExpect(jsonPath("$.status").value("PENDING"));
		mvc.perform(get("/api/shops/nearby?" + FAR)).andExpect(jsonPath("$.shops[0].status").doesNotExist());

		// reject needs a reason the owner can read
		adminPost("/api/admin/shops/" + id + "/reject", "{}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Give the shop owner a reason for rejecting (at least 5 characters)"));
		adminPost("/api/admin/shops/" + id + "/reject", "{\"reason\":\"Please add a photo of your shop board\"}")
				.andExpect(status().isOk()).andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.reviewedBy").value("root@localkart.test"));
		mvc.perform(get("/api/vendor/shop").header("Authorization", owner))
				.andExpect(jsonPath("$.status").value("REJECTED")).andExpect(jsonPath("$.reviewNote").value("Please add a photo of your shop board"));

		// owner fixes and resubmits
		mvc.perform(post("/api/vendor/shop/resubmit").header("Authorization", owner)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
		mvc.perform(post("/api/vendor/shop/resubmit").header("Authorization", owner)).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.message").value("Your shop is already waiting for review"));

		// approved: now visible
		adminPost("/api/admin/shops/" + id + "/approve", null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("APPROVED"));
		adminPost("/api/admin/shops/" + id + "/approve", null).andExpect(status().isBadRequest());
		mvc.perform(get("/api/shops/nearby?" + FAR)).andExpect(jsonPath("$.shops[*]._id", hasItem(id)));
		mvc.perform(get("/api/shops/" + id)).andExpect(status().isOk());

		// suspended: hidden again, owner can read but not change anything
		adminPost("/api/admin/shops/" + id + "/suspend", "{\"reason\":\"x\"}").andExpect(status().isBadRequest());
		adminPost("/api/admin/shops/" + id + "/suspend", "{\"reason\":\"Customers reported wrong prices\"}")
				.andExpect(jsonPath("$.status").value("SUSPENDED"));
		mvc.perform(get("/api/shops/" + id)).andExpect(status().isNotFound());
		mvc.perform(get("/api/vendor/shop").header("Authorization", owner)).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("SUSPENDED"));
		mvc.perform(post("/api/vendor/products").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Rice\",\"price\":10}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.message", org.hamcrest.Matchers.startsWith("Your shop is suspended")));
		mvc.perform(put("/api/vendor/shop").header("Authorization", owner).contentType(MediaType.APPLICATION_JSON).content("{\"isOpen\":false}"))
				.andExpect(status().isForbidden());

		adminPost("/api/admin/shops/" + id + "/reinstate", null).andExpect(jsonPath("$.status").value("APPROVED"));
		mvc.perform(get("/api/shops/" + id)).andExpect(status().isOk());

		// every step is in the audit log, newest first
		mvc.perform(get("/api/admin/audit?size=5").header("Authorization", admin()))
				.andExpect(jsonPath("$.items[0].action").value("SHOP_REINSTATED"))
				.andExpect(jsonPath("$.items[1].action").value("SHOP_SUSPENDED"))
				.andExpect(jsonPath("$.items[1].details").value("APPROVED -> SUSPENDED: Customers reported wrong prices"))
				.andExpect(jsonPath("$.items[2].action").value("SHOP_APPROVED"));

		// the queue lists pending shops, oldest first, with owner details for staff
		registerPendingShop("queue.one@example.com");
		mvc.perform(get("/api/admin/shops?status=pending&q=queue.one").header("Authorization", admin()))
				.andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].email").value("queue.one@example.com"))
				.andExpect(jsonPath("$.items[0].status").value("PENDING"));
		mvc.perform(get("/api/admin/shops?status=nope").header("Authorization", admin())).andExpect(status().isBadRequest());
	}

	@Test
	void rolesAreEnforcedOnTheServer() throws Exception {
		String owner = "Bearer " + registerShop("roles.owner@example.com");
		mvc.perform(get("/api/admin/stats")).andExpect(status().isUnauthorized());
		mvc.perform(get("/api/admin/stats").header("Authorization", owner)).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.message").value("You don't have access to this"));
		mvc.perform(post("/api/admin/shops/" + shopIdOf(owner.substring(7)) + "/approve").header("Authorization", owner)).andExpect(status().isForbidden());
		mvc.perform(get("/api/vendor/shop").header("Authorization", admin())).andExpect(status().isForbidden());

		// admin login: wrong password, then a normal ADMIN created by the super admin
		mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"root@localkart.test\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized());
		adminPost("/api/admin/admins", "{\"name\":\"Ravi\",\"email\":\"ravi@localkart.test\",\"password\":\"short1\",\"role\":\"ADMIN\"}")
				.andExpect(status().isBadRequest());
		String raviId = JsonPath.read(adminPost("/api/admin/admins", "{\"name\":\"Ravi Kumar\",\"email\":\"Ravi@LocalKart.test\",\"password\":\"RaviPass2026\",\"role\":\"ADMIN\"}")
				.andExpect(status().isCreated()).andExpect(jsonPath("$.email").value("ravi@localkart.test"))
				.andReturn().getResponse().getContentAsString(), "$.id");
		adminPost("/api/admin/admins", "{\"name\":\"Ravi Again\",\"email\":\"ravi@localkart.test\",\"password\":\"RaviPass2026\",\"role\":\"ADMIN\"}")
				.andExpect(status().isConflict());
		String ravi = "Bearer " + JsonPath.read(mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"ravi@localkart.test\",\"password\":\"RaviPass2026\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.admin.role").value("ADMIN"))
				.andReturn().getResponse().getContentAsString(), "$.token");

		// ADMIN can moderate and see stats, but only a SUPER_ADMIN manages staff
		mvc.perform(get("/api/admin/stats").header("Authorization", ravi)).andExpect(status().isOk());
		mvc.perform(get("/api/admin/admins").header("Authorization", ravi)).andExpect(status().isForbidden());

		// deactivating cuts their session immediately; nobody can deactivate themselves
		String rootId = JsonPath.read(mvc.perform(get("/api/admin/me").header("Authorization", admin())).andReturn().getResponse().getContentAsString(), "$.id");
		mvc.perform(put("/api/admin/admins/" + rootId + "/active").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"active\":false}")).andExpect(status().isBadRequest());
		mvc.perform(put("/api/admin/admins/" + raviId + "/active").header("Authorization", admin()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"active\":false}")).andExpect(status().isOk()).andExpect(jsonPath("$.active").value(false));
		mvc.perform(get("/api/admin/stats").header("Authorization", ravi)).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"ravi@localkart.test\",\"password\":\"RaviPass2026\"}")).andExpect(status().isUnauthorized());
	}

	@Test
	void superAdminDashboardShowsAppWideNumbers() throws Exception {
		registerPendingShop("stats.pending@example.com");
		mvc.perform(get("/api/admin/stats").header("Authorization", admin()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.shops.pending", org.hamcrest.Matchers.greaterThanOrEqualTo(1)))
				.andExpect(jsonPath("$.shops.approved", org.hamcrest.Matchers.greaterThanOrEqualTo(6)))
				.andExpect(jsonPath("$.shops.total", org.hamcrest.Matchers.greaterThanOrEqualTo(7)))
				.andExpect(jsonPath("$.newShops.length()").value(30))
				.andExpect(jsonPath("$.byCategory[*].name", hasItem("Grocery")))
				.andExpect(jsonPath("$.activity30d.views", org.hamcrest.Matchers.greaterThan(0)))
				.andExpect(jsonPath("$.activity30d.uniqueVisitors", org.hamcrest.Matchers.greaterThan(0)))
				.andExpect(jsonPath("$.topShops[0].shopName").exists())
				.andExpect(jsonPath("$.admins", org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
	}
}
