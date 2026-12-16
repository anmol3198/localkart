package com.localkart.admin;

import com.localkart.auth.RegisterRequest;
import com.localkart.shop.ShopRequest;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Staff setting up a shop for an owner over the phone: the owner's details plus the shop profile, no password. */
@Getter
@Setter
public class ShopSetupRequest extends ShopRequest {

	@NotBlank(message = "Owner name is required")
	@Pattern(regexp = "^(?=.*\\p{L})[\\p{L}\\p{M} .'-]{2,80}$", message = "Enter the owner's name using letters (2-80 characters)")
	private String ownerName;

	@NotBlank(message = "Owner's email is required (it's how they log in)")
	@Size(max = 254, message = "Email is too long")
	@Pattern(regexp = RegisterRequest.EMAIL, message = "Enter a valid email, like name@gmail.com")
	private String email;

	// Primitive, so leaving it out counts as "no".
	@AssertTrue(message = "Confirm the owner agreed to LocalKart's Terms of Use and Privacy Policy")
	private boolean ownerAgreed;

	/** Make it visible to customers straight away (staff have already checked it is real). */
	private boolean goLive = true;

	public void setOwnerName(String ownerName) {
		this.ownerName = ownerName == null ? null : ownerName.trim().replaceAll("\\s+", " ");
	}

	public void setEmail(String email) {
		this.email = email == null ? null : email.trim().toLowerCase(java.util.Locale.ROOT);
	}
}
