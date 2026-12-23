package com.dshaness.coursetable.charging

import com.dshaness.coursetable.net.JwHttpException
import com.dshaness.coursetable.net.JwHttpTransport
import com.dshaness.coursetable.net.createJwHttpTransport
import com.dshaness.coursetable.net.formEncode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.datetime.Clock

/**
 * App 直连充电插口接口，只读：不下单、不支付、不控制设备。
 *
 * 本版本只展示协议格式，使用合成标识和无效示例域名。
 * 不跟随重定向，3xx 和非 2xx 一样按失败处理。
 */
class ChargingClient(
    private val transport: JwHttpTransport,
) {
    // Swift 看不到 Kotlin 默认参数，和 JwProtocolClient 一样另给一个无参构造。
    constructor() : this(createJwHttpTransport())

    suspend fun ports(device: ChargingDevice): List<ChargingPort> {
        val form = listOf(
            "token" to ANONYMOUS_TOKEN,
            "client_id" to "1",
            "app_id" to "dd",
            "device_id" to device.deviceId,
        ).joinToString("&") { (name, value) -> formEncode(name) + "=" + formEncode(value) }
        val response = transport.execute(
            method = "POST",
            url = PORT_LIST_URL,
            headers = listOf(
                "Content-Type" to "application/x-www-form-urlencoded; charset=UTF-8",
                "Accept" to "application/json",
            ),
            body = form.encodeToByteArray(),
            maxBytes = MAX_BYTES,
        )
        if (response.status !in 200..299) throw ChargingException("来点电暂时无法访问（HTTP ${response.status}）")
        if (response.body.size > MAX_BYTES) throw ChargingException("来点电返回的数据过大")
        return ChargingPortParser.parse(response.text, device)
    }

    companion object {
        /** 课程环境不连接商业服务。 */
        const val PORT_LIST_URL = "https://charge.example.invalid/client/1/device/port-list"
        const val ANONYMOUS_TOKEN = "sample"
        const val MAX_BYTES = 512 * 1024
    }
}

/**
 * 按 [locations] 查一遍所有设备并汇总。两端的状态持有者（安卓 ChargingRepository /
 * iOS ChargingCenter）只负责「什么时候刷新」和「把结果给界面」。
 */
class ChargingBoard(
    private val client: ChargingClient,
    private val locations: List<ChargingLocation>,
    private val now: () -> Long,
) {
    constructor() : this(ChargingClient(), ChargingCatalog.locations, { Clock.System.now().toEpochMilliseconds() })

    /** 还没查过时的占位：地点都在，没有插口数据。 */
    fun initial(): ChargingSnapshot =
        ChargingSnapshot(locations.map { location -> ChargingLocationStatus(location, location.devices.map { ChargingDeviceStatus(it) }) })

    /**
     * 每台设备单独成败：一台失败不影响别的地点；失败的保留 [previous] 里上一次成功的插口
     * 供界面标「旧数据」，汇总不计入。
     */
    suspend fun refresh(previous: ChargingSnapshot?): ChargingSnapshot {
        val last = previous?.locations.orEmpty().flatMap { it.devices }.associateBy { it.device.key }
        val gate = Semaphore(MAX_PARALLEL)
        val results = coroutineScope {
            locations.flatMap { it.devices }.distinctBy { it.key }
                .map { device -> async { gate.withPermit { fetch(device, last[device.key]) } } }
                .awaitAll()
        }.associateBy { it.device.key }
        return ChargingSnapshot(
            locations = locations.map { location ->
                ChargingLocationStatus(location, location.devices.map { results.getValue(it.key) })
            },
            refreshedAtEpochMs = now(),
        )
    }

    private suspend fun fetch(device: ChargingDevice, previous: ChargingDeviceStatus?): ChargingDeviceStatus = try {
        ChargingDeviceStatus(device, client.ports(device), now())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        val reason = when (e) {
            is ChargingException -> e.message.orEmpty()
            is JwHttpException -> "网络不可用，请稍后重试"
            else -> "查询失败，请稍后重试"
        }.ifEmpty { "查询失败，请稍后重试" }
        ChargingDeviceStatus(device, previous?.ports.orEmpty(), previous?.fetchedAtEpochMs ?: 0L, reason)
    }

    companion object {
        /** 自己定的节流，不是平台规范：进页面时距上次刷新超过这么久才自动刷新，手动刷新不受限。 */
        const val AUTO_REFRESH_MS = 60_000L
        private const val MAX_PARALLEL = 4

        fun needsAutoRefresh(snapshot: ChargingSnapshot, nowEpochMs: Long): Boolean =
            snapshot.refreshedAtEpochMs <= 0L || nowEpochMs - snapshot.refreshedAtEpochMs !in 0 until AUTO_REFRESH_MS
    }
}
