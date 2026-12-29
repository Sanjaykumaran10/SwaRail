package dev.swarail.auth;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.Locale;
import java.util.UUID;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AccountService {
    private static final Duration TOKEN_LIFETIME = Duration.ofMinutes(30);

    public record RegisterRequest(@NotBlank @Size(max=80) String name,
                                  @NotBlank @Email @Size(max=254) String email,
                                  @NotBlank @Size(min=8, max=72) String password) {}
    public record LoginRequest(@NotBlank @Email @Size(max=254) String email,
                               @NotBlank @Size(max=72) String password) {}
    public record AuthResponse(String token, String name, String email, long expiresInSeconds) {}
    private record Account(UUID id, String name, String email, String hash) {}

    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwords;
    private final JwtEncoder tokens;
    private final Clock clock;
    private final String dummyHash;

    public AccountService(JdbcTemplate jdbc, PasswordEncoder passwords, JwtEncoder tokens, Clock clock) {
        this.jdbc = jdbc; this.passwords = passwords; this.tokens = tokens; this.clock = clock;
        this.dummyHash = passwords.encode(UUID.randomUUID().toString());
    }

    public AuthResponse register(RegisterRequest request) {
        String email = normalizeEmail(request.email());
        String name = request.name().strip();
        requirePasswordBytes(request.password());
        UUID id = UUID.randomUUID();
        String hash = passwords.encode(request.password());
        try {
            jdbc.update("INSERT INTO passenger_accounts(id,email,display_name,password_hash) VALUES (?,?,?,?)",
                id, email, name, hash);
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "An account with this email already exists.");
        }
        return token(new Account(id, name, email, hash));
    }

    public AuthResponse login(LoginRequest request) {
        String email = normalizeEmail(request.email());
        requirePasswordBytes(request.password());
        var found = jdbc.query("SELECT id, display_name, email, password_hash FROM passenger_accounts WHERE email = ?",
            (rs, n) -> new Account(rs.getObject("id",UUID.class),rs.getString("display_name"),rs.getString("email"),rs.getString("password_hash")), email);
        Account account = found.isEmpty() ? null : found.getFirst();
        boolean matches = passwords.matches(request.password(), account == null ? dummyHash : account.hash());
        if (account == null || !matches)
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid email or password.");
        return token(account);
    }

    private AuthResponse token(Account account) {
        var now = clock.instant();
        var claims = JwtClaimsSet.builder().issuer(SecurityConfig.ISSUER).subject(account.id().toString())
            .issuedAt(now).expiresAt(now.plus(TOKEN_LIFETIME)).build();
        var header = JwsHeader.with(MacAlgorithm.HS256).build();
        String token = tokens.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new AuthResponse(token, account.name(), account.email(), TOKEN_LIFETIME.toSeconds());
    }

    private static String normalizeEmail(String email) { return email.strip().toLowerCase(Locale.ROOT); }

    private static void requirePasswordBytes(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Password must be at most 72 UTF-8 bytes.");
    }
}
