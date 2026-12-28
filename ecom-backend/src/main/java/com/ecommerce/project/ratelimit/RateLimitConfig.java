package com.ecommerce.project.ratelimit;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;
import java.util.Collections;
import java.util.List;

@Configuration
public class RateLimitConfig {

    @Value("${rate.limit.enabled:true}")
    private boolean rateLimitEnabled;

    @Bean
    public List<RateLimitRule> rateLimitRules() {
        if (!rateLimitEnabled) {
            return Collections.emptyList();
        }

        Duration oneMinute = Duration.ofMinutes(1);

        return List.of(
                new RateLimitRule("auth-signin", "POST", "/api/auth/signin", 5, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("auth-signup", "POST", "/api/auth/signup", 3, oneMinute, RateLimitKeyType.IP),

                // The second factor, which had no rule at all and so no cap:
                // findRule() is an allowlist, and an unmatched path is
                // unlimited. Reaching the challenge means the password already
                // passed, so this was the last step between a stolen password
                // and an account — answered by a six-digit number. The IP cap
                // is the outer wall; TwoFactorAttemptService locks the account
                // itself, which is what survives an attacker changing IP.
                new RateLimitRule("verify-2fa-login", "POST", "/api/auth/public/verify-2fa-login", 5, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("verify-2fa-enable", "POST", "/api/auth/verify-2fa", 5, oneMinute, RateLimitKeyType.USER),
                new RateLimitRule("disable-2fa", "POST", "/api/auth/disable-2fa", 5, oneMinute, RateLimitKeyType.USER),
                new RateLimitRule("order-payment", "POST", "/api/order/users/payments/*", 3, oneMinute, RateLimitKeyType.USER),
                new RateLimitRule("product-search", "GET", "/api/public/products/keyword/*", 30, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("product-search-query", "GET", "/api/public/products/search", 30, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("product-list", "GET", "/api/public/products", 100, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("category-products", "GET", "/api/public/categories/*/products", 100, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("cart-add-products", "POST", "/api/carts/products/*/quantity/*", 30, oneMinute, RateLimitKeyType.USER),
                new RateLimitRule("cart-update-quantity", "PUT", "/api/cart/products/*/quantity/*", 30, oneMinute, RateLimitKeyType.USER),
                new RateLimitRule("cart-remove-product", "DELETE", "/api/carts/*/product/*", 30, oneMinute, RateLimitKeyType.USER),

                // Unauthenticated and each one costs something real when repeated.
                // The three mail endpoints send to an address the caller names, so
                // without a cap they are an email cannon pointed at any inbox and a
                // fast way to burn the SMTP quota and the sender reputation.
                new RateLimitRule("forgot-password", "POST", "/api/auth/forgot-password", 3, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("resend-verification", "POST", "/api/auth/resend-verification", 3, oneMinute, RateLimitKeyType.IP),
                new RateLimitRule("contact", "POST", "/api/public/contact", 3, oneMinute, RateLimitKeyType.IP),

                // Guest checkout is permitAll and writes: an address row, an order,
                // stock consumed and coupons redeemed. order-payment covers only the
                // authenticated path, so this was the unmetered way in.
                new RateLimitRule("guest-order", "POST", "/api/public/orders/guest", 5, oneMinute, RateLimitKeyType.IP),

                // Asked again whenever the guest changes the cart or the country.
                new RateLimitRule("guest-order-preview", "POST", "/api/public/orders/guest/preview", 30, oneMinute, RateLimitKeyType.IP),
                // Order numbers are consecutive, so the email is the only secret:
                // this is what stops somebody walking the numbers with one address.
                new RateLimitRule("guest-order-track", "POST", "/api/public/orders/track", 10, oneMinute, RateLimitKeyType.IP),

                // Codes are short and guessable, and the endpoint answers whether
                // one exists. Keyed by user because it requires authentication.
                new RateLimitRule("coupon-validate", "POST", "/api/coupons/validate", 10, oneMinute, RateLimitKeyType.USER),

                // Public, and each miss walks a 3,432-entry map. Generous because
                // filling one address form legitimately fires a handful of these as
                // the customer changes their mind about the state, and the response
                // is cached for a day after that.
                new RateLimitRule("geo-cities", "GET", "/api/public/geo/cities", 60, oneMinute, RateLimitKeyType.IP),

                // Every message is one or more paid model calls. SupportPilot has its
                // own per-customer limit too; this one stops the traffic at the door.
                new RateLimitRule("support-chat", "POST", "/api/support/chat", 20, oneMinute, RateLimitKeyType.USER)
        );
    }
}
