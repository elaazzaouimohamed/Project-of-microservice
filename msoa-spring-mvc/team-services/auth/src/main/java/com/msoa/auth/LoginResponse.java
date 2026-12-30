package com.msoa.auth;

public record LoginResponse(UserResponse user, String token) {}