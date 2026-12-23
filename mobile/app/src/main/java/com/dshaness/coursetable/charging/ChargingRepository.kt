package com.dshaness.coursetable.charging

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex

/**
 * 充电页的状态。只放内存、不落盘：插口状态是实时的，进程重启后的旧数据没有参考价值。
 * 查询和汇总都在 :core 的 [ChargingBoard]，这里只管「什么时候查」和「同一时刻只查一次」。
 */
class ChargingRepository(private val board: ChargingBoard = ChargingBoard()) {
    data class State(val snapshot: ChargingSnapshot, val busy: Boolean = false)

    private val gate = Mutex()
    private val mutable = MutableStateFlow(State(board.initial()))
    val state: StateFlow<State> = mutable.asStateFlow()

    /** [force] = 手动刷新；自动刷新距上次不到 [ChargingBoard.AUTO_REFRESH_MS] 就跳过。正在查时都跳过。 */
    suspend fun refresh(force: Boolean) {
        if (!force && !ChargingBoard.needsAutoRefresh(mutable.value.snapshot, System.currentTimeMillis())) return
        if (!gate.tryLock()) return
        try {
            mutable.update { it.copy(busy = true) }
            mutable.value = State(board.refresh(mutable.value.snapshot))
        } finally {
            mutable.update { it.copy(busy = false) }
            gate.unlock()
        }
    }
}
