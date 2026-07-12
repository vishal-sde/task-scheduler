package com.scheduler.security;

import com.scheduler.config.AppProperties;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.springframework.stereotype.Service;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.Map;

/**
 * Issues and validates HS256 JWTs. Kept intentionally small — no refresh
 * tokens in Phase 1; we can add rotation + refresh flow later.
 */
@Service
public class JwtService {

    private final AppProperties props;
    private final SecretKey key;

    public JwtService(AppProperties props) {
        this.props = props;
        this.key = Keys.hmacShaKeyFor(props.getJwt().getSecret().getBytes(StandardCharsets.UTF_8));
    }

    public String generate(Long userId, String username, String role) {
        long now = System.currentTimeMillis();
        return Jwts.builder()
                .issuer(props.getJwt().getIssuer())
                .subject(username)
                .claims(Map.of("uid", userId, "role", role))
                .issuedAt(new Date(now))
                .expiration(new Date(now + props.getJwt().getExpirationMs()))
                .signWith(key)
                .compact();
    }

    public Claims parse(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }

    public long expirationMs() {
        return props.getJwt().getExpirationMs();
    }
}
