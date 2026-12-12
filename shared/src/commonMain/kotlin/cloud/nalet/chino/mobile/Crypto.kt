package cloud.nalet.chino.mobile

/**
 * SHA-256 hex digest (lowercase) — feeds the bug-report fingerprint so the
 * server can deduplicate auto-filed error/crash/player reports. Defined as
 * expect/actual because there's no stable common crypto API on KMP yet:
 * platform-native hashing beats pulling a crypto dependency into commonMain
 * for one function.
 */
expect fun sha256Hex(input: String): String
