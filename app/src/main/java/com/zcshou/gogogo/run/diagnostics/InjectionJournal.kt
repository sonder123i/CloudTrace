package com.zcshou.gogogo.run.diagnostics

import android.os.SystemClock

/** 仅当前进程内的最近一次服务记录。不接收坐标、异常消息或原始 Location。 */
class InjectionJournal(private val elapsed: () -> Long) {
    companion object {
        @JvmField val shared = InjectionJournal { SystemClock.elapsedRealtime() }
    }

    enum class Channel(val label: String) { GPS("GPS"), NETWORK("Network") }
    enum class State(val label: String) {
        IDLE("尚未运行"), ACTIVE("服务运行中"), SUSPENDED("写入挂起"), STOPPED("服务已停止")
    }

    data class Stats(
        val ready: Boolean = false,
        val writes: Long = 0,
        val lastWrite: Long? = null,
        val failures: Long = 0,
        val failed: Boolean = false,
        val longestGap: Long = 0,
        val release: String? = null
    )

    data class Event(val elapsedMs: Long, val message: String)
    data class Snapshot(val state: State, val channels: Map<Channel, Stats>, val events: List<Event>)

    private var state = State.IDLE
    private val channels = mutableMapOf<Channel, Stats>()
    private val events = ArrayDeque<Event>()

    private fun record(message: String) {
        if (events.size >= 12) events.removeFirst()
        events.addLast(Event(elapsed(), message))
    }

    @Synchronized fun start() {
        if (state == State.ACTIVE) return
        if (state != State.SUSPENDED) {
            channels.clear()
            events.clear()
        }
        state = State.ACTIVE
        record("定位服务启动")
    }

    @Synchronized fun stop() {
        if (state == State.STOPPED) return
        state = State.STOPPED
        channels.replaceAll { _, stats -> stats.copy(ready = false) }
        record("写入已释放，等待系统通道清理结果")
    }

    @Synchronized fun removed(channel: Channel, success: Boolean) {
        if (state != State.STOPPED) return
        val stats = channels[channel] ?: return
        if (stats.release != null) return
        val result = if (success) "移除调用完成" else "移除未确认（可能已移除）"
        channels[channel] = stats.copy(release = result)
        record("${channel.label} $result")
    }

    @Synchronized fun suspended() {
        state = State.SUSPENDED
        record("写入挂起，等待恢复")
    }

    @Synchronized fun registered(channel: Channel) {
        val previous = channels[channel] ?: Stats()
        channels[channel] = previous.copy(ready = true)
        if (channel == Channel.GPS && state == State.SUSPENDED) {
            state = State.ACTIVE
            record("GPS 已重新注册，等待写入")
        }
    }

    @Synchronized fun written(channel: Channel) {
        if (state != State.ACTIVE) return
        val previous = channels[channel] ?: Stats()
        if (previous.failed) record("${channel.label} 写入恢复")
        val time = elapsed()
        channels[channel] = previous.copy(
            longestGap = maxOf(previous.longestGap, time - (previous.lastWrite ?: time)),
            writes = previous.writes + 1, lastWrite = time, failed = false
        )
    }

    @Synchronized fun failure(channel: Channel, registering: Boolean, error: Exception) {
        if (state == State.STOPPED) return
        val previous = channels[channel] ?: Stats()
        channels[channel] = previous.copy(
            ready = !registering && previous.ready, failures = previous.failures + 1, failed = true
        )
        val kind = when (error) {
            is SecurityException -> "权限异常"
            is IllegalArgumentException -> "参数或通道异常"
            else -> "其他异常"
        }
        val action = if (registering) "注册" else "写入"
        val message = "${channel.label} $action 失败 · $kind"
        if (events.lastOrNull()?.message != message) record(message)
    }

    @Synchronized fun snapshot() = Snapshot(state, channels.toMap(), events.toList().asReversed())
}
