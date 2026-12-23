package com.pfapp.portfolio.feature.familyasset

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.format.MoneyFormatter
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.core.ui.components.AppCard
import com.pfapp.portfolio.core.ui.components.EmptyState
import com.pfapp.portfolio.core.ui.components.ErrorFull
import com.pfapp.portfolio.core.ui.components.SectionTitle
import com.pfapp.portfolio.core.ui.theme.AccentGreen
import com.pfapp.portfolio.core.ui.theme.PageBg
import com.pfapp.portfolio.core.ui.theme.PrimaryBlue
import com.pfapp.portfolio.core.ui.theme.TextPrimary
import com.pfapp.portfolio.core.ui.theme.TextSecondary
import com.pfapp.portfolio.core.ui.theme.TextTertiary
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.math.BigDecimal
import javax.inject.Inject

data class FamilyAssetTrendUiState(
    val loading: Boolean = true,
    val points: List<FamilyAssetSnapshot> = emptyList(),
    val errorMessage: String? = null,
)

@HiltViewModel
class FamilyAssetTrendViewModel @Inject constructor(
    private val repository: FamilyAssetRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(FamilyAssetTrendUiState())
    val uiState: StateFlow<FamilyAssetTrendUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val points = repository.snapshots(24)
                _uiState.update { it.copy(loading = false, points = points, errorMessage = null) }
            } catch (e: AppError) {
                _uiState.update { it.copy(loading = false, errorMessage = e.userMessage()) }
            }
        }
    }
}

@Composable
private fun deltaColor(delta: BigDecimal): androidx.compose.ui.graphics.Color = when {
    delta.signum() > 0 -> AccentGreen
    delta.signum() < 0 -> com.pfapp.portfolio.core.ui.theme.UpRed
    else -> TextSecondary
}

@Composable
fun FamilyAssetTrendScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    vm: FamilyAssetTrendViewModel = hiltViewModel(),
) {
    val state by vm.uiState.collectAsStateWithLifecycle()

    Scaffold(containerColor = Color.Transparent, modifier = modifier) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 6.dp)
                    .height(44.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.Filled.ArrowBack, contentDescription = "返回", tint = TextPrimary)
                }
                Text("净资产趋势", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextPrimary)
            }
            val error = state.errorMessage
            val points = state.points
            when {
                state.loading && points.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                error != null && points.isEmpty() -> ErrorFull(error, onRetry = { vm.load() })
                points.isEmpty() -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    EmptyState(
                        title = "还没有净资产快照",
                        subtitle = "在「资产」页添加或修改任意条目后，会自动记录当月快照",
                    )
                }
                else -> LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "chart") {
                        val latest = points.last()
                        AppCard(contentPadding = 12.dp) {
                            Column {
                                Text("近 ${points.size} 个月", fontSize = 12.sp, color = TextSecondary)
                                Spacer(Modifier.height(4.dp))
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = "¥${MoneyFormatter.formatAmount(latest.netWorth)}",
                                        fontSize = 26.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = TextPrimary,
                                        maxLines = 1,
                                    )
                                    val delta = latest.delta
                                    if (delta != null) {
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text = MoneyFormatter.formatWithSymbol(delta, "CNY", signed = true),
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = deltaColor(delta),
                                            modifier = Modifier.padding(bottom = 4.dp),
                                            maxLines = 1,
                                        )
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                NetWorthLineChart(
                                    points = points.map { it.netWorth },
                                    modifier = Modifier.fillMaxWidth().height(180.dp),
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(Modifier.fillMaxWidth()) {
                                    Text(formatMonthLabel(points.first().month), fontSize = 11.sp, color = TextTertiary)
                                    Spacer(Modifier.weight(1f))
                                    Text(formatMonthLabel(points.last().month), fontSize = 11.sp, color = TextTertiary)
                                }
                            }
                        }
                    }
                    item(key = "snapshots") {
                        AppCard(contentPadding = 12.dp) {
                            Column {
                                SectionTitle("每月快照")
                                Spacer(Modifier.height(4.dp))
                                points.asReversed().forEach { snap ->
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 9.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            text = formatMonthLabel(snap.month),
                                            fontSize = 14.sp,
                                            color = TextPrimary,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = "¥${MoneyFormatter.formatAmount(snap.netWorth)}",
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Medium,
                                            color = TextPrimary,
                                            maxLines = 1,
                                        )
                                        Spacer(Modifier.width(10.dp))
                                        val delta = snap.delta
                                        Text(
                                            text = if (delta == null) "首期" else MoneyFormatter.formatWithSymbol(delta, "CNY", signed = true),
                                            fontSize = 12.sp,
                                            color = if (delta == null) TextTertiary else deltaColor(delta),
                                            maxLines = 1,
                                            textAlign = TextAlign.End,
                                            modifier = Modifier.width(88.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    item(key = "footnote") {
                        Text(
                            text = "每月第一次修改时自动记录一条快照，同月多次修改只保留最新一条。",
                            fontSize = 11.sp,
                            color = TextTertiary,
                            modifier = Modifier.padding(horizontal = 4.dp),
                        )
                    }
                }
            }
        }
    }
}