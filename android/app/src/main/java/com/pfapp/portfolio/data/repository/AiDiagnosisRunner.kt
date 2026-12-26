package com.pfapp.portfolio.data.repository

import android.util.Log
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.domain.model.AiDiagnosisState
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 一次 AI 诊断生成的状态。放在单例里而不是 ViewModel 里，是因为 AI 生成要等大模型
 * 20~120 秒，用户这期间很可能切到别的 Tab、把 App 丢到后台：
 * - ViewModel 绑在 NavBackStackEntry 上，切 Tab 页面被弹出、协程被取消 → OkHttp 取消异常
 *   被当成「网络不可用」，报告也白生成了；
 * - 所以生成动作改由本类在**应用级作用域**里跑，页面只是订阅状态，离开再回来能接着看到进度和结果。
 */
sealed interface AiGeneration {
    data object Idle : AiGeneration
    data class Running(
        val scopeKey: String,
        val portfolioId: String?,
        val startedAt: Long = System.currentTimeMillis(),
    ) : AiGeneration

    data class Done(val scopeKey: String, val state: AiDiagnosisState) : AiGeneration
    data class Failed(val scopeKey: String, val message: String) : AiGeneration
}

@Singleton
class AiDiagnosisRunner @Inject constructor(
    private val portfolioRepository: PortfolioRepository,
    private val dataChangeBus: DataChangeBus,
) {

    /** 应用级作用域：页面销毁、切 Tab、退到后台都不会取消它 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _generation = MutableStateFlow<AiGeneration>(AiGeneration.Idle)
    val generation: StateFlow<AiGeneration> = _generation.asStateFlow()

    private var job: Job? = null

    /**
     * 发起一次生成。同一个范围已经在生成中就返回 false（避免重复点、重复烧大模型时间）；
     * 换了范围（从「全部资产」切到某个组合）则作废上一次。
     */
    fun start(portfolioId: String?, force: Boolean): Boolean {
        val key = scopeKey(portfolioId)
        val current = _generation.value
        if (current is AiGeneration.Running && current.scopeKey == key) return false
        if (current is AiGeneration.Running) job?.cancel()

        _generation.value = AiGeneration.Running(key, portfolioId)
        job = scope.launch {
            var retries = 0
            while (true) {
                try {
                    val state = portfolioRepository.generateAiDiagnosis(portfolioId, force)
                    _generation.value = AiGeneration.Done(key, state)
                    // 报告已落本地库，通知首页 / 资产页等静默重拉
                    dataChangeBus.notifyChanged()
                    return@launch
                } catch (c: CancellationException) {
                    // 主动换范围或进程退出：不算失败，不要把取消当错误弹给用户
                    throw c
                } catch (e: AppError) {
                    Log.w(TAG, "AI 生成失败（第 ${retries + 1} 次）：${e.javaClass.simpleName} ${e.message}", e)
                    // 退到后台被系统短暂冻结 / 断网，一次请求可能直接断；网络类错误自动补两次
                    if (e is AppError.Network && retries < MAX_RETRIES) {
                        retries += 1
                        delay(RETRY_DELAY_MS * retries)
                        continue
                    }
                    _generation.value = AiGeneration.Failed(key, e.userMessage())
                    return@launch
                } catch (e: Exception) {
                    Log.w(TAG, "AI 生成异常：${e.javaClass.simpleName} ${e.message}", e)
                    _generation.value = AiGeneration.Failed(key, "生成失败：${e.message ?: "未知异常"}")
                    return@launch
                }
            }
        }
        return true
    }

    /** 用户关掉错误提示后清空失败态，避免下次进页面又弹一遍 */
    fun clearFailure() {
        if (_generation.value is AiGeneration.Failed) _generation.value = AiGeneration.Idle
    }

    companion object {
        private const val TAG = "AiDiagnosis"
        private const val RETRY_DELAY_MS = 1200L
        private const val MAX_RETRIES = 2

        fun scopeKey(portfolioId: String?): String =
            if (portfolioId == null) "overview" else "portfolio:$portfolioId"
    }
}