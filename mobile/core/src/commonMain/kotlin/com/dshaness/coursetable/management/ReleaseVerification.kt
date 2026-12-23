package com.dshaness.coursetable.management

data class ApkIdentity(val packageName: String, val versionCode: Long, val versionName: String, val certificates: List<String>)

object ReleaseVerification {
    fun matches(release: AppRelease, installed: ApkIdentity, candidate: ApkIdentity): Boolean =
        candidate.packageName == installed.packageName && candidate.packageName == release.packageName &&
            candidate.versionCode == release.versionCode.toLong() && candidate.versionCode > installed.versionCode &&
            candidate.versionName == release.versionName && candidate.certificates.size == 1 && installed.certificates.size == 1 &&
            candidate.certificates.single().equals(installed.certificates.single(), ignoreCase = true) &&
            candidate.certificates.single().equals(release.certificate, ignoreCase = true)
}
