package com.msoa.auth;

import jakarta.persistence.*;
import java.time.Instant;

/**
 * Business profile linked to an identity provider subject (iss, sub),
 * matching the Lab 9 schema where Keycloak owns credentials/roles
 * and auth_db owns shipping coordinates and preferences.
 */
@Entity
@Table(
    name = "user_profiles",
    uniqueConstraints = @UniqueConstraint(name = "uk_profile_iss_sub", columnNames = {"issuer", "subject"})
)
public class UserProfile {

    @Id
    @Column(length = 128)
    private String id;

    @Column(nullable = false, length = 255)
    private String issuer;

    @Column(nullable = false, length = 128)
    private String subject;

    @Column(name = "full_name", nullable = false)
    private String fullName;

    @Column(length = 255)
    private String email;

    @Column(length = 255)
    private String address;

    @Column(length = 120)
    private String city;

    @Column(length = 40)
    private String phone;

    @Column(name = "preferred_language", length = 16)
    private String preferredLanguage;

    @Column(name = "updated_at", nullable = false)
    private String updatedAt;

    protected UserProfile() {}

    public UserProfile(String id, String issuer, String subject, String fullName, String email) {
        this.id = id;
        this.issuer = issuer;
        this.subject = subject;
        this.fullName = fullName;
        this.email = email;
        this.preferredLanguage = "fr";
        this.updatedAt = Instant.now().toString();
    }

    public void update(String fullName, String address, String city, String phone, String preferredLanguage) {
        if (fullName != null && !fullName.isBlank()) this.fullName = fullName.trim();
        if (address != null) this.address = address.trim();
        if (city != null) this.city = city.trim();
        if (phone != null) this.phone = phone.trim();
        if (preferredLanguage != null && !preferredLanguage.isBlank()) {
            this.preferredLanguage = preferredLanguage.trim();
        }
        this.updatedAt = Instant.now().toString();
    }

    public String getId() { return id; }
    public String getIssuer() { return issuer; }
    public String getSubject() { return subject; }
    public String getFullName() { return fullName; }
    public String getEmail() { return email; }
    public String getAddress() { return address; }
    public String getCity() { return city; }
    public String getPhone() { return phone; }
    public String getPreferredLanguage() { return preferredLanguage; }
    public String getUpdatedAt() { return updatedAt; }
}
