package com.dshaness.coursetable.charging

/**
 * 校园电动车充电桩（来点电）。
 *
 * 数据来自来点电小程序同一套接口的只读查询，**不是运营商公开规范**；
 * 字段含义见 `docs/CHARGING.md`。这里只放模型和汇总规则，两端共用。
 */

/** 用户能看懂的失败原因（不含响应原文、堆栈或凭据）。 */
class ChargingException(message: String) : Exception(message)

/**
 * 一台充电设备（一张二维码 / 一个控制箱）。
 *
 * [suid] 是二维码末尾的长编号。来点电的 [deviceId] 是详情接口的内部 ID，两者不能互换。
 */
data class ChargingDevice(
    val suid: String,
    val deviceId: String,
    /** 详情接口登记的插口数（`port_count`），查询结果和它对不上按失败处理。 */
    val portCount: Int,
    /** 来点电自己的站点名（`station_name`），只作对照，显示用 [ChargingLocation.name]。 */
    val providerName: String = "",
) {
    /** 来点电内部编号，用于内存缓存与去重。 */
    val key: String get() = deviceId
    /** 二维码编号尾 4 位：同一地点有多台时，靠它对上现场哪个控制箱。 */
    val suidTail: String get() = suid.takeLast(4)
}

/** 一处充电地点。同一地点可能有多台设备，按 [ChargingDevice.deviceId] 去重后汇总。 */
data class ChargingLocation(
    val id: String,
    /** 现场确认的位置名。 */
    val name: String,
    /** 片区（来点电的 `org_name`，或现场确认的区域）。 */
    val area: String = "",
    val devices: List<ChargingDevice>,
)

enum class ChargingPortState {
    /** 平台报告在线、无异常、未充电。不保证现场插口完好或车位空着。 */
    Idle,
    Charging,
    /** 离线、带异常标志、字段缺失或状态值没见过。不计入空闲。 */
    Unknown,
}

data class ChargingPort(
    /** 来点电的 `port_index`，从 0 开始。 */
    val index: Int,
    val state: ChargingPortState,
    /** 插口最近一次上报（`last_active_time`，Unix 秒）；没有就是 null。只展示，不据此判断离线。 */
    val lastActiveEpochSec: Long? = null,
) {
    /** 界面编号。先按 `port_index + 1`，与现场编号核对后再调整。 */
    val number: Int get() = index + 1
}

data class ChargingDeviceStatus(
    val device: ChargingDevice,
    /** 本次成功时是本次结果；本次失败时是上一次成功的结果（可能为空），见 [stale]。 */
    val ports: List<ChargingPort> = emptyList(),
    /** [ports] 是什么时候取到的（本机时间，epoch 毫秒）；0 = 从没成功过。 */
    val fetchedAtEpochMs: Long = 0L,
    /** 本次刷新失败的原因；空串表示本次成功（或还没查过）。 */
    val error: String = "",
) {
    val failed: Boolean get() = error.isNotEmpty()

    /** 本次失败但还留着上一次的插口：界面必须标出旧数据的时间，汇总不计入。 */
    val stale: Boolean get() = failed && ports.isNotEmpty()

    /** 设备最近一次上报：取各插口里最新的 `last_active_time`。 */
    val lastActiveEpochSec: Long? get() = ports.mapNotNull { it.lastActiveEpochSec }.maxOrNull()
}

/**
 * 一处地点的汇总。只数**本次成功**的设备；失败设备单独计数，
 * 不把失败、过期或未知算成「空闲 0」。
 */
data class ChargingLocationStatus(
    val location: ChargingLocation,
    val devices: List<ChargingDeviceStatus>,
) {
    private val freshPorts: List<ChargingPort>
        get() = devices.distinctBy { it.device.key }.filter { !it.failed && it.fetchedAtEpochMs > 0 }.flatMap { it.ports }

    val idleCount: Int get() = freshPorts.count { it.state == ChargingPortState.Idle }
    val chargingCount: Int get() = freshPorts.count { it.state == ChargingPortState.Charging }
    val unknownCount: Int get() = freshPorts.count { it.state == ChargingPortState.Unknown }

    /** 本次成功查到的插口总数（不含失败设备）。 */
    val totalCount: Int get() = freshPorts.size
    val failedDeviceCount: Int get() = devices.distinctBy { it.device.key }.count { it.failed }
    val deviceCount: Int get() = devices.distinctBy { it.device.key }.size

    /** 所有设备都查到了；false 时界面要说明「部分设备查询失败」。 */
    val complete: Boolean get() = devices.isNotEmpty() && devices.all { !it.failed && it.fetchedAtEpochMs > 0 }
}

data class ChargingSnapshot(
    val locations: List<ChargingLocationStatus>,
    /** 最近一次刷新结束的时刻（epoch 毫秒）；0 = 还没刷新过。 */
    val refreshedAtEpochMs: Long = 0L,
) {
    val idleCount: Int get() = locations.sumOf { it.idleCount }

    /** 按片区分组，片区和地点都保持清单顺序；界面每组加一个小标题。 */
    val areas: List<ChargingArea>
        get() = locations.groupBy { it.location.area }.map { (name, list) -> ChargingArea(name, list) }
}

data class ChargingArea(
    /** 片区名；清单里没填就是空串。 */
    val name: String,
    val locations: List<ChargingLocationStatus>,
)
