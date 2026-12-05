package com.railgo.service;

import com.railgo.dto.AuthDto;
import com.railgo.entity.RefreshSession;
import com.railgo.entity.Role;
import com.railgo.entity.User;
import com.railgo.exception.BadRequestException;
import com.railgo.exception.UnauthorizedException;
import com.railgo.repository.RefreshSessionRepository;
import com.railgo.repository.UserRepository;
import com.railgo.security.CustomUserDetails;
import com.railgo.security.JwtTokenProvider;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final AuthenticationManager authenticationManager;
    private final UserRepository userRepository;
    private final RefreshSessionRepository refreshSessionRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider tokenProvider;

    public record AuthResult(AuthDto.AuthResponse response, String refreshToken) {}

    @Transactional
    public AuthResult register(AuthDto.RegisterRequest request) {
        String normalizedEmail = normalizeEmail(request.getEmail());
        String normalizedMobile = normalizeMobile(request.getMobile());

        if (userRepository.existsByEmailIgnoreCase(normalizedEmail)) {
            throw new BadRequestException("Email is already registered");
        }
        if (userRepository.existsByMobile(normalizedMobile)) {
            throw new BadRequestException("Mobile number is already registered");
        }

        LocalDate dob = null;
        if (request.getDateOfBirth() != null && !request.getDateOfBirth().trim().isEmpty()) {
            try {
                dob = LocalDate.parse(request.getDateOfBirth().trim());
            } catch (Exception ex) {
                throw new BadRequestException("Invalid dateOfBirth format; expected YYYY-MM-DD");
            }
        }

        User user = User.builder()
                .name(request.getName().trim())
                .email(normalizedEmail)
                .mobile(normalizedMobile)
                .password(passwordEncoder.encode(request.getPassword()))
                .dateOfBirth(dob)
                .gender(request.getGender() != null ? request.getGender().trim() : null)
                .address(request.getAddress() != null ? request.getAddress().trim() : null)
                .role(Role.ROLE_USER)
                .enabled(true)
                .tokenVersion(0L)
                .build();

        User saved = userRepository.save(user);
        return issueSessionTokens(saved, UUID.randomUUID().toString());
    }

    @Transactional
    public AuthResult login(AuthDto.LoginRequest request) {
        String normalizedEmail = normalizeEmail(request.getEmail());
        Authentication auth = authenticationManager.authenticate(
                new UsernamePasswordAuthenticationToken(normalizedEmail, request.getPassword())
        );

        CustomUserDetails principal = (CustomUserDetails) auth.getPrincipal();
        User user = userRepository.findById(principal.getId())
                .orElseThrow(() -> new UnauthorizedException("Invalid credentials"));

        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new UnauthorizedException("Account is disabled");
        }

        return issueSessionTokens(user, UUID.randomUUID().toString());
    }

    @Transactional(noRollbackFor = UnauthorizedException.class)
    public AuthResult refresh(String refreshToken) {
        if (!StringUtils.hasText(refreshToken)) {
            throw new UnauthorizedException("Refresh session missing");
        }

        Claims claims;
        try {
            claims = tokenProvider.parseRefreshToken(refreshToken);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new UnauthorizedException("Invalid or expired refresh token");
        }

        Long userId = tokenProvider.extractUserId(claims);
        long tokenVersion = tokenProvider.extractTokenVersion(claims);
        String familyId = tokenProvider.extractFamilyId(claims);
        String tokenHash = JwtTokenProvider.sha256Hex(refreshToken);

        RefreshSession session = refreshSessionRepository.findByTokenHash(tokenHash)
                .orElseThrow(() -> new UnauthorizedException("Refresh session not found"));

        LocalDateTime now = LocalDateTime.now();

        if (Boolean.TRUE.equals(session.getRevoked())) {
            log.warn("Refresh token reuse detected for userId={} familyId={}", userId, session.getFamilyId());
            refreshSessionRepository.revokeFamily(session.getFamilyId(), now, "REUSE_DETECTED");
            throw new UnauthorizedException("Refresh token reuse detected; session revoked");
        }

        if (session.getExpiresAt().isBefore(now)) {
            session.setRevoked(true);
            session.setRevokedAt(now);
            session.setRevokedReason("EXPIRED");
            refreshSessionRepository.save(session);
            throw new UnauthorizedException("Refresh token expired");
        }

        User user = session.getUser();
        if (!user.getId().equals(userId) || !Boolean.TRUE.equals(user.getEnabled())) {
            refreshSessionRepository.revokeFamily(session.getFamilyId(), now, "ACCOUNT_DISABLED");
            throw new UnauthorizedException("User account unavailable");
        }

        long currentVersion = user.getTokenVersion() != null ? user.getTokenVersion() : 0L;
        if (!Objects.equals(tokenVersion, currentVersion)) {
            refreshSessionRepository.revokeFamily(session.getFamilyId(), now, "VERSION_MISMATCH");
            throw new UnauthorizedException("Session invalidated");
        }

        // Rotate refresh token within same family
        String newRefreshToken = tokenProvider.generateRefreshToken(user.getId(), currentVersion, familyId);
        String newHash = JwtTokenProvider.sha256Hex(newRefreshToken);

        session.setRevoked(true);
        session.setRevokedAt(now);
        session.setRevokedReason("ROTATED");
        session.setReplacedByHash(newHash);
        session.setLastUsedAt(now);
        refreshSessionRepository.save(session);

        RefreshSession rotatedSession = RefreshSession.builder()
                .sessionId(UUID.randomUUID().toString())
                .user(user)
                .familyId(familyId)
                .tokenHash(newHash)
                .expiresAt(now.plus(Duration.ofMillis(tokenProvider.getRefreshExpirationMs())))
                .revoked(false)
                .createdAt(now)
                .build();
        refreshSessionRepository.save(rotatedSession);

        String accessToken = tokenProvider.generateAccessToken(
                user.getId(),
                user.getEmail(),
                List.of(user.getRole().name()),
                currentVersion,
                familyId
        );

        return new AuthResult(toAuthResponse(user, accessToken), newRefreshToken);
    }

    @Transactional
    public void logout(String refreshToken, String accessFamilyId) {
        LocalDateTime now = LocalDateTime.now();
        if (StringUtils.hasText(refreshToken)) {
            String hash = JwtTokenProvider.sha256Hex(refreshToken);
            refreshSessionRepository.findByTokenHash(hash).ifPresent(session ->
                    refreshSessionRepository.revokeFamily(session.getFamilyId(), now, "LOGOUT"));
        }
        if (StringUtils.hasText(accessFamilyId)) {
            refreshSessionRepository.revokeFamily(accessFamilyId, now, "LOGOUT");
        }
    }

    @Transactional(readOnly = true)
    public AuthDto.AuthResponse getCurrentUser(Long userId) {
        User user = userRepository.findById(userId)
                .orElseThrow(() -> new UnauthorizedException("User not found"));
        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new UnauthorizedException("Account is disabled");
        }
        return toAuthResponse(user, null);
    }

    private AuthResult issueSessionTokens(User user, String familyId) {
        long tokenVersion = user.getTokenVersion() != null ? user.getTokenVersion() : 0L;
        LocalDateTime now = LocalDateTime.now();

        String accessToken = tokenProvider.generateAccessToken(
                user.getId(),
                user.getEmail(),
                List.of(user.getRole().name()),
                tokenVersion,
                familyId
        );
        String refreshToken = tokenProvider.generateRefreshToken(user.getId(), tokenVersion, familyId);

        RefreshSession session = RefreshSession.builder()
                .sessionId(UUID.randomUUID().toString())
                .user(user)
                .familyId(familyId)
                .tokenHash(JwtTokenProvider.sha256Hex(refreshToken))
                .expiresAt(now.plus(Duration.ofMillis(tokenProvider.getRefreshExpirationMs())))
                .revoked(false)
                .createdAt(now)
                .build();
        refreshSessionRepository.save(session);

        return new AuthResult(toAuthResponse(user, accessToken), refreshToken);
    }

    private AuthDto.AuthResponse toAuthResponse(User user, String accessToken) {
        return AuthDto.AuthResponse.builder()
                .token(accessToken)
                .refreshToken(null)
                .id(user.getId())
                .name(user.getName())
                .email(user.getEmail())
                .mobile(user.getMobile())
                .role(user.getRole().name())
                .build();
    }

    private String normalizeEmail(String email) {
        return email == null ? "" : email.trim().toLowerCase();
    }

    private String normalizeMobile(String mobile) {
        return mobile == null ? "" : mobile.trim();
    }
}
