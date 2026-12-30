package com.msoa.auth;

public record ProfileResponse(
        String id,
        String issuer,
        String subject,
        String fullName,
        String email,
        String address,
        String city,
        String phone,
        String preferredLanguage,
        String updatedAt) {

    public static ProfileResponse from(UserProfile p) {
        return new ProfileResponse(
                p.getId(),
                p.getIssuer(),
                p.getSubject(),
                p.getFullName(),
                p.getEmail(),
                p.getAddress(),
                p.getCity(),
                p.getPhone(),
                p.getPreferredLanguage(),
                p.getUpdatedAt());
    }
}
