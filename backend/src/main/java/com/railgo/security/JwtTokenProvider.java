package com.railgo.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.io.Decoders;
import io.jsonwebtoken.security.Keys;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Date;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    public static final String PURPOSE_ACCESS = "access";
    public static final String PURPOSE_REFRESH = "refresh";

    private static final String COMPROMISED_SECRET_SHA256 =
            "9fab0ff15665dcd15bde8d84f28ca53cae239a751b70520177af6ab98ad008ee";

    private final SecretKey key;
    private final long expirationMs;
    private final long refreshExpirationMs;
    private final String issuer;
    private final String accessAudience;
    private final String refreshAudience;

    public JwtTokenProvider(String secret, long expirationMs, long refreshExpirationMs) {
        this(secret, expirationMs, refreshExpirationMs, "railgo-api", "railgo-client", "railgo-refresh");
    }

    @Autowired
    public JwtTokenProvider(
            @Value("${app.jwt.secret}") String secret,
            @Value("${app.jwt.expiration-ms:900000}") long expirationMs,
            @Value("${app.jwt.refresh-expiration-ms:604800000}") long refreshExpirationMs,
            @Value("${app.jwt.issuer:railgo-api}") String issuer,
            @Value("${app.jwt.access-audience:railgo-client}") String accessAudience,
            @Value("${app.jwt.refresh-audience:railgo-refresh}") String refreshAudience) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("JWT_SECRET must be configured and non-blank");
        }
        if (COMPROMISED_SECRET_SHA256.equals(sha256Hex(secret.trim()))) {
            throw new IllegalStateException("JWT_SECRET matches a previously exposed repository secret; rotate to a new random key");
        }
        byte[] keyBytes = Decoders.BASE64.decode(secret.trim());
        if (keyBytes.length < 32) {
            throw new IllegalStateException("JWT_SECRET must decode to at least 32 bytes (256 bits)");
        }
        this.key = Keys.hmacShaKeyFor(keyBytes);
        this.expirationMs = expirationMs;
        this.refreshExpirationMs = refreshExpirationMs;
        this.issuer = issuer;
        this.accessAudience = accessAudience;
        this.refreshAudience = refreshAudience;
    }

    public String generateAccessToken(Long userId, String email, List<String> roles, long tokenVersion, String familyId) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + expirationMs);

        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuer(issuer)
                .audience().add(accessAudience).and()
                .id(UUID.randomUUID().toString())
                .claim("purpose", PURPOSE_ACCESS)
                .claim("userId", userId)
                .claim("email", email)
                .claim("roles", roles)
                .claim("tv", tokenVersion)
                .claim("fam", familyId)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    public String generateRefreshToken(Long userId, long tokenVersion, String familyId) {
        Date now = new Date();
        Date expiryDate = new Date(now.getTime() + refreshExpirationMs);

        return Jwts.builder()
                .subject(String.valueOf(userId))
                .issuer(issuer)
                .audience().add(refreshAudience).and()
                .id(UUID.randomUUID().toString())
                .claim("purpose", PURPOSE_REFRESH)
                .claim("userId", userId)
                .claim("tv", tokenVersion)
                .claim("fam", familyId)
                .issuedAt(now)
                .expiration(expiryDate)
                .signWith(key)
                .compact();
    }

    public Claims parseAccessToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .requireIssuer(issuer)
                .requireAudience(accessAudience)
                .require("purpose", PURPOSE_ACCESS)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Claims parseRefreshToken(String token) {
        return Jwts.parser()
                .verifyWith(key)
                .requireIssuer(issuer)
                .requireAudience(refreshAudience)
                .require("purpose", PURPOSE_REFRESH)
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    public Long extractUserId(Claims claims) {
        Long claimId = claims.get("userId", Long.class);
        if (claimId != null) {
            return claimId;
        }
        try {
            return Long.parseLong(claims.getSubject());
        } catch (NumberFormatException ex) {
            throw new JwtException("Invalid subject user ID");
        }
    }

    public long extractTokenVersion(Claims claims) {
        Number tv = claims.get("tv", Number.class);
        if (tv == null) {
            throw new JwtException("Missing token version claim");
        }
        return tv.longValue();
    }

    public String extractFamilyId(Claims claims) {
        String fam = claims.get("fam", String.class);
        if (fam == null || fam.isBlank()) {
            throw new JwtException("Missing session family claim");
        }
        return fam;
    }

    public long getRefreshExpirationMs() {
        return refreshExpirationMs;
    }

    public static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
