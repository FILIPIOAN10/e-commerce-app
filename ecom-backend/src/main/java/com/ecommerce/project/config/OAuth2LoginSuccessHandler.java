package com.ecommerce.project.config;

import com.ecommerce.project.exception.SocialLoginException;
import com.ecommerce.project.model.User;
import com.ecommerce.project.security.jwt.JwtUtils;
import com.ecommerce.project.security.redis.RefreshTokenService;
import com.ecommerce.project.security.services.UserDetailsImpl;
import com.ecommerce.project.service.FrontendUrls;
import com.ecommerce.project.service.SocialIdentity;
import com.ecommerce.project.service.SocialLoginService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/**
 * Turns a finished Google or GitHub login into a session here, on the same terms
 * as a password login: an account with 2FA gets a challenge, not cookies.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class OAuth2LoginSuccessHandler extends SavedRequestAwareAuthenticationSuccessHandler {

    private final SocialLoginService socialLoginService;
    private final JwtUtils jwtUtils;
    private final RefreshTokenService refreshTokenService;
    private final FrontendUrls frontendUrls;

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request,
                                        HttpServletResponse response,
                                        Authentication authentication) throws IOException {
        OAuth2AuthenticationToken token = (OAuth2AuthenticationToken) authentication;
        User user;
        try {
            user = socialLoginService.findOrCreate(SocialIdentity.from(
                    token.getAuthorizedClientRegistrationId(), token.getPrincipal().getAttributes()));
        } catch (SocialLoginException e) {
            log.warn("Refused a social login: {}", e.getMessage());
            response.sendRedirect(frontendUrls.page("/login?error=oauth2"));
            return;
        }

        UserDetailsImpl userDetails = UserDetailsImpl.build(user);
        if (user.isTwoFactorEnabled()) {
            // In the fragment, which browsers keep to themselves: a query parameter
            // would end up in access logs and Referer headers.
            response.sendRedirect(frontendUrls.page("/oauth2/redirect#challenge="
                    + jwtUtils.generateTwoFactorToken(userDetails)));
            return;
        }

        response.addHeader(HttpHeaders.SET_COOKIE, jwtUtils.generateJwtCookie(userDetails).toString());
        response.addHeader(HttpHeaders.SET_COOKIE, refreshTokenService.generateRefreshCookie(
                refreshTokenService.createRefreshToken(user.getUserName())).toString());
        // The SPA routes under /:lang — a bare /oauth2/redirect is read as language
        // "oauth2" and bounced to /en/redirect, a 404, before the page ever loads.
        response.sendRedirect(frontendUrls.page("/oauth2/redirect"));
    }
}
