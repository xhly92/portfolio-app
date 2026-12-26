package com.pfapp.portfolio.feature.familyasset

import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * 资产配置对标（v1.25.0）——纯展示层的本地推算，不改数据模型 / 接口：
 * 把现有资产映射成「现金 / 固收 / 权益」三档（现金→现金、固收→稳健固收、投资→权益），
 * 再和几个经典配置模板比一比差距。贵金属与负债不参与对标。
 */
enum class AllocBucket(
    val label: String,
    /** 卡片上的短名（现金 / 固收 / 权益） */
    val short: String,
    val hint: String,
    /** 对应的 FamilyAssetCategory.key，只有展示层映射，不写回数据 */
    val categoryKey: String,
) {
    CASH("活钱现金", "现金", "随时要用的钱", "cash"),
    FIXED("稳健固收", "固收", "定存 / 大额存单 / 债券 / 银行理财（记在「固收」里）", "fixed"),
    EQUITY("权益投资", "权益", "股票 / 权益基金 / 组合（自动同步）", "investment"),
}

/** 一个配置模板：三档目标占比（合计 100） */
data class AllocPreset(
    val id: String,
    val title: String,
    val style: String,
    val ageRange: String,
    val badge: String?,
    val cash: Int,
    val fixed: Int,
    val equity: Int,
) {
    fun target(bucket: AllocBucket): Int = when (bucket) {
        AllocBucket.CASH -> cash
        AllocBucket.FIXED -> fixed
        AllocBucket.EQUITY -> equity
    }

    /** "现金 15% · 固收 35% · 权益 50%" */
    val composition: String get() = "现金 $cash% · 固收 $fixed% · 权益 $equity%"
}

object AllocationPlans {
    val presets: List<AllocPreset> = listOf(
        AllocPreset(
            id = "balanced",
            title = "30-45岁 · 稳健平衡",
            style = "稳健平衡型",
            ageRange = "30-45岁",
            badge = "经典中产推荐",
            cash = 15,
            fixed = 35,
            equity = 50,
        ),
        AllocPreset(
            id = "growth",
            title = "30岁前 · 进取增长",
            style = "进取增长型",
            ageRange = "30岁前",
            badge = null,
            cash = 10,
            fixed = 15,
            equity = 75,
        ),
        AllocPreset(
            id = "steady",
            title = "45岁后 · 保守守成",
            style = "保守守成型",
            ageRange = "45岁后",
            badge = null,
            cash = 20,
            fixed = 55,
            equity = 25,
        ),
        AllocPreset(
            id = "sixty40",
            title = "股债 60/40 经典",
            style = "经典股债平衡",
            ageRange = "通用",
            badge = "全球最常用",
            cash = 0,
            fixed = 40,
            equity = 60,
        ),
    )

    val default: AllocPreset = presets.first()

    fun byId(id: String?): AllocPreset = presets.firstOrNull { it.id == id } ?: default
}

enum class GapState { OVER, UNDER, ON_TARGET }

data class AllocRow(
    val bucket: AllocBucket,
    val currentCny: BigDecimal,
    val currentPct: Double,
    val targetPct: Double,
    val targetCny: BigDecimal,
    /** 目标金额 - 当前金额；正数=还缺这么多，负数=多出这么多 */
    val gapCny: BigDecimal,
    val gapPct: Double,
    val state: GapState,
)

data class AllocResult(
    val base: BigDecimal,
    val rows: List<AllocRow>,
    /** 卡片上的一句话结论 */
    val headline: String,
    /** 详情页「调整方向」的 2~3 条 */
    val advice: List<String>,
    val isEmpty: Boolean,
)

object AllocationCalculator {

    /** 偏离容忍度（百分点）：±5pp 以内算达标 */
    private const val TOLERANCE_PCT = 5.0

    fun compute(summary: FamilyAssetSummary, preset: AllocPreset): AllocResult {
        val cash = summary.category(AllocBucket.CASH.categoryKey)?.value ?: BigDecimal.ZERO
        val fixed = summary.category(AllocBucket.FIXED.categoryKey)?.value ?: BigDecimal.ZERO
        // 投资类以 summary.investmentValue 为准（自动同步的组合金额可能大于分类汇总）
        val equity = summary.investmentValue.max(summary.category(AllocBucket.EQUITY.categoryKey)?.value ?: BigDecimal.ZERO)

        val values = mapOf(AllocBucket.CASH to cash, AllocBucket.FIXED to fixed, AllocBucket.EQUITY to equity)
        val base = values.values.fold(BigDecimal.ZERO) { acc, v -> acc + v }
        if (base.signum() <= 0) {
            return AllocResult(
                base = BigDecimal.ZERO,
                rows = emptyList(),
                headline = "还没有可对标的资产，先记录现金或投资",
                advice = emptyList(),
                isEmpty = true,
            )
        }

        val baseD = base.toDouble()
        val rows = AllocBucket.entries.map { bucket ->
            val current = values.getValue(bucket)
            val currentPct = current.toDouble() / baseD * 100.0
            val targetPct = preset.target(bucket).toDouble()
            val targetCny = base.multiply(BigDecimal(targetPct)).divide(BigDecimal(100), 2, RoundingMode.HALF_UP)
            val gapPct = targetPct - currentPct
            AllocRow(
                bucket = bucket,
                currentCny = current,
                currentPct = currentPct,
                targetPct = targetPct,
                targetCny = targetCny,
                gapCny = targetCny.subtract(current),
                gapPct = gapPct,
                state = when {
                    gapPct > TOLERANCE_PCT -> GapState.UNDER
                    gapPct < -TOLERANCE_PCT -> GapState.OVER
                    else -> GapState.ON_TARGET
                },
            )
        }

        // 结论只讲最需要处理的那一档：按偏离百分点取最大的一档
        val worst = rows.filter { it.state != GapState.ON_TARGET }.maxByOrNull { kotlin.math.abs(it.gapPct) }
        val headline = when (worst?.state) {
            GapState.OVER -> "${worst.bucket.label}偏高 ${formatWan(worst.gapCny.abs())} · 建议分流至${suggestion(worst.bucket)}"
            GapState.UNDER -> "${worst.bucket.label}缺口 ${formatWan(worst.gapCny.abs())} · 建议分批补足"
            else -> "结构与基准基本一致 · 保持现状即可"
        }

        val allOnTarget = rows.all { it.state == GapState.ON_TARGET }
        val advice = buildList {
            rows.filter { it.state == GapState.UNDER }.sortedBy { it.gapPct }.take(2).forEach {
                add("${it.bucket.label}比目标少 ${formatWan(abs(it.gapCny))}：${it.bucket.hint}，可分批补到 ${it.targetPct.fmtPct()}")
            }
            rows.filter { it.state == GapState.OVER }.sortedBy { it.gapPct }.take(2).forEach {
                add("${it.bucket.label}比目标多 ${formatWan(abs(it.gapCny))}：建议分批分流到${suggestion(it.bucket)}，别一次性搬家")
            }
            if (allOnTarget) add("当前三档都在 ±5 个百分点以内，不需要为了「对齐」而频繁调仓")
        }

        return AllocResult(
            base = base,
            rows = rows,
            headline = headline,
            advice = advice,
            isEmpty = false,
        )
    }

    private fun suggestion(bucket: AllocBucket): String = when (bucket) {
        AllocBucket.CASH -> "固收或权益"
        AllocBucket.FIXED -> "权益（分批）或补足现金"
        AllocBucket.EQUITY -> "固收"
    }

    private fun abs(v: BigDecimal): BigDecimal = v.abs()
}

/** 大额用「万」，小额用千分位，例如 ¥49.9万 / ¥8,200 */
fun formatWan(v: BigDecimal): String {
    val a = v.abs()
    val sign = if (v.signum() < 0) "-" else ""
    val wan = a.divide(BigDecimal(10000), 4, RoundingMode.HALF_UP)
    return if (wan >= BigDecimal(1)) {
        val d = wan.setScale(1, RoundingMode.HALF_UP).stripTrailingZeros()
        "$sign¥${d.toPlainString()}万"
    } else {
        "$sign¥${a.setScale(0, RoundingMode.HALF_UP)}"
    }
}

private fun Double.fmtPct(): String {
    val rounded = Math.round(this * 10) / 10.0
    return if (rounded % 1.0 == 0.0) "${rounded.toInt()}%" else "$rounded%"
}

fun Double.toPctText(): String = fmtPct()