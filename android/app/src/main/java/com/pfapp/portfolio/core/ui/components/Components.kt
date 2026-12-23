package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.theme.BadgeCnBg
import com.pfapp.portfolio.core.ui.theme.BadgeCnText
import com.pfapp.portfolio.core.ui.theme.BadgeEtfBg
import com.pfapp.portfolio.core.ui.theme.BadgeEtfText
import com.pfapp.portfolio.core.ui.theme.BadgeUsBg
import com.pfapp.portfolio.core.ui.theme.BadgeUsText
import com.pfapp.portfolio.core.ui.theme.BannerCacheBg
import com.pfapp.portfolio.core.ui.theme.BannerCacheText
import com.pfapp.portfolio.core.ui.theme.CardBorder
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.ErrorBg
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.LocalAppColors
import com.pfapp.portfolio.core.ui.theme.LocalPnlColors
import com.pfapp.portfolio.core.ui.theme.OnChipDark
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.SurfaceWhite
import com.pfapp.portfolio.core.ui.theme.TextOnDarkMuted
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import java.math.BigDecimal
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 徽标：ETF 紫 / US 蓝 / CN 橙（与设计稿一致） */
@Composable
fun MarketBadge(assetType: String, market: String, modifier: Modifier = Modifier) {
    val isEtf = assetType.equals("ETF", ignoreCase = true)
    val label: String
    val bg: Color
    val fg: Color
    when {
        isEtf -> {
            label = "ETF"; bg = BadgeEtfBg; fg = BadgeEtfText
        }
        market.equals("US", ignoreCase = true) -> {
            label = "US"; bg = BadgeUsBg; fg = BadgeUsText
        }
        else -> {
            label = "CN"; bg = BadgeCnBg; fg = BadgeCnText
        }
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 3.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/** 带符号百分比文本，按涨跌着色（颜色来自 LocalPnlColors） */
@Composable
fun PnLText(
    value: BigDecimal,
    modifier: Modifier = Modifier,
    text: String = MoneyFormatter.formatPct(value, signed = true),
    fontSize: TextUnit = 15.sp,
    fontWeight: FontWeight = FontWeight.Medium,
    color: Color = LocalPnlColors.current.colorFor(value),
) {
    Text(
        text = text,
        modifier = modifier,
        color = color,
        fontSize = fontSize,
        fontWeight = fontWeight,
        maxLines = 1,
    )
}

/**
 * 盘中同步中 / 休市中 胶囊（v1.19.0 白底版）：
 * 盘中 = 绿点 + 淡绿底 + 淡绿描边 + 深绿文字；
 * 休市 = 浅灰底 + 极淡描边 + 灰字 + 灰点。
 */
@Composable
fun StatusChip(isOpen: Boolean, onDark: Boolean = true, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val bg = if (isOpen) colors.liveDot.copy(alpha = 0.12f) else colors.chipLightBg
    val border = if (isOpen) colors.liveDot.copy(alpha = 0.26f) else colors.cardBorder
    val textColor = if (isOpen) colors.textPrimary else colors.textSecondary
    val dotColor = if (isOpen) colors.liveDot else colors.textTertiary
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(1.dp, border, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color = dotColor)
        Spacer(Modifier.width(5.dp))
        Text(if (isOpen) "盘中同步中" else "休市中", color = textColor, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * 胶囊筛选条里的一枚（v1.19.0 白底 Coolapk 风格）：
 * 选中 = 墨黑胶囊 #111827 + 白字 SemiBold；未选中 = 浅灰底 #F3F4F6 + 灰字（强调绿只留给主按钮和 Dock 选中态）。
 */
@Composable
fun FilterPill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                brush = if (selected) SolidColor(colors.chipDark) else SolidColor(colors.chipLightBg),
                shape = shape,
            )
            .glassEdge(cornerRadius = 999.dp, strength = 0.55f)
            .border(1.dp, Color.Transparent, shape)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) colors.onChipDark else colors.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 分段切换（浅灰底 + 选中深色胶囊） */
@Composable
fun SegmentedTabs(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(colors.chipLightBg)
            .glassEdge(cornerRadius = 999.dp, strength = 0.45f)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) colors.chipDark else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.onChipDark else colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * 通用卡片容器（v1.19.0 纯白 Coolapk 风格）：委托 [LiquidGlassCard]，
 * 20dp 圆角 + 纯白底 + 极淡边框 + 轻投影 + 边缘玻璃高光 / 滑动迎光。
 */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    corner: Dp = 20.dp,
    onClick: (() -> Unit)? = null,
    contentPadding: Dp = 12.dp,
    content: @Composable () -> Unit,
) {
    LiquidGlassCard(
        modifier = modifier.fillMaxWidth(),
        corner = corner,
        contentPadding = contentPadding,
        onClick = onClick,
    ) {
        content()
    }
}

@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(56.dp)
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
            }
        } else {
            Spacer(Modifier.width(8.dp))
        }
        Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier = modifier, style = com.pfapp.portfolio.core.ui.theme.ObsidianType.SectionTitle, color = TextPrimary)
}

@Composable
fun EmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, fontSize = 14.sp, color = TextSecondary, textAlign = TextAlign.Center)
        if (actionText != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            Button(
                onClick = onAction,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = OnChipDark),
            ) { Text(actionText) }
        }
    }
}

/** 顶部黄条/红条提示（缓存数据、部分错误） */
@Composable
fun Banner(message: String, modifier: Modifier = Modifier, isError: Boolean = false, actionText: String? = null, onAction: (() -> Unit)? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (isError) ErrorBg else BannerCacheBg)
            .glassEdge(cornerRadius = 12.dp, strength = 0.5f)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = message,
            color = if (isError) ErrorRed else BannerCacheText,
            fontSize = 12.sp,
            modifier = Modifier.weight(1f),
        )
        if (actionText != null && onAction != null) {
            TextButton(onClick = onAction) { Text(actionText, fontSize = 12.sp) }
        }
    }
}

@Composable
fun ErrorFull(message: String, onRetry: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("加载失败", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary)
        Spacer(Modifier.height(8.dp))
        Text(message, fontSize = 14.sp, color = TextSecondary, textAlign = TextAlign.Center)
        Spacer(Modifier.height(16.dp))
        Button(onClick = onRetry, shape = RoundedCornerShape(50)) { Text("重试") }
    }
}

@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmText: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    danger: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm) {
                Text(confirmText, color = if (danger) ErrorRed else PrimaryBlue)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消") }
        },
    )
}

/** 详情页的「标签 — 值」一行 */
@Composable
fun InfoRow(label: String, value: String, modifier: Modifier = Modifier, valueColor: Color = TextPrimary, trailing: (@Composable () -> Unit)? = null) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = TextSecondary, modifier = Modifier.width(88.dp))
        Text(
            text = value,
            fontSize = 14.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            modifier = Modifier.weight(1f),
        )
        if (trailing != null) trailing()
    }
}

/** 持仓卡里的「陈旧价格」小标签 */
@Composable
fun StaleTag(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(4.dp))
            .background(ChipLightBg)
            .padding(horizontal = 5.dp, vertical = 1.dp),
    ) {
        Text("旧价", fontSize = 10.sp, color = TextSecondary)
    }
}

/** 缓存提示文案用：毫秒时间戳 → "HH:mm" */
fun formatClock(millis: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(millis))

/** 深色卡片上的浅色小字颜色（供 hero 卡使用） */
val HeroMuted: Color @Composable @ReadOnlyComposable get() = LocalAppColors.current.textOnDarkMuted