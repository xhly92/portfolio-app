package com.pfapp.portfolio.feature.aidiagnosis

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pfapp.portfolio.core.ui.theme.BadgeEtfBg
import com.pfapp.portfolio.core.ui.theme.BadgeEtfText
import com.pfapp.portfolio.core.ui.theme.ChipDark
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary

/** AI 诊断第一版只做占位页（产品口径：第一版不做 AI 报告） */
@Composable
fun AiDiagnosisPlaceholderScreen(onOpenHealth: () -> Unit) {
    Box(
        modifier = Modifier.fillMaxSize().background(PageBg).padding(32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier.size(84.dp).clip(CircleShape).background(BadgeEtfBg),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Star, contentDescription = null, tint = BadgeEtfText, modifier = Modifier.size(40.dp))
            }
            Spacer(Modifier.height(18.dp))
            Text("AI 诊断", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            Spacer(Modifier.height(8.dp))
            Text(
                text = "第一版暂不提供。后续版本将基于组合结构、集中度与资产配置生成诊断建议（内容仅供参看，不构成投资建议）。",
                fontSize = 13.sp,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onOpenHealth,
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.buttonColors(containerColor = ChipDark, contentColor = Color.White),
            ) {
                Text("先看看组合体检", fontSize = 14.sp)
            }
        }
    }
}