package com.pfapp.portfolio.core.format

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale

/**
 * 金额/数量/百分比格式化（纯函数）。
 * 后端所有数字都是字符串，客户端解析成 BigDecimal 后只做格式化，不做合计/重算。
 */
object MoneyFormatter {

    private fun decimalFormat(): DecimalFormat =
        DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US)).apply {
            roundingMode = RoundingMode.HALF_UP
        }

    fun currencySymbol(currency: String): String = when (currency.uppercase(Locale.ROOT)) {
        "USD" -> "$"
        "CNY" -> "¥"
        else -> currency.uppercase(Locale.ROOT) + " "
    }

    /** 千分位 + 2 位小数，无符号，无币种符号；-0.001 这类舍入为 0 的值统一输出 "0.00" */
    fun formatAmount(v: BigDecimal): String {
        val r = v.setScale(2, RoundingMode.HALF_UP)
        return if (r.signum() == 0) "0.00" else decimalFormat().format(r)
    }

    /** 千分位 + 取整（利息这类估算值不显示小数） */
    fun formatAmountInt(v: BigDecimal): String {
        val r = v.setScale(0, RoundingMode.HALF_UP)
        if (r.signum() == 0) return "0"
        return DecimalFormat("#,##0", DecimalFormatSymbols(Locale.US)).format(r)
    }

    /** 带币种符号；signed=true 时正数显示 "+"；负数始终显示 "-" */
    fun formatWithSymbol(v: BigDecimal, currency: String, signed: Boolean = false): String {
        val rounded = v.setScale(2, RoundingMode.HALF_UP)
        val sign = when {
            rounded.signum() < 0 -> "-"
            rounded.signum() > 0 && signed -> "+"
            else -> ""
        }
        return sign + currencySymbol(currency) + decimalFormat().format(rounded.abs())
    }

    /** 百分比（接口给的是 "42.10" 这种不带 % 的数值） */
    fun formatPct(v: BigDecimal, signed: Boolean = false): String {
        val rounded = v.setScale(2, RoundingMode.HALF_UP)
        val sign = when {
            rounded.signum() < 0 -> "-"
            rounded.signum() > 0 && signed -> "+"
            else -> ""
        }
        return sign + rounded.abs().toPlainString() + "%"
    }

    /** 股数：去掉尾随 0 */
    fun formatQuantity(v: BigDecimal): String = v.stripTrailingZeros().toPlainString()

    /** 汇率：4 位小数 */
    fun formatFx(v: BigDecimal): String = v.setScale(4, RoundingMode.HALF_UP).toPlainString()

    /** 对组合的今日贡献（百分点）：2 位小数带符号，如 "+0.12 个点" / "-0.05 个点" / "0.00 个点" */
    fun formatContributionPct(v: BigDecimal): String {
        val rounded = v.setScale(2, RoundingMode.HALF_UP)
        val sign = when {
            rounded.signum() < 0 -> "-"
            rounded.signum() > 0 -> "+"
            else -> ""
        }
        return sign + rounded.abs().toPlainString() + " 个点"
    }

    /** 时间（HH:mm:ss，本地时区） */
    fun formatTime(instant: java.time.Instant?): String =
        instant?.atZone(java.time.ZoneId.systemDefault())?.toLocalTime()?.withNano(0)?.toString() ?: "—"

    fun formatDateTime(instant: java.time.Instant?): String {
        if (instant == null) return "—"
        val dt = instant.atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        return String.format(Locale.US, "%04d-%02d-%02d %02d:%02d", dt.year, dt.monthValue, dt.dayOfMonth, dt.hour, dt.minute)
    }
}

private const val MAX_AMOUNT = "1000000000000" // 1e12

/** 输入框里的正数：> 0、整数最多 12 位（< 1e12）、小数最多 6 位；非法返回 null */
fun parsePositiveDecimal(raw: String): BigDecimal? {
    val t = raw.trim()
    if (t.isEmpty()) return null
    if (!Regex("^\\d{1,12}(\\.\\d{1,6})?$").matches(t)) return null
    val v = t.toBigDecimalOrNull() ?: return null
    if (v <= BigDecimal.ZERO || v > BigDecimal(MAX_AMOUNT)) return null
    return v
}

/** 输入框里的非负数（成本价允许填 0？按后端契约 avg_cost > 0，所以这里与 parsePositiveDecimal 相同） */
fun parsePositiveDecimalOrNull(raw: String): BigDecimal? = parsePositiveDecimal(raw)

/** 输入框里可正可负的金额：允许前导 "-"；整数最多 12 位、小数最多 6 位；非法 / 空 / 只有 "-" 返回 null */
fun parseSignedDecimal(raw: String): BigDecimal? {
    val t = raw.trim()
    if (t.isEmpty() || t == "-") return null
    if (!Regex("^-?\\d{1,12}(\\.\\d{1,6})?$").matches(t)) return null
    val v = t.toBigDecimalOrNull() ?: return null
    val limit = BigDecimal(MAX_AMOUNT)
    if (v > limit || v < limit.negate()) return null
    return v
}

/** 可负金额的输入过滤：保留可选的负号和数字 / 一个小数点，整数最多 12 位、小数最多 6 位 */
fun sanitizeSignedDecimalInput(raw: String): String {
    val t = raw.trim()
    val negative = t.startsWith("-")
    val body = if (negative) t.substring(1) else t
    val cleaned = sanitizeDecimalInput(body)
    return if (negative) "-$cleaned" else cleaned
}

/** 数字键盘输入过滤：只留数字和一个小数点，整数最多 12 位、小数最多 6 位 */
fun sanitizeDecimalInput(raw: String): String {
    val filtered = raw.filter { it.isDigit() || it == '.' }
    val firstDot = filtered.indexOf('.')
    if (firstDot < 0) return filtered.take(12)
    val intPart = filtered.substring(0, firstDot).take(12)
    val decPart = filtered.substring(firstDot + 1).filter { it.isDigit() }.take(6)
    return "$intPart.$decPart"
}