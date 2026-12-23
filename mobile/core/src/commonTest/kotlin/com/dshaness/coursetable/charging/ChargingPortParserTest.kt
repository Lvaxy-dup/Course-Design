package com.dshaness.coursetable.charging

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** 样本按 2026-10-24 真实响应的字段结构手写，数值是虚构的；不含订单号等字段。 */
internal fun chargingPortJson(
    index: Int,
    deviceId: String = "980029",
    online: String = "1",
    chargeStatus: String = "0",
    flags: Map<String, String> = emptyMap(),
    lastActive: String = "1792846550",
): String {
    val flagJson = ChargingPortParser.FAULT_FLAGS.joinToString(",") { "\"$it\":${flags[it] ?: "0"}" }
    return "{\"id\":${1978271 + index},\"device_id\":$deviceId,\"port_index\":$index,\"online\":$online," +
        "\"charge_status\":$chargeStatus,\"power\":0.0,\"time_consumed\":0,\"last_active_time\":$lastActive,$flagJson}"
}

internal fun chargingBody(ports: List<String>, code: String = "0"): String =
    "{\"code\":$code,\"data\":{\"list\":[${ports.joinToString(",")}]}}"

class ChargingPortParserTest {

    private val device = ChargingDevice(suid = "880000000000029", deviceId = "980029", portCount = 3)

    @Test
    fun parsesIdleAndChargingSortedByIndex() {
        val ports = ChargingPortParser.parse(
            chargingBody(listOf(chargingPortJson(2), chargingPortJson(0, chargeStatus = "1"), chargingPortJson(1))),
            device,
        )
        assertEquals(listOf(0, 1, 2), ports.map { it.index })
        assertEquals(listOf(1, 2, 3), ports.map { it.number })
        assertEquals(
            listOf(ChargingPortState.Charging, ChargingPortState.Idle, ChargingPortState.Idle),
            ports.map { it.state },
        )
        assertEquals(1792846550L, ports.first().lastActiveEpochSec)
    }

    @Test
    fun offlineFaultyOrUnseenStatusIsUnknown() {
        val ports = ChargingPortParser.parse(
            chargingBody(listOf(
                chargingPortJson(0, online = "0"),
                chargingPortJson(1, flags = mapOf("flag_over_temperature" to "1")),
                chargingPortJson(2, chargeStatus = "2"),
            )),
            device,
        )
        assertTrue(ports.all { it.state == ChargingPortState.Unknown })
    }

    @Test
    fun missingFlagOrStringNumberIsUnknownNotIdle() {
        val missingFlag = chargingPortJson(0).replace("\"flag_smoke_alarm\":0,", "")
        val ports = ChargingPortParser.parse(
            chargingBody(listOf(
                missingFlag,
                chargingPortJson(1, chargeStatus = "\"0\""),
                chargingPortJson(2, online = "1.0"),
            )),
            device,
        )
        assertTrue(ports.all { it.state == ChargingPortState.Unknown })
    }

    @Test
    fun businessErrorDoesNotLeakMessage() {
        val error = assertFailsWith<ChargingException> {
            ChargingPortParser.parse("{\"code\":5,\"message\":\"device不存在 at com.example.Stack\"}", device)
        }
        assertEquals("来点电返回错误（code 5）", error.message)
    }

    @Test
    fun brokenOrIncompleteResponsesFailInsteadOfZero() {
        val bodies = listOf(
            "<html>502</html>",
            "{\"code\":\"0\",\"data\":{\"list\":[]}}",
            "{\"code\":0,\"data\":{}}",
            chargingBody(emptyList()),
            chargingBody(listOf(chargingPortJson(0), chargingPortJson(1))),
            chargingBody(listOf(chargingPortJson(0), chargingPortJson(0), chargingPortJson(1))),
            chargingBody(listOf(chargingPortJson(0), chargingPortJson(1), chargingPortJson(2, deviceId = "242043"))),
            chargingBody(listOf(chargingPortJson(0), chargingPortJson(1), chargingPortJson(2).replace("\"port_index\":2", "\"port_index\":-1"))),
        )
        for (body in bodies) {
            assertFailsWith<ChargingException>(body) { ChargingPortParser.parse(body, device) }
        }
    }

    @Test
    fun locationSummarySkipsFailedAndCountsDeviceOnce() {
        val other = ChargingDevice(suid = "1", deviceId = "1", portCount = 2)
        val ports = listOf(
            ChargingPort(0, ChargingPortState.Idle),
            ChargingPort(1, ChargingPortState.Charging),
            ChargingPort(2, ChargingPortState.Unknown),
        )
        val ok = ChargingDeviceStatus(device, ports, fetchedAtEpochMs = 10L)
        val stale = ChargingDeviceStatus(other, listOf(ChargingPort(0, ChargingPortState.Idle)), 5L, error = "网络不可用，请稍后重试")
        val location = ChargingLocation("x", "测试", devices = listOf(device, device, other))
        val status = ChargingLocationStatus(location, listOf(ok, ok, stale))

        assertEquals(1, status.idleCount)
        assertEquals(1, status.chargingCount)
        assertEquals(1, status.unknownCount)
        assertEquals(3, status.totalCount)
        assertEquals(1, status.failedDeviceCount)
        assertFalse(status.complete)
        assertTrue(stale.stale)
    }

    @Test
    fun neverFetchedIsNotComplete() {
        val status = ChargingLocationStatus(
            ChargingLocation("x", "测试", devices = listOf(device)),
            listOf(ChargingDeviceStatus(device)),
        )
        assertEquals(0, status.totalCount)
        assertFalse(status.complete)
    }

    @Test
    fun autoRefreshThrottle() {
        val board = ChargingSnapshot(emptyList(), refreshedAtEpochMs = 100_000L)
        assertTrue(ChargingBoard.needsAutoRefresh(ChargingSnapshot(emptyList()), 100_000L))
        assertFalse(ChargingBoard.needsAutoRefresh(board, 100_000L + ChargingBoard.AUTO_REFRESH_MS - 1))
        assertTrue(ChargingBoard.needsAutoRefresh(board, 100_000L + ChargingBoard.AUTO_REFRESH_MS))
        // 本机时间被往回调：不能卡在「刚刷新过」
        assertTrue(ChargingBoard.needsAutoRefresh(board, 50_000L))
    }

    @Test
    fun catalogIsWellFormed() {
        val devices = ChargingCatalog.locations.flatMap { it.devices }
        assertTrue(ChargingCatalog.locations.isNotEmpty())
        assertEquals(ChargingCatalog.locations.size, ChargingCatalog.locations.map { it.id }.toSet().size)
        assertTrue(ChargingCatalog.locations.all { it.name.isNotBlank() && it.area.isNotBlank() && it.devices.isNotEmpty() })
        // 同一片区要连着写：界面按片区出小标题，隔开写会出两个同名小标题
        val areaOrder = ChargingCatalog.locations.map { it.area }
        val runs = areaOrder.filterIndexed { i, area -> i == 0 || area != areaOrder[i - 1] }
        assertEquals(runs.distinct(), runs)
        assertEquals(devices.size, devices.map { it.suid }.toSet().size)
        assertEquals(devices.size, devices.map { it.key }.toSet().size)
        for (device in devices) {
            assertTrue(device.suid.isNotEmpty() && device.suid.all { it.isDigit() }, device.suid)
            assertTrue(device.deviceId.isNotEmpty() && device.deviceId.all { it.isDigit() }, device.deviceId)
            assertTrue(device.suid != device.deviceId, "来点电 suid 不能当 device_id 用")
            assertTrue(device.portCount > 0)
        }
        assertEquals(21, ChargingCatalog.locations.size)
        assertEquals(37, devices.size)
        assertEquals(444, devices.sumOf { it.portCount })
    }

    @Test
    fun snapshotGroupsByAreaInCatalogOrder() {
        fun location(id: String, area: String, vararg deviceIds: String) = ChargingLocationStatus(
            ChargingLocation(id, id, area, deviceIds.map { ChargingDevice("40100000$it", it, 12) }),
            deviceIds.map { ChargingDeviceStatus(ChargingDevice("40100000$it", it, 12)) },
        )
        val snapshot = ChargingSnapshot(listOf(location("a", "甲", "1"), location("b", "甲", "2", "3", "3"), location("c", "乙", "4")))
        assertEquals(listOf("甲" to listOf("a", "b"), "乙" to listOf("c")), snapshot.areas.map { area -> area.name to area.locations.map { it.location.id } })
        // 同一台设备在清单里重复写了也只算一台
        assertEquals(2, snapshot.locations[1].deviceCount)
        assertEquals("0003", snapshot.locations[1].devices[1].device.suidTail)
    }
}
