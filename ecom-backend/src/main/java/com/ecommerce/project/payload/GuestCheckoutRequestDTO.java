package com.ecommerce.project.payload;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@NoArgsConstructor
@AllArgsConstructor
public class GuestCheckoutRequestDTO {

    @NotBlank
    @Email
    private String email;

    @NotNull
    @Valid
    private AddressDTO address;

    @NotBlank
    private String paymentMethod;

    private String pgName;
    private String pgPaymentId;
    private String pgStatus;
    private String pgResponseMessage;

    private List<String> couponCodes;

    /** Presentation currency the guest checked out in; null / blank means the store base (USD). */
    private String currencyCode;

    @NotEmpty
    private List<@Valid CartItemDTO> items;
}
