package com.scheduler.service;

import com.scheduler.dto.AuthDtos.*;
import com.scheduler.entity.User;
import com.scheduler.exception.ApiExceptions;
import com.scheduler.repository.UserRepository;
import com.scheduler.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuthService {

    private final UserRepository userRepo;
    private final PasswordEncoder encoder;
    private final JwtService jwt;

    public AuthService(UserRepository userRepo, PasswordEncoder encoder, JwtService jwt) {
        this.userRepo = userRepo;
        this.encoder = encoder;
        this.jwt = jwt;
    }

    @Transactional
    public AuthResponse register(RegisterRequest req) {
        if (userRepo.existsByUsername(req.username())) {
            throw new ApiExceptions.ConflictException("Username already taken");
        }
        if (userRepo.existsByEmail(req.email())) {
            throw new ApiExceptions.ConflictException("Email already registered");
        }
        User u = User.builder()
                .username(req.username())
                .email(req.email())
                .passwordHash(encoder.encode(req.password()))
                .role("USER")
                .build();
        u = userRepo.save(u);
        return buildResponse(u);
    }

    @Transactional(readOnly = true)
    public AuthResponse login(LoginRequest req) {
        User u = userRepo.findByUsername(req.username())
                .orElseThrow(() -> new org.springframework.security.authentication.BadCredentialsException("bad"));
        if (!encoder.matches(req.password(), u.getPasswordHash())) {
            throw new org.springframework.security.authentication.BadCredentialsException("bad");
        }
        return buildResponse(u);
    }

    private AuthResponse buildResponse(User u) {
        String token = jwt.generate(u.getId(), u.getUsername(), u.getRole());
        return new AuthResponse(token, "Bearer", jwt.expirationMs(),
                new UserView(u.getId(), u.getUsername(), u.getEmail(), u.getRole()));
    }
}
