package com.moonbird.picturebackend.health;

public enum HealthErrorCategory {
    AUTHENTICATION,
    BILLING,
    RATE_LIMIT,
    TIMEOUT,
    CONNECTION,
    CONFIGURATION,
    UPSTREAM,
    MALFORMED_RESPONSE,
    STALE,
    UNKNOWN
}
