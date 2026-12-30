package com.msoa.auth;

import jakarta.validation.constraints.*;
import java.util.Locale;

public record RegisterRequest(
        @NotBlank String name,
        @NotBlank @Email String email,
        @NotBlank @Size(max = 72) String password) {

    public RegisterRequest {
        if (name != null) name = name.trim();
        if (email != null) email = email.trim().toLowerCase(Locale.ROOT);
    }
}
