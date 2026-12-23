package com.dshaness.coursetable.charging

import com.dshaness.coursetable.net.JwHttpException
import com.dshaness.coursetable.net.JwHttpResponse
import com.dshaness.coursetable.net.JwHttpTransport
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 刷新流程用假传输层验证，不碰真实来点电接口。 */
class ChargingBoardTest {

    private class FakeTransport(var reply: (deviceId: String) -> JwHttpResponse) : JwHttpTransport {
        val forms = mutableListOf<String>()
        val urls = mutableListOf<String>()

        override suspend fun execute(
            method: String,
            url: String,
            headers: List<Pair<String, String>>,
            body: ByteArray?,
            maxBytes: Int,
        ): JwHttpResponse {
            assertEquals("POST", method)
            val form = body!!.decodeToString()
            urls += url
            forms += form
            val deviceId = form.split("&").first { it.startsWith("device_id=") }.substringAfter("=")
            return reply(deviceId)
        }
    }

    private val east = ChargingDevice(suid = "100", deviceId = "11", portCount = 2)
    private val west = ChargingDevice(suid = "200", deviceId = "22", portCount = 2)
    private val locations = listOf(
        ChargingLocation("east", "东区", devices = listOf(east)),
        ChargingLocation("west", "西区", devices = listOf(west)),
    )

    private fun ok(deviceId: String, chargeStatus: String = "0") = JwHttpResponse(
        url = ChargingClient.PORT_LIST_URL,
        status = 200,
        headers = emptyList(),
        body = chargingBody(listOf(
            chargingPortJson(0, deviceId = deviceId, chargeStatus = chargeStatus),
            chargingPortJson(1, deviceId = deviceId, chargeStatus = "1"),
        )).encodeToByteArray(),
    )

    @Test
    fun postsInternalDeviceIdWithAnonymousToken() = runBlocking {
        val transport = FakeTransport { ok(it) }
        ChargingBoard(ChargingClient(transport), locations, now = { 1_000L }).refresh(null)

        assertEquals(setOf(ChargingClient.PORT_LIST_URL), transport.urls.toSet())
        assertEquals(
            setOf("token=sample&client_id=1&app_id=dd&device_id=11", "token=sample&client_id=1&app_id=dd&device_id=22"),
            transport.forms.toSet(),
        )
    }

    @Test
    fun oneDeviceFailingKeepsOthersAndMarksStale() = runBlocking {
        var clock = 1_000L
        val transport = FakeTransport { ok(it) }
        val board = ChargingBoard(ChargingClient(transport), locations, now = { clock })
        val first = board.refresh(null)
        assertEquals(2, first.idleCount)
        assertTrue(first.locations.all { it.complete })

        clock = 90_000L
        transport.reply = { id ->
            if (id == "22") throw JwHttpException("网络不可用：timeout") else ok(id, chargeStatus = "1")
        }
        val second = board.refresh(first)
        val (eastStatus, westStatus) = second.locations

        assertEquals(0, eastStatus.idleCount)
        assertEquals(2, eastStatus.chargingCount)
        assertTrue(eastStatus.complete)

        val westDevice = westStatus.devices.single()
        assertEquals("网络不可用，请稍后重试", westDevice.error)
        assertTrue(westDevice.stale)
        assertEquals(1_000L, westDevice.fetchedAtEpochMs)
        // 旧数据不进汇总，也不显示成 0 空闲 / 0 总数的「成功」
        assertEquals(0, westStatus.totalCount)
        assertEquals(1, westStatus.failedDeviceCount)
        assertFalse(westStatus.complete)
        assertEquals(90_000L, second.refreshedAtEpochMs)
    }

    @Test
    fun httpErrorAndBusinessErrorAreReadable() = runBlocking {
        val transport = FakeTransport { id ->
            if (id == "11") {
                JwHttpResponse(ChargingClient.PORT_LIST_URL, 502, emptyList(), "bad gateway".encodeToByteArray())
            } else {
                JwHttpResponse(ChargingClient.PORT_LIST_URL, 200, emptyList(), "{\"code\":5,\"message\":\"device不存在\"}".encodeToByteArray())
            }
        }
        val snapshot = ChargingBoard(ChargingClient(transport), locations, now = { 1_000L }).refresh(null)

        assertEquals("来点电暂时无法访问（HTTP 502）", snapshot.locations[0].devices.single().error)
        assertEquals("来点电返回错误（code 5）", snapshot.locations[1].devices.single().error)
        assertTrue(snapshot.locations.all { it.devices.single().ports.isEmpty() && !it.devices.single().stale })
    }

    @Test
    fun initialSnapshotHasLocationsButNoData() {
        val initial = ChargingBoard(ChargingClient(FakeTransport { ok(it) }), locations, now = { 0L }).initial()
        assertEquals(listOf("东区", "西区"), initial.locations.map { it.location.name })
        assertEquals(0L, initial.refreshedAtEpochMs)
        assertTrue(initial.locations.none { it.complete })
    }
}
