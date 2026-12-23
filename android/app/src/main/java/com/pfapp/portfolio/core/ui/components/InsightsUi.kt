package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.ui.theme.BadgeEtfBg
import com.pfapp.portfolio.core.ui.theme.BadgeEtfText
import com.pfapp.portfolio.core.ui.theme.BadgeUsBg
import com.pfapp.portfolio.core.ui.theme.SurfaceWhite
import com.pfapp.portfolio.core.ui.theme.DividendText
import com.pfapp.portfolio.core.ui.theme.DividendBg
import com.pfapp.portfolio.core.ui.theme.BannerCacheText
import com.pfapp.portfolio.core.ui.theme.BannerCacheBg
import com.pfapp.portfolio.core.ui.theme.ErrorBg
import com.pfapp.portfolio.core.ui.theme.BadgeUsText
import com.pfapp.portfolio.core.ui.theme.ChipLightBg
import com.pfapp.portfolio.core.ui.theme.DividerColor
import com.pfapp.portfolio.core.ui.theme.ErrorRed
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.core.ui.theme.WarningYellow
import com.pfapp.portfolio.domain.model.Alert
import com.pfapp.portfolio.domain.model.DividendBlock
import com.pfapp.portfolio.domain.model.FeedItem
import com.pfapp.portfolio.domain.model.Insights
import com.pfapp.portfolio.domain.model.NewsBlock
import com.pfapp.portfolio.domain.model.RatingAction
import com.pfapp.portfolio.domain.model.RatingBlock
import com.pfapp.portfolio.domain.model.RatingPeriod
import java.math.BigDecimal
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

// 评级分布条颜色（强买 → 强卖）
private val StrongBuyColor = Color(0xFF0B7A4B)
private val BuyColor = Color(0xFF35A56C)
private val HoldColor = Color(0xFFB8C0CC)
private val SellColor = Color(0xFFE8836B)
private val StrongSellColor = Color(0xFFC0392B)


// 链接统一由各页面通过 onOpenArticle 传入导航，在 App 内 ArticleScreen（WebView）打开，不再跳外部浏览器。

/** 相对时间：刚刚 / N 分钟前 / N 小时前 / N 天前 / MM-dd（纯函数，便于单测） */
fun formatRelativeTime(instant: Instant?, nowMillis: Long = System.currentTimeMillis()): String {
    if (instant == null) return ""
    val diff = nowMillis - instant.toEpochMilli()
    return when {
        diff < 60_000L -> "刚刚"
        diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
        diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
        diff < 7 * 86_400_000L -> "${diff / 86_400_000L} 天前"
        else -> instant.atZone(ZoneId.systemDefault()).let { String.format(Locale.US, "%02d-%02d", it.monthValue, it.dayOfMonth) }
    }
}

/** 数据来源展示名 */
fun sourceLabel(source: String?): String? {
    if (source.isNullOrBlank()) return null
    return when (source.lowercase(Locale.ROOT)) {
        "finnhub" -> "Finnhub"
        "yahoo" -> "雅虎财经"
        "eastmoney" -> "东方财富"
        else -> source
    }
}

/** 评级动作英文枚举 → 中文（后端未给出评级档位时的兜底文案） */
fun actionLabel(action: String?): String = when (action?.lowercase(Locale.ROOT)) {
    "up" -> "上调"
    "down" -> "下调"
    "init" -> "首次覆盖"
    "reiterate" -> "重申"
    "maintain" -> "维持"
    else -> "调整"
}

/** 分红频率中文 */
fun frequencyLabel(frequency: String?): String = when (frequency?.lowercase(Locale.ROOT)) {
    "monthly" -> "按月"
    "quarterly" -> "按季"
    "semiannual" -> "每半年"
    "annual" -> "按年"
    "irregular" -> "不定期"
    else -> "—"
}

private fun money(v: BigDecimal, currency: String?): String =
    if (currency.isNullOrBlank()) MoneyFormatter.formatAmount(v) else MoneyFormatter.formatWithSymbol(v, currency)

/** 级别/类型小标签 */
@Composable
fun tinyTag(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

@Composable
private fun LevelTag(level: String) {
    when (level.lowercase(Locale.ROOT)) {
        "red" -> tinyTag("高风险", ErrorBg, ErrorRed)
        "yellow" -> tinyTag("需关注", BannerCacheBg, BannerCacheText)
        else -> tinyTag("提示", BadgeUsBg, BadgeUsText)
    }
}

@Composable
private fun KindTag(kind: String) {
    when (kind.lowercase(Locale.ROOT)) {
        "rating" -> tinyTag("评级", BadgeUsBg, BadgeUsText)
        "dividend" -> tinyTag("分红", DividendBg, DividendText)
        "warning" -> tinyTag("风险", ErrorBg, ErrorRed)
        "community" -> tinyTag("社区", BadgeEtfBg, BadgeEtfText)
        else -> tinyTag("新闻", ChipLightBg, TextSecondary)
    }
}

private fun feedDisplayTitle(item: FeedItem): String {
    val title = item.title.trim()
    if (title.isNotEmpty()) return title
    return when (item.kind.lowercase(Locale.ROOT)) {
        "warning" -> item.summary ?: "风险提示"
        "dividend" -> "分红信息"
        "rating" -> "评级变动"
        else -> "资讯"
    }
}

/** 首页「持仓动态」里的一条卡片（新闻 / 评级 / 分红 / 风险） */
@Composable
fun FeedCard(item: FeedItem, onOpenUrl: (String?) -> Unit, modifier: Modifier = Modifier) {
    val hasUrl = !item.url.isNullOrBlank()
    Column(
        modifier = modifier
            .fillMaxWidth()
            .glowBorder(16.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(SurfaceWhite)
            .glassEdge(cornerRadius = 16.dp, strength = 0.8f)
            .then(if (hasUrl) Modifier.clickable { onOpenUrl(item.url) } else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            KindTag(item.kind)
            if (!item.symbolKey.isNullOrBlank()) {
                Spacer(Modifier.width(6.dp))
                val symbol = item.symbolKey.substringAfter(":").ifBlank { item.symbolKey }
                Text(symbol, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = TextPrimary, maxLines = 1)
            }
            Spacer(Modifier.weight(1f))
            val time = formatRelativeTime(item.publishedAt)
            val meta = listOfNotNull(sourceLabel(item.source), time.ifBlank { null }).joinToString(" · ")
            if (meta.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                Text(meta, fontSize = 11.sp, color = TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = feedDisplayTitle(item),
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            color = TextPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        val summary = item.summary?.trim()
        if (!summary.isNullOrEmpty() && summary != item.title.trim() && item.kind != "warning") {
            Spacer(Modifier.height(4.dp))
            Text(summary, fontSize = 13.sp, color = TextSecondary, maxLines = 2, overflow = TextOverflow.Ellipsis, lineHeight = 18.sp)
        }
    }
}

/**
 * 详情页的洞察区（风险提示 / 机构评级 / 分红 / 相关新闻）。
 * 各块 available=false 或没有数据时自动隐藏；加载中/失败只占一张轻量卡片，不阻塞上方行情与持仓信息。
 */
@Composable
fun InsightsSections(
    insights: Insights?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    onOpenUrl: (url: String, title: String?) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (loading && insights == null) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("正在加载评级、分红与资讯…", fontSize = 13.sp, color = TextSecondary)
                }
            }
        }
        if (error != null && insights == null) {
            AppCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(error, fontSize = 13.sp, color = TextSecondary, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRetry) { Text("重试", fontSize = 13.sp) }
                }
            }
        }
        val ins = insights
        if (ins != null) {
            WarningsCard(ins.warnings)
            RatingCard(ins.rating)
            DividendCard(ins.dividends)
            NewsCard(ins.news, onOpenUrl)
            val anyContent = ins.warnings.isNotEmpty() ||
                (ins.rating.available && (ins.rating.periods.isNotEmpty() || ins.rating.actions.isNotEmpty())) ||
                (ins.dividends.available && ins.dividends.items.isNotEmpty()) ||
                (ins.news.available && ins.news.items.isNotEmpty())
            if (anyContent) {
                Text(
                    text = "以上资讯、评级与分红数据来自第三方公开来源，可能存在延迟或缺失，仅供参考，不构成投资建议。",
                    fontSize = 11.sp,
                    color = TextTertiary,
                    lineHeight = 16.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun WarningsCard(warnings: List<Alert>) {
    if (warnings.isEmpty()) return
    AppCard {
        Column {
            SectionTitle("风险提示")
            Spacer(Modifier.height(8.dp))
            warnings.forEachIndexed { i, w ->
                if (i > 0) Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.Top) {
                    LevelTag(w.level)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(w.title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                        if (w.message.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(w.message, fontSize = 12.sp, color = TextSecondary, lineHeight = 17.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RatingCard(block: RatingBlock) {
    val periods = block.periods.take(4)
    if (!block.available || (periods.isEmpty() && block.actions.isEmpty())) return
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("机构评级")
                Spacer(Modifier.weight(1f))
                sourceLabel(block.source)?.let { Text(it, fontSize = 11.sp, color = TextTertiary) }
            }
            if (periods.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text("分析师评级分布", fontSize = 12.sp, color = TextSecondary)
                Spacer(Modifier.height(10.dp))
                periods.forEachIndexed { i, p ->
                    if (i > 0) Spacer(Modifier.height(12.dp))
                    RatingPeriodRow(p)
                }
            }
            if (block.actions.isNotEmpty()) {
                if (periods.isNotEmpty()) {
                    Spacer(Modifier.height(12.dp))
                    HorizontalDivider(color = DividerColor)
                }
                Spacer(Modifier.height(10.dp))
                Text("近期评级动作", fontSize = 12.sp, color = TextSecondary)
                Spacer(Modifier.height(6.dp))
                block.actions.take(6).forEachIndexed { i, a ->
                    if (i > 0) Spacer(Modifier.height(6.dp))
                    RatingActionRow(a)
                }
            }
        }
    }
}

@Composable
private fun RatingPeriodRow(p: RatingPeriod) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(p.period, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
            Spacer(Modifier.weight(1f))
            Text("共 ${p.total} 家", fontSize = 11.sp, color = TextTertiary)
        }
        Spacer(Modifier.height(4.dp))
        if (p.total > 0) {
            val segments = listOf(
                p.strongBuy to StrongBuyColor,
                p.buy to BuyColor,
                p.hold to HoldColor,
                p.sell to SellColor,
                p.strongSell to StrongSellColor,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp)),
                horizontalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                segments.forEach { (count, color) ->
                    if (count > 0) {
                        Box(Modifier.weight(count.toFloat()).fillMaxHeight().background(color))
                    }
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = "强买 ${p.strongBuy} · 买入 ${p.buy} · 持有 ${p.hold} · 卖出 ${p.sell} · 强卖 ${p.strongSell}",
            fontSize = 11.sp,
            color = TextSecondary,
        )
    }
}

@Composable
private fun RatingActionRow(a: RatingAction) {
    val date = a.date?.take(10).orEmpty()
    val firm = a.firm?.takeIf { it.isNotBlank() } ?: a.title?.takeIf { it.isNotBlank() } ?: "机构"
    val from = a.fromGrade?.takeIf { it.isNotBlank() }
    val to = a.toGrade?.takeIf { it.isNotBlank() }
    val change = when {
        from != null && to != null -> "$from → $to"
        to != null -> to
        from != null -> from
        else -> actionLabel(a.action)
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        if (date.isNotEmpty()) {
            Text(date, fontSize = 11.sp, color = TextTertiary, modifier = Modifier.width(72.dp))
        }
        Text(firm, fontSize = 12.sp, color = TextPrimary, modifier = Modifier.weight(1f), maxLines = 2)
        Spacer(Modifier.width(8.dp))
        Text(change, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = TextPrimary, maxLines = 1)
    }
}

@Composable
private fun DividendCard(block: DividendBlock) {
    if (!block.available || (block.items.isEmpty() && block.ttmAmount == null)) return
    val cur = block.currency
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("分红")
                Spacer(Modifier.weight(1f))
                sourceLabel(block.source)?.let { Text(it, fontSize = 11.sp, color = TextTertiary) }
            }
            Spacer(Modifier.height(6.dp))
            InfoRow("分红频率", frequencyLabel(block.frequency))
            block.ttmAmount?.let { InfoRow("近12个月每股", money(it, cur)) }
            block.yieldPct?.let { InfoRow("股息率", MoneyFormatter.formatPct(it)) }
            if (block.items.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                HorizontalDivider(color = DividerColor)
                Spacer(Modifier.height(8.dp))
                Text("近期派息（除息日 · 每股）", fontSize = 12.sp, color = TextSecondary)
                Spacer(Modifier.height(4.dp))
                block.items.take(6).forEachIndexed { i, item ->
                    if (i > 0) Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(item.exDate ?: "—", fontSize = 13.sp, color = TextPrimary)
                        Spacer(Modifier.weight(1f))
                        Text(money(item.amount, cur), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = TextPrimary)
                        item.payDate?.takeIf { it.isNotBlank() }?.let {
                            Spacer(Modifier.width(8.dp))
                            Text("派息 $it", fontSize = 11.sp, color = TextTertiary)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NewsCard(block: NewsBlock, onOpenUrl: (String, String?) -> Unit) {
    if (!block.available || block.items.isEmpty()) return
    AppCard {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionTitle("相关新闻")
                Spacer(Modifier.weight(1f))
                sourceLabel(block.source)?.let { Text(it, fontSize = 11.sp, color = TextTertiary) }
            }
            Spacer(Modifier.height(4.dp))
            block.items.take(10).forEachIndexed { i, n ->
                if (i > 0) {
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = DividerColor)
                }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .then(
                            if (!n.url.isNullOrBlank()) Modifier.clickable { onOpenUrl(n.url, n.title) }
                            else Modifier,
                        ),
                ) {
                    Text(
                        text = n.title,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        color = TextPrimary,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 20.sp,
                    )
                    Spacer(Modifier.height(3.dp))
                    val meta = listOfNotNull(sourceLabel(n.source), formatRelativeTime(n.publishedAt).ifBlank { null }).joinToString(" · ")
                    if (meta.isNotEmpty()) {
                        Text(meta, fontSize = 11.sp, color = TextTertiary, maxLines = 1)
                    }
                }
            }
        }
    }
}