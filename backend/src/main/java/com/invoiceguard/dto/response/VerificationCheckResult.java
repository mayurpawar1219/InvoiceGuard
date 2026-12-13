package com.invoiceguard.dto.response;

public record VerificationCheckResult(
        String checkName,
        String status,
        String detail
) {
    public static VerificationCheckResult passed(String checkName, String detail) {
        return new VerificationCheckResult(checkName, "PASSED", detail);
    }

    public static VerificationCheckResult failed(String checkName, String detail) {
        return new VerificationCheckResult(checkName, "FAILED", detail);
    }

    public static VerificationCheckResult warning(String checkName, String detail) {
        return new VerificationCheckResult(checkName, "WARNING", detail);
    }

    public static VerificationCheckResult notVerifiable(String checkName, String detail) {
        return new VerificationCheckResult(checkName, "NOT_VERIFIABLE", detail);
    }
}
