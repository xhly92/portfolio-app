package com.pfapp.portfolio

import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.format.parsePositiveDecimal
import com.pfapp.portfolio.core.format.parseSignedDecimal
import com.pfapp.portfolio.core.format.sanitizeDecimalInput
import com.pfapp.portfolio.core.format.sanitizeSignedDecimalInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.math.BigDecimal

class MoneyFormatterTest {

    @Test
    fun formatAmount_hasThousandsSeparatorAndTwoDecimals() {
        assertEquals("1,234,567.90", MoneyFormatter.formatAmount(BigDecimal("1234567.895")))
        assertEquals("67,161.71", MoneyFormatter.formatAmount(BigDecimal("67161.71")))
        assertEquals("0.00", MoneyFormatter.formatAmount(BigDecimal.ZERO))
    }

    @Test
    fun formatAmount_negativeTinyValueNormalizesToZero() {
        assertEquals("0.00", MoneyFormatter.formatAmount(BigDecimal("-0.001")))
        assertEquals("0.00", MoneyFormatter.formatAmount(BigDecimal("-0.004")))
    }

    @Test
    fun formatWithSymbol_handlesCurrencyAndSign() {
        assertEquals("$67,161.71", MoneyFormatter.formatWithSymbol(BigDecimal("67161.71"), "USD"))
        assertEquals("¥3,004.00", MoneyFormatter.formatWithSymbol(BigDecimal("3004"), "CNY"))
        assertEquals("+$448.10", MoneyFormatter.formatWithSymbol(BigDecimal("448.10"), "USD", signed = true))
        assertEquals("-$4,320.50", MoneyFormatter.formatWithSymbol(BigDecimal("-4320.5"), "USD", signed = true))
        assertEquals("+¥1,000.00", MoneyFormatter.formatWithSymbol(BigDecimal("1000"), "CNY", signed = true))
        // 正数不带 signed 时不显示 +；0 不显示符号
        assertEquals("$0.00", MoneyFormatter.formatWithSymbol(BigDecimal.ZERO, "USD", signed = true))
        assertEquals("$1,000.00", MoneyFormatter.formatWithSymbol(BigDecimal("1000"), "USD"))
        // 未知币种用代码 + 空格
        assertEquals("HKD 12.00", MoneyFormatter.formatWithSymbol(BigDecimal("12"), "hkd"))
    }

    @Test
    fun formatPct_formatsSignedPercent() {
        assertEquals("42.10%", MoneyFormatter.formatPct(BigDecimal("42.10")))
        assertEquals("-3.45%", MoneyFormatter.formatPct(BigDecimal("-3.45"), signed = true))
        assertEquals("+0.90%", MoneyFormatter.formatPct(BigDecimal("0.9"), signed = true))
        assertEquals("0.00%", MoneyFormatter.formatPct(BigDecimal.ZERO, signed = true))
    }

    @Test
    fun formatQuantity_stripsTrailingZeros() {
        assertEquals("150", MoneyFormatter.formatQuantity(BigDecimal("150.000")))
        assertEquals("38.5", MoneyFormatter.formatQuantity(BigDecimal("38.50")))
        assertEquals("0", MoneyFormatter.formatQuantity(BigDecimal("0.00")))
        assertEquals("12.345678", MoneyFormatter.formatQuantity(BigDecimal("12.345678")))
    }

    @Test
    fun formatFx_usesFourDecimals() {
        assertEquals("7.2440", MoneyFormatter.formatFx(BigDecimal("7.244")))
        assertEquals("7.2400", MoneyFormatter.formatFx(BigDecimal("7.24")))
    }

    @Test
    fun formatContributionPct_twoDecimalsWithSign() {
        assertEquals("+0.12 个点", MoneyFormatter.formatContributionPct(BigDecimal("0.124")))
        assertEquals("-0.05 个点", MoneyFormatter.formatContributionPct(BigDecimal("-0.045")))
        assertEquals("0.00 个点", MoneyFormatter.formatContributionPct(BigDecimal.ZERO))
        assertEquals("0.00 个点", MoneyFormatter.formatContributionPct(BigDecimal("-0.001")))
        assertEquals("+1.01 个点", MoneyFormatter.formatContributionPct(BigDecimal("1.01")))
    }

    @Test
    fun formatTime_nullBecomesDash() {
        assertEquals("—", MoneyFormatter.formatTime(null))
        assertEquals("—", MoneyFormatter.formatDateTime(null))
    }

    @Test
    fun parsePositiveDecimal_acceptsValidInput() {
        assertEquals(BigDecimal("150"), parsePositiveDecimal("150"))
        assertEquals(BigDecimal("0.5"), parsePositiveDecimal("0.5"))
        assertEquals(BigDecimal("12.345678"), parsePositiveDecimal(" 12.345678 "))
        assertEquals(BigDecimal("0.000001"), parsePositiveDecimal("0.000001"))
        assertEquals(BigDecimal("999999999999"), parsePositiveDecimal("999999999999"))
    }

    @Test
    fun parsePositiveDecimal_rejectsInvalidInput() {
        assertNull(parsePositiveDecimal(""))
        assertNull(parsePositiveDecimal("   "))
        assertNull(parsePositiveDecimal("0"))
        assertNull(parsePositiveDecimal("0.000000"))
        assertNull(parsePositiveDecimal("-5"))
        assertNull(parsePositiveDecimal("+5"))
        assertNull(parsePositiveDecimal("abc"))
        assertNull(parsePositiveDecimal("1e3"))
        assertNull(parsePositiveDecimal(".5"))
        assertNull(parsePositiveDecimal("12.3456789")) // 7 位小数
        assertNull(parsePositiveDecimal("1000000000001")) // > 1e12
        assertNull(parsePositiveDecimal("1000000000001.5"))
        assertNull(parsePositiveDecimal("12,345"))
    }

    @Test
    fun parseSignedDecimal_acceptsNegativeAndPositive() {
        assertEquals(BigDecimal("0"), parseSignedDecimal("0"))
        assertEquals(BigDecimal("-120.50"), parseSignedDecimal("-120.50"))
        assertEquals(BigDecimal("88"), parseSignedDecimal("88"))
        assertEquals(BigDecimal("-0.000001"), parseSignedDecimal("-0.000001"))
        assertNull(parseSignedDecimal(""))
        assertNull(parseSignedDecimal("-"))
        assertNull(parseSignedDecimal("--1"))
        assertNull(parseSignedDecimal("1e3"))
        assertNull(parseSignedDecimal("12.3456789"))
        assertNull(parseSignedDecimal("-1000000000001"))
    }

    @Test
    fun sanitizeSignedDecimalInput_keepsOptionalLeadingMinus() {
        assertEquals("-12.3456", sanitizeSignedDecimalInput("-12a.3b4.56"))
        assertEquals("12.3", sanitizeSignedDecimalInput("12.3"))
        assertEquals("-123456789012", sanitizeSignedDecimalInput("-1234567890123"))
        assertEquals("-", sanitizeSignedDecimalInput("-"))
        assertEquals("", sanitizeSignedDecimalInput("abc"))
    }

    @Test
    fun sanitizeDecimalInput_keepsDigitsAndSingleDot() {
        assertEquals("12.3456", sanitizeDecimalInput("12a.3b4.56"))
        assertEquals("", sanitizeDecimalInput("abc"))
        assertEquals("123456789012", sanitizeDecimalInput("1234567890123"))
        assertEquals("1.", sanitizeDecimalInput("1."))
        assertEquals("1.123456", sanitizeDecimalInput("1.1234567890"))
        assertNotNull(parsePositiveDecimal(sanitizeDecimalInput("00150.5")))
    }
}