package com.dshaness.coursetable.management

import kotlin.test.*

class ReleaseVerificationTest {
    private val cert = "a".repeat(64)
    private val release = AppRelease(43, "0.3.27", "更新", "", "https://download.example/test.apk", "b".repeat(64), 100, "com.example", cert)
    private val installed = ApkIdentity("com.example", 42, "0.3.26", listOf(cert))
    private val candidate = ApkIdentity("com.example", 43, "0.3.27", listOf(cert))
    @Test fun acceptsMatchingUpgrade() { assertTrue(ReleaseVerification.matches(release, installed, candidate)) }
    @Test fun serverCannotAuthorizeAnUnrelatedSigningKey() {
        val other = "c".repeat(64)
        assertFalse(ReleaseVerification.matches(release.copy(certificate = other), installed, candidate.copy(certificates = listOf(other))))
        assertFalse(ReleaseVerification.matches(release, installed, candidate.copy(certificates = emptyList())))
        assertFalse(ReleaseVerification.matches(release, installed, candidate.copy(certificates = listOf(cert, other))))
    }
    @Test fun refusesWrongPackageDowngradeOrMislabelledVersion() {
        assertFalse(ReleaseVerification.matches(release, installed, candidate.copy(packageName = "com.attacker")))
        assertFalse(ReleaseVerification.matches(release, installed.copy(versionCode = 43), candidate))
        assertFalse(ReleaseVerification.matches(release, installed, candidate.copy(versionCode = 44)))
        assertFalse(ReleaseVerification.matches(release, installed, candidate.copy(versionName = "other")))
    }
}
