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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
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
import com.pfapp.portfolio.core.ui.theme.DividerColor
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
 * 盘中同步中 / 休市中 胶囊（轻盈玻璃 v2）：
 * 盘中 = 淡绿底（10%）+ 淡绿描边（22%）+ 绿字 + 绿点；休市 = 白色 45% 玻璃 + 灰字 + 灰点。
 */
@Composable
fun StatusChip(isOpen: Boolean, onDark: Boolean = true, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val bg = if (isOpen) colors.liveDot.copy(alpha = 0.10f) else colors.surface.copy(alpha = 0.45f)
    val border = if (isOpen) colors.liveDot.copy(alpha = 0.22f) else colors.cardBorder
    val textColor = if (isOpen) colors.liveDot else colors.textSecondary
    val dotColor = if (isOpen) colors.liveDot else colors.textTertiary
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg)
            .border(0.5.dp, border, RoundedCornerShape(999.dp))
            .padding(horizontal = 9.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        StatusDot(color = dotColor)
        Spacer(Modifier.width(5.dp))
        Text(if (isOpen) "盘中同步中" else "休市中", color = textColor, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}

/**
 * 胶囊筛选条里的一枚（轻盈玻璃 v2）：
 * 选中 = 白色 94% 磨砂胶囊 + 深色字 SemiBold + 很轻的一层环境投影；
 * 未选中 = 白色 34% 玻璃 + 灰字。取消墨黑实心胶囊，视觉重量交回给文字。
 */
@Composable
fun FilterPill(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = LocalAppColors.current
    val shape = RoundedCornerShape(999.dp)
    Box(
        modifier = modifier
            .clip(shape)
            .background(
                brush = SolidColor(colors.surface.copy(alpha = if (selected) 0.94f else 0.34f)),
                shape = shape,
            )
            .then(
                if (selected) {
                    Modifier.shadow(
                        elevation = 3.dp,
                        shape = shape,
                        clip = false,
                        ambientColor = Color(0x0A17233A),
                        spotColor = Color(0x0D17233A),
                    )
                } else {
                    Modifier
                },
            )
            .glassEdge(cornerRadius = 999.dp, strength = 0.55f)
            .border(
                width = 0.5.dp,
                color = if (selected) Color.White else Color.White.copy(alpha = 0.7f),
                shape = shape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            color = if (selected) colors.textPrimary else colors.textSecondary,
            fontSize = 12.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 分段切换（白色玻璃底 + 选中白色磨砂胶囊） */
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
            .background(colors.surface.copy(alpha = 0.34f))
            .glassEdge(cornerRadius = 999.dp, strength = 0.45f)
            .border(0.5.dp, Color.White.copy(alpha = 0.8f), RoundedCornerShape(50))
            .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (selected) {
                            Modifier.shadow(
                                elevation = 2.dp,
                                shape = RoundedCornerShape(50),
                                clip = false,
                                ambientColor = Color(0x0817233A),
                                spotColor = Color(0x0D17233A),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .background(if (selected) colors.surface.copy(alpha = 0.94f) else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(vertical = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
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

// ---------------------------------------------------------------------------------------------
// 设置页行式组件（v1.21.0）：左侧 14sp 标签 + 右侧紧凑控件 / ›，整行可点，卡片内不再放大按钮
// ---------------------------------------------------------------------------------------------

/** 设置行：左侧标签 + 右侧任意控件，高 44dp */
@Composable
fun SettingRow(
    label: String,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(44.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = TextPrimary, maxLines = 1)
        Spacer(Modifier.weight(1f))
        trailing()
    }
}

/** 设置只读行：标签 + 右侧数值（版本号、服务器地址这类），值过长自动换行并右对齐 */
@Composable
fun SettingValueRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = TextSecondary,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 14.sp, color = TextPrimary, maxLines = 1)
        Spacer(Modifier.width(12.dp))
        Text(
            text = value,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * 设置入口行：标题 +（可选）副标题 +（可选）右侧状态文字与圆点 + ›；点整行触发 [onClick]。
 * [busy] 时右侧显示一个小进度圈，同时不可点。
 */
@Composable
fun SettingActionRow(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    meta: String? = null,
    metaColor: Color = TextSecondary,
    metaDot: Color? = null,
    busy: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    val clickable = onClick != null && !busy
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(RoundedCornerShape(12.dp))
            .then(if (clickable) Modifier.clickable(onClick = onClick!!) else Modifier)
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 14.sp, color = TextPrimary)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, fontSize = 11.5.sp, lineHeight = 15.sp, color = TextSecondary)
            }
        }
        if (meta != null) {
            if (metaDot != null) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(metaDot),
                )
                Spacer(Modifier.width(5.dp))
            }
            Text(meta, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = metaColor, maxLines = 1)
            Spacer(Modifier.width(6.dp))
        }
        if (busy) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.8.dp, color = TextTertiary)
        } else if (onClick != null) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = TextTertiary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

/** 卡片内的紧凑指标行：12sp 标签 + 12sp 右对齐数值（备份概况这类，替代 4 条 14sp InfoRow） */
@Composable
fun SettingStatRow(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    valueColor: Color = TextPrimary,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontSize = 12.sp, color = TextSecondary, maxLines = 1)
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            fontSize = 12.sp,
            lineHeight = 17.sp,
            fontWeight = FontWeight.Medium,
            color = valueColor,
            textAlign = TextAlign.End,
            maxLines = 2,
            modifier = Modifier.weight(1f),
        )
    }
}

/** 卡片底部说明：11sp tertiary，每张卡最多一句 */
@Composable
fun SettingFootnote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 8.dp),
        fontSize = 11.sp,
        lineHeight = 16.sp,
        color = TextTertiary,
    )
}

/** 卡片内行间分隔线（0.5dp） */
@Composable
fun SettingDivider(modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(0.5.dp)
            .background(DividerColor),
    )
}

/**
 * 全局统一的提示宿主：只浮一行提示文字，不带底色 / 圆角卡片 / 描边。
 *
 * 之前用了 Material3 [Snackbar] 卡片底，用户反馈「不要背景，就提示字就行」；
 * 这里改用纯文字（带极轻阴影保证压在任何背景上都看得清），有动作（撤销 / 再记一笔）时在文字右侧并排一个可点的动作字。
 */
@Composable
fun AppSnackbarHost(
    hostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    bottomInset: Dp = 20.dp,
) {
    val colors = LocalAppColors.current
    val textShadow = androidx.compose.ui.graphics.Shadow(
        color = Color.Black.copy(alpha = if (colors.isDark) 0.55f else 0.35f),
        offset = androidx.compose.ui.geometry.Offset(0f, 1f),
        blurRadius = 6f,
    )
    SnackbarHost(
        hostState = hostState,
        modifier = modifier.padding(start = 24.dp, end = 24.dp, bottom = bottomInset),
    ) { data ->
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = data.visuals.message,
                color = colors.textPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                style = androidx.compose.ui.text.TextStyle(shadow = textShadow),
            )
            data.visuals.actionLabel?.let { label ->
                Spacer(Modifier.width(10.dp))
                Text(
                    text = label,
                    color = colors.textPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = androidx.compose.ui.text.TextStyle(shadow = textShadow),
                    modifier = Modifier
                        .clickable { data.performAction() }
                        .padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

/**
 * 紧凑分段控件：给设置行右侧用，高 30dp、12sp，宽度随内容；
 * 选中片走主题 chipSelected 色（深色模式不会出现白底白字）。
 */
@Composable
fun CompactSegmented(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalAppColors.current
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(colors.chipLightBg)
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .then(
                        if (selected) {
                            Modifier.shadow(
                                elevation = 1.dp,
                                shape = RoundedCornerShape(50),
                                clip = false,
                                ambientColor = Color(0x0817233A),
                                spotColor = Color(0x1417233A),
                            )
                        } else {
                            Modifier
                        },
                    )
                    .background(if (selected) colors.chipSelectedBg else Color.Transparent)
                    .then(
                        if (selected) {
                            Modifier.border(0.5.dp, colors.chipSelectedBorder, RoundedCornerShape(50))
                        } else {
                            Modifier
                        },
                    )
                    .clickable { onSelect(index) }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (selected) colors.textPrimary else colors.textSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}