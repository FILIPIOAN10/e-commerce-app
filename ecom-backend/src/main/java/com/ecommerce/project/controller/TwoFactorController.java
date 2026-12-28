package com.ecommerce.project.controller;

import com.ecommerce.project.exception.InvalidCredentialsException;
import com.ecommerce.project.exception.UserNotFoundException;
import com.ecommerce.project.model.User;
import com.ecommerce.project.payload.AuthenticationResult;
import com.ecommerce.project.service.TotpService;
import com.ecommerce.project.service.TwoFactorService;
import com.ecommerce.project.util.AuthUtil;
import com.warrenstrange.googleauth.GoogleAuthenticatorKey;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.Map;
import com.ecommerce.project.payload.request.TwoFactorCodeRequest;
import com.ecommerce.project.payload.request.TwoFactorLoginRequest;
import jakarta.validation.Valid;

@RestController
@RequestMapping("/api/auth")
public class TwoFactorController {

    private final TwoFactorService twoFactorService;
    private final AuthUtil authUtil;
    private final TotpService totpService;

    public TwoFactorController(TwoFactorService twoFactorService, AuthUtil authUtil, TotpService totpService) {
        this.twoFactorService = twoFactorService;
        this.authUtil = authUtil;
        this.totpService = totpService;
    }

    @PostMapping("/enable-2fa")
    public ResponseEntity<String> enable2FA() {
        Long userId = authUtil.loggedInUserId();
        GoogleAuthenticatorKey secret = twoFactorService.generate2FASecret(userId);
        String qrCodeUrl = totpService.getQrCodeUrl(secret, authUtil.loggedInEmail());
        return ResponseEntity.ok(qrCodeUrl);
    }

    @PostMapping("/disable-2fa")
    public ResponseEntity<String> disable2FA(@Valid @RequestBody TwoFactorCodeRequest request) {
        Long userId = authUtil.loggedInUserId();
        twoFactorService.disable2FA(userId, request.code());
        return ResponseEntity.ok("2FA disabled successfully");
    }

    @PostMapping("/verify-2fa")
    public ResponseEntity<String> verify2FA(@RequestParam int code) {
        Long userId = authUtil.loggedInUserId();
        boolean isValid = twoFactorService.validate2FACode(userId, code);
        if (!isValid) {
            return ResponseEntity.badRequest().body("Invalid 2FA code");
        }
        twoFactorService.enable2FA(userId);
        return ResponseEntity.ok("2FA enabled successfully");
    }

    // A read, so a GET: as a POST it was subject to CSRF (it is not one of the
    // pre-session endpoints exempted in WebSecurityConfig) and answered 403
    // whenever the hook fired before anything had materialised the XSRF-TOKEN
    // cookie the interceptor copies into the header.
    @GetMapping("/user/2fa-status")
    public ResponseEntity<?> get2FAStatus() {
        User user = authUtil.loggedInUser();
        if (user != null) {
            return ResponseEntity.ok().body(Map.of("is2faEnabled", user.isTwoFactorEnabled()));
        } else {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                    .body("User not found");
        }
    }

    @PostMapping("/public/verify-2fa-login")
    public ResponseEntity<?> verify2FALogin(@Valid @RequestBody TwoFactorLoginRequest requestBody) {
        try {
            AuthenticationResult result =
                    twoFactorService.complete2FALogin(requestBody.jwtToken(), requestBody.code());
            return ResponseEntity.ok()
                    .header(HttpHeaders.SET_COOKIE, result.getJwtCookie().toString())
                    .header(HttpHeaders.SET_COOKIE, result.getRefreshCookie().toString())
                    .body(result.getResponse());
        } catch (InvalidCredentialsException | UserNotFoundException e) {
            // Narrower than the RuntimeException it replaces, so that
            // AccountLockedException reaches MyGlobalExceptionHandler and
            // answers 429 with {"locked": true} instead of being flattened
            // into the same 401 as a merely wrong code.
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                    .body(Map.of("message", e.getMessage()));
        }
    }
}
