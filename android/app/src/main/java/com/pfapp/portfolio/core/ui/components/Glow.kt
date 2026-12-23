package com.pfapp.portfolio.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pfapp.portfolio.core.ui.theme.CardBorder
import com.pfapp.portfolio.core.ui.theme.GlowBlue

/**
 * 设计稿风格的卡片描边：1dp、顶部和底部带蓝色辉光、中间为普通描边色。
 * 用法：`Modifier.clip(RoundedCornerShape(16.dp)).glowBorder(16.dp).background(...)`
 */
@Composable
fun Modifier.glowBorder(corner: Dp = 16.dp, shape: RoundedCornerShape = RoundedCornerShape(corner)): Modifier {
    val base = CardBorder
    val glow = GlowBlue
    return this.border(
        width = 1.dp,
        brush = Brush.verticalGradient(
            listOf(
                glow.copy(alpha = 0.55f),
                base,
                base,
                glow.copy(alpha = 0.35f),
            )
        ),
        shape = shape,
    )
}

/** 页面顶部右侧的蓝色光晕背景（铺在内容最底层） */
@Composable
fun PageBackdrop(modifier: Modifier = Modifier) {
    val glow = GlowBlue
    Box(
        modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(glow.copy(alpha = 0.28f), glow.copy(alpha = 0.08f), Color.Transparent),
                    center = Offset(980f, 0f),
                    radius = 1100f,
                )
            )
    )
}
