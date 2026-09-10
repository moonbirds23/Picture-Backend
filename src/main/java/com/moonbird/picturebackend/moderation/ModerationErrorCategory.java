package com.moonbird.picturebackend.moderation;

public enum ModerationErrorCategory {
    AUTHENTICATION,
    BILLING,
    RATE_LIMIT,
    TIMEOUT,
    UPSTREAM_SERVER,
    MALFORMED_RESPONSE,
    CONFIGURATION,
    UNKNOWN
}
