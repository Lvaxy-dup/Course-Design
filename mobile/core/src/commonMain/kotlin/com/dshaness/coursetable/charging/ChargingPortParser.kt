package com.dshaness.coursetable.charging

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * 解析来点电旧插口接口（`device/port-list`）的响应：`{"code":0,"data":{"list":[...]}}`。
 *
 * 保守规则（docs/CHARGING.md）：结构不对、业务码非 0、插口数对不上都抛 [ChargingException]，
 * 绝不返回空列表冒充「0 个空闲」；单个插口离线、带异常标志或状态值没见过，记为 [ChargingPortState.Unknown]。
 * 数字字段只认 JSON 整数，字符串 "0"、小数、null 一律不算。
 */
object ChargingPortParser {

    /** 插口异常标志。缺任何一个或非 0，都按未知处理。 */
    val FAULT_FLAGS = listOf(
        "flag_over_load", "flag_no_load", "flag_over_current",
        "flag_over_temperature", "flag_smoke_alarm", "flag_water_immersion",
    )

    fun parse(body: String, device: ChargingDevice): List<ChargingPort> {
        val root = runCatching { Json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            ?: throw ChargingException("来点电返回的不是有效数据")
        val code = root["code"].strictLong() ?: throw ChargingException("来点电返回的数据格式不对")
        // 失败响应里可能带服务端堆栈，只报业务码，不把 message 原样给用户。
        if (code != 0L) throw ChargingException("来点电返回错误（code $code）")
        val list = ((root["data"] as? JsonObject)?.get("list") as? JsonArray)
            ?: throw ChargingException("来点电返回的数据缺少插口列表")
        if (list.isEmpty()) throw ChargingException("来点电没有返回插口")
        val ports = list.map { element ->
            val port = element as? JsonObject ?: throw ChargingException("插口数据格式不对")
            if (port["device_id"].strictLong()?.toString() != device.deviceId) {
                throw ChargingException("返回的插口不属于这台设备")
            }
            val index = port["port_index"].strictLong()?.takeIf { it in 0..Int.MAX_VALUE }?.toInt()
                ?: throw ChargingException("插口编号无效")
            ChargingPort(index, stateOf(port), port["last_active_time"].strictLong()?.takeIf { it > 0 })
        }
        if (ports.distinctBy { it.index }.size != ports.size) throw ChargingException("插口编号重复")
        if (ports.size != device.portCount) {
            throw ChargingException("插口数和登记的不一致（登记 ${device.portCount} 个，返回 ${ports.size} 个）")
        }
        return ports.sortedBy { it.index }
    }

    internal fun stateOf(port: JsonObject): ChargingPortState {
        if (port["online"].strictLong() != 1L) return ChargingPortState.Unknown
        if (FAULT_FLAGS.any { port[it].strictLong() != 0L }) return ChargingPortState.Unknown
        return when (port["charge_status"].strictLong()) {
            0L -> ChargingPortState.Idle
            1L -> ChargingPortState.Charging
            else -> ChargingPortState.Unknown
        }
    }

    private fun JsonElement?.strictLong(): Long? {
        val primitive = this as? JsonPrimitive ?: return null
        if (primitive.isString) return null
        return primitive.content.toLongOrNull()
    }
}
