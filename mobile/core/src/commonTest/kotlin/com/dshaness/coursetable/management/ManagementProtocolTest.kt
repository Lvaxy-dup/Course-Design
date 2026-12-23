package com.dshaness.coursetable.management

import kotlin.test.*

class ManagementProtocolTest {
    @Test fun decodesPublishedBackendContract() {
        val raw = """{"schema_version":1,"server_time":1793615512,"policy_revision":1,"policy_ttl_seconds":3600,"update_available":true,"force_update":false,"reason":"","release":{"version_code":43,"version_name":"0.3.27-management-local","notes":"测试说明","title":"联调版本","download_url":"http://127.0.0.1:8788/downloads/test.apk","sha256":"${"a".repeat(64)}","size":9860922,"package":"com.dshaness.coursetable.managementqa","certificate":"${"b".repeat(64)}"},"features":[{"key":"assistant","enabled":false,"message":"维护中"}]}"""
        val result = ManagementProtocol.parseBootstrap(raw)
        assertTrue(result.hasUpdate(42))
        assertEquals("com.dshaness.coursetable.managementqa", result.release?.packageName)
    }
    private val release = AppRelease(42, "test", "更新", "说明", "https://download.example/app.apk", "a".repeat(64), 123, "com.example", "b".repeat(64))
    private fun policy() = AppBootstrap(1, 1000, 1, 3600, true, true, "修复提醒", release)

    @Test fun forceNeverDowngradesOrLocksTargetVersion() {
        assertTrue(policy().mustUpdate(41))
        assertFalse(policy().mustUpdate(42))
        assertFalse(policy().mustUpdate(43))
        assertFalse(policy().copy(release = null).mustUpdate(41))
        assertFalse(policy().copy(reason = "").mustUpdate(41))
        assertFalse(policy().copy(updateAvailable = false).mustUpdate(41))
    }
    @Test fun forcedRulesExpireWithMonotonicClockAndNeverExceedOneHour() {
        assertTrue(policy().isFresh(100, 3599999))
        assertFalse(policy().isFresh(100, 3600100))
        assertFalse(policy().isFresh(100, 99))
        assertFalse(policy().copy(ttlSeconds = Long.MAX_VALUE).isFresh(100, 3600100))
    }
    @Test fun unknownOrMissingFlagsDoNotDisableLocalFeatures() {
        val p = policy().copy(features = listOf(ManagedFeature("charging", false, "接口维护")))
        assertEquals("接口维护", p.maintenanceMessage("charging"))
        assertNull(p.maintenanceMessage("timetable"))
        assertNull(p.maintenanceMessage("assistant"))
    }
    @Test fun announcementsRespectAllTargetingBoundaries() {
        val a = AppAnnouncement(1, "公告", "正文", "info", "stable", 40, 42, 1000, 2000, "published", 999)
        assertTrue(a.visibleAt(1000, 41, "stable"))
        assertFalse(a.visibleAt(999, 41, "stable"))
        assertFalse(a.visibleAt(2000, 41, "stable"))
        assertFalse(a.visibleAt(1500, 39, "stable"))
        assertFalse(a.visibleAt(1500, 43, "stable"))
        assertFalse(a.visibleAt(1500, 41, "beta"))
        assertFalse(a.copy(status = "withdrawn").visibleAt(1500, 41, "stable"))
    }
    @Test fun unknownSchemaIsRejectedAndOptionalFieldsAreForwardCompatible() {
        val raw = """{"schema_version":1,"server_time":1000,"policy_revision":0,"policy_ttl_seconds":3600,"update_available":false,"force_update":false,"future_field":1}"""
        assertNull(ManagementProtocol.parseBootstrap(raw).release)
        assertFails { ManagementProtocol.parseBootstrap(raw.replace("schema_version\":1", "schema_version\":2")) }
    }
}
