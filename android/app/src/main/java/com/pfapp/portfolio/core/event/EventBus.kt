package com.pfapp.portfolio.core.event

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/** 任意接口返回 401 时由 Repository 触发；MainActivity 收到后跳设置页并提示一次 */
@Singleton
class AuthEventBus @Inject constructor() {
    private val _events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val events: SharedFlow<Unit> = _events.asSharedFlow()

    @Volatile
    private var lastNotifiedAt = 0L

    fun notifyUnauthorized() {
        val now = System.currentTimeMillis()
        if (now - lastNotifiedAt < 2000L) return
        lastNotifiedAt = now
        _events.tryEmit(Unit)
    }
}

/** 设置页刷新全部行情 / 清缓存 / 持仓后台同步完成或失败时广播，首页与体检页收到后静默重拉 */
@Singleton
class DataChangeBus @Inject constructor() {
    private val _events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val events: SharedFlow<Unit> = _events.asSharedFlow()

    /** 后台同步的提示文案（例如「保存失败：网络异常」），由页面用 snackbar 展示 */
    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    /**
     * 行情已刷新（首页下拉 / 盘中轮询 / 资产页下拉）：投资市值与家庭总资产共用同一份本机行情，
     * 任一页刷新完都广播一次，另一页静默重算，保证「投资」与「总资产」同步刷新。
     */
    private val _quoteUpdates = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val quoteUpdates: SharedFlow<Unit> = _quoteUpdates.asSharedFlow()

    fun notifyChanged() {
        _events.tryEmit(Unit)
    }

    fun notifyQuotesUpdated() {
        _quoteUpdates.tryEmit(Unit)
    }

    fun notifyMessage(text: String) {
        _messages.tryEmit(text)
    }
}