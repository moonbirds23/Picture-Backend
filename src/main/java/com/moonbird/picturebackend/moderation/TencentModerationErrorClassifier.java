package com.moonbird.picturebackend.moderation;

import java.util.Locale;

/** Pure, stable classification of Tencent SDK/HTTP failures. */
public final class TencentModerationErrorClassifier {

    private TencentModerationErrorClassifier() {
    }

    public static ModerationErrorCategory classify(String sdkErrorCode, Integer httpStatus,
                                                    boolean timedOut) {
        if (timedOut) {
            return ModerationErrorCategory.TIMEOUT;
        }
        if (httpStatus != null) {
            if (httpStatus == 401 || httpStatus == 403) {
                return ModerationErrorCategory.AUTHENTICATION;
            }
            if (httpStatus == 402) {
                return ModerationErrorCategory.BILLING;
            }
            if (httpStatus == 429) {
                return ModerationErrorCategory.RATE_LIMIT;
            }
            if (httpStatus >= 500 && httpStatus <= 599) {
                return ModerationErrorCategory.UPSTREAM_SERVER;
            }
        }
        String code = sdkErrorCode == null ? "" : sdkErrorCode.toUpperCase(Locale.ROOT);
        if (code.startsWith("AUTHFAILURE") || code.contains("UNAUTHORIZEDOPERATION")) {
            return ModerationErrorCategory.AUTHENTICATION;
        }
        if (code.contains("BALANCE") || code.contains("ARREARS") || code.contains("BILL")) {
            return ModerationErrorCategory.BILLING;
        }
        if (code.contains("REQUESTLIMIT") || code.contains("RATELIMIT") || code.contains("THROTTL")) {
            return ModerationErrorCategory.RATE_LIMIT;
        }
        if (code.contains("TIMEOUT")) {
            return ModerationErrorCategory.TIMEOUT;
        }
        if (code.startsWith("INTERNALERROR") || code.startsWith("FAILEDOPERATION")) {
            return ModerationErrorCategory.UPSTREAM_SERVER;
        }
        if (code.contains("BIZTYPE") || code.startsWith("INVALIDPARAMETER")) {
            return ModerationErrorCategory.CONFIGURATION;
        }
        return ModerationErrorCategory.UNKNOWN;
    }
}
