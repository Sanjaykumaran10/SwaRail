package dev.swarail.auth;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(name="swarail.api.enabled",havingValue="true",matchIfMissing=true)
@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private final AccountService accounts;
    public AuthController(AccountService accounts) { this.accounts = accounts; }

    @PostMapping("/register")
    @ResponseStatus(HttpStatus.CREATED)
    public AccountService.AuthResponse register(@Valid @RequestBody AccountService.RegisterRequest request) {
        return accounts.register(request);
    }

    @PostMapping("/login")
    public AccountService.AuthResponse login(@Valid @RequestBody AccountService.LoginRequest request) {
        return accounts.login(request);
    }
}
