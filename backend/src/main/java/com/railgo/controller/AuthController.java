package com.railgo.controller;

import com.railgo.dto.AuthDto;
import com.railgo.security.CustomUserDetails;
import com.railgo.security.JwtAuthenticationFilter;
import com.railgo.security.JwtTokenProvider;
import com.railgo.service.AuthService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
@Tag(name = "Authentication", description = "Endpoints for passenger registration, login, CSRF, and token lifecycle")
public class AuthController {

    public static final String REFRESH_COOKIE_NAME = "railgo_refresh_token";
    public static final String CSRF_COOKIE_NAME = "XSRF-TOKEN";
    public static final String CSRF_HEADER_NAME = "X-XSRF-TOKEN";

    private final AuthService authService;
    private final JwtTokenProvider tokenProvider;

    @Value("${app.auth.cookie-secure:false}")
    private boolean cookieSecure;

    @GetMapping("/csrf")
    @Operation(summary = "Issue double-submit CSRF cookie for cookie-authenticated auth endpoints")
    public ResponseEntity<Map<String, String>> csrf(HttpServletRequest request, HttpServletResponse response) {
        String existing = extractCookie(request, CSRF_COOKIE_NAME);
        String token = StringUtils.hasText(existing) ? existing : UUID.randomUUID().toString();
        addCsrfCookie(response, token);
        return ResponseEntity.ok(Map.of("headerName", CSRF_HEADER_NAME));
    }

    @PostMapping("/register")
    @Operation(summary = "Register a new passenger account")
    public ResponseEntity<AuthDto.AuthResponse> register(
            @Valid @RequestBody AuthDto.RegisterRequest request,
            HttpServletResponse response) {
        AuthService.AuthResult result = authService.register(request);
        setAuthCookies(response, result.refreshToken());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/login")
    @Operation(summary = "Authenticate user credentials and establish session")
    public ResponseEntity<AuthDto.AuthResponse> login(
            @Valid @RequestBody AuthDto.LoginRequest request,
            HttpServletResponse response) {
        AuthService.AuthResult result = authService.login(request);
        setAuthCookies(response, result.refreshToken());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/refresh")
    @Operation(summary = "Rotate HttpOnly refresh cookie and issue a fresh short-lived access token")
    public ResponseEntity<AuthDto.AuthResponse> refresh(
            HttpServletRequest request,
            HttpServletResponse response) {
        verifyCsrf(request);
        String refreshToken = extractCookie(request, REFRESH_COOKIE_NAME);
        AuthService.AuthResult result = authService.refresh(refreshToken);
        setAuthCookies(response, result.refreshToken());
        return ResponseEntity.ok(result.response());
    }

    @PostMapping("/logout")
    @Operation(summary = "Revoke current session family and clear auth cookies")
    public ResponseEntity<Void> logout(HttpServletRequest request, HttpServletResponse response) {
        verifyCsrf(request);
        String refreshToken = extractCookie(request, REFRESH_COOKIE_NAME);
        String accessFamilyId = (String) request.getAttribute(JwtAuthenticationFilter.ATTR_SESSION_FAMILY_ID);
        authService.logout(refreshToken, accessFamilyId);
        clearRefreshCookie(response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/logout-all")
    @Operation(summary = "Revoke all active refresh sessions and invalidate access tokens globally")
    public ResponseEntity<Void> logoutAll(
            @AuthenticationPrincipal CustomUserDetails userDetails,
            HttpServletResponse response) {
        if (userDetails == null) {
            return ResponseEntity.status(401).build();
        }
        authService.logoutAll(userDetails.getId());
        clearRefreshCookie(response);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/forgot-password")
    @Operation(summary = "Issue a hashed single-use password reset token without user enumeration")
    public ResponseEntity<Map<String, String>> forgotPassword(
            @Valid @RequestBody AuthDto.ForgotPasswordRequest request) {
        authService.requestPasswordReset(request.getEmail());
        return ResponseEntity.ok(Map.of(
                "message", "If an account matches that email address, password reset instructions have been issued."
        ));
    }

    @PostMapping("/reset-password")
    @Operation(summary = "Reset password using a single-use hashed token and revoke all sessions")
    public ResponseEntity<Map<String, String>> resetPassword(
            @Valid @RequestBody AuthDto.ResetPasswordRequest request) {
        authService.resetPassword(request.getToken(), request.getNewPassword());
        return ResponseEntity.ok(Map.of("message", "Password has been reset successfully. Please sign in again."));
    }

    @PostMapping("/request-email-verification")
    @Operation(summary = "Issue a single-use email verification token for the signed-in account")
    public ResponseEntity<Map<String, Object>> requestEmailVerification(
            @AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).build();
        }
        boolean issued = authService.requestEmailVerification(userDetails.getId());
        return ResponseEntity.ok(Map.of(
                "issued", issued,
                "message", issued
                        ? "Verification instructions issued."
                        : "Your email address is already verified."
        ));
    }

    @PostMapping("/verify-email")
    @Operation(summary = "Consume single-use email verification token and mark email as verified")
    public ResponseEntity<Map<String, String>> verifyEmail(
            @Valid @RequestBody AuthDto.VerifyEmailRequest request) {
        authService.verifyEmail(request.getToken());
        return ResponseEntity.ok(Map.of("message", "Email address verified successfully."));
    }

    @GetMapping("/me")
    @Operation(summary = "Get current authenticated user info")
    public ResponseEntity<AuthDto.AuthResponse> getCurrentUser(@AuthenticationPrincipal CustomUserDetails userDetails) {
        if (userDetails == null) {
            return ResponseEntity.status(401).build();
        }
        return ResponseEntity.ok(authService.getCurrentUser(userDetails.getId()));
    }

    private void verifyCsrf(HttpServletRequest request) {
        String cookieToken = extractCookie(request, CSRF_COOKIE_NAME);
        String headerToken = request.getHeader(CSRF_HEADER_NAME);
        if (!StringUtils.hasText(cookieToken) || !StringUtils.hasText(headerToken)) {
            throw new AccessDeniedException("Missing CSRF token");
        }
        boolean matches = MessageDigest.isEqual(
                cookieToken.getBytes(StandardCharsets.UTF_8),
                headerToken.getBytes(StandardCharsets.UTF_8)
        );
        if (!matches) {
            throw new AccessDeniedException("Invalid CSRF token");
        }
    }

    private void setAuthCookies(HttpServletResponse response, String refreshToken) {
        ResponseCookie refreshCookie = ResponseCookie.from(REFRESH_COOKIE_NAME, refreshToken)
                .httpOnly(true)
                .secure(cookieSecure)
                .path("/api/auth")
                .sameSite("Lax")
                .maxAge(Duration.ofMillis(tokenProvider.getRefreshExpirationMs()))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, refreshCookie.toString());
        addCsrfCookie(response, UUID.randomUUID().toString());
    }

    private void addCsrfCookie(HttpServletResponse response, String token) {
        ResponseCookie csrfCookie = ResponseCookie.from(CSRF_COOKIE_NAME, token)
                .httpOnly(false)
                .secure(cookieSecure)
                .path("/")
                .sameSite("Lax")
                .maxAge(Duration.ofMillis(tokenProvider.getRefreshExpirationMs()))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, csrfCookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cleared = ResponseCookie.from(REFRESH_COOKIE_NAME, "")
                .httpOnly(true)
                .secure(cookieSecure)
                .path("/api/auth")
                .sameSite("Lax")
                .maxAge(0)
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cleared.toString());
    }

    private String extractCookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return null;
        }
        for (Cookie cookie : cookies) {
            if (name.equals(cookie.getName())) {
                return cookie.getValue();
            }
        }
        return null;
    }
}
