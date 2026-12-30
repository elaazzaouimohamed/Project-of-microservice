package com.msoa.auth;

import jakarta.validation.constraints.Size;

public record ProfileRequest(
        @Size(max = 120) String fullName,
        @Size(max = 255) String address,
        @Size(max = 120) String city,
        @Size(max = 40) String phone,
        @Size(max = 16) String preferredLanguage) {}
