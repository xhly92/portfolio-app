package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.pulltorefresh.PullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary

/**
 * v1.48.13 资产页引入、v1.48.14 抽成公共组件（资产页 / 收支页共用）的轻量下拉指示器。
 *
 * M3 默认 Indicator 是带 6dp elevation 阴影的 Surface + Crossfade + 弧线箭头，下拉期间每帧平移/缩放带阴影的离屏层；
 * 这里只画一个 34dp 白底圆（无阴影层）+ 箭头 / 刷新菊花，位移、缩放、淡化全部在 graphicsLayer 里读取
 * distanceFraction（只更新 layer，不重组、不重绘文字），下拉跟手成本降到最低。
 *
 * 配合 `CompositionLocalProvider(LocalOverscrollConfiguration provides null)` + `PullToRefreshBox(indicator = { ... })` 使用：
 * 关掉 Android 12+ 默认的整屏拉伸 overscroll shader，到顶下拉只驱动这个轻量圆点。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoxScope.GlassRefreshIndicator(
    state: PullToRefreshState,
    isRefreshing: Boolean,
    topInset: Dp,
) {
    Box(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .padding(top = topInset)
            .size(34.dp)
            .graphicsLayer {
                val p = state.distanceFraction.coerceIn(0f, 1f)
                // 从标题栏下沿探出：p=0 时缩在标题栏后面（alpha=0），p=1 时落在标题栏下方 24dp
                translationY = (-40.dp).toPx() + p * 64.dp.toPx()
                val s = 0.7f + 0.3f * p
                scaleX = s
                scaleY = s
                alpha = if (isRefreshing) 1f else p
            }
            .clip(CircleShape)
            .background(Color.White, CircleShape)
            .border(0.5.dp, Color(0x220F172A), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (isRefreshing) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                color = TextPrimary,
                strokeWidth = 2.dp,
            )
        } else {
            Icon(
                imageVector = GlassIcons.ChevronDown,
                contentDescription = null,
                tint = TextSecondary,
                modifier = Modifier
                    .size(16.dp)
                    .graphicsLayer {
                        rotationZ = state.distanceFraction.coerceIn(0f, 1f) * 180f
                    },
            )
        }
    }
}
