package com.pfapp.portfolio.feature.asset

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.userMessage
import com.pfapp.portfolio.domain.model.AssetDetail
import com.pfapp.portfolio.domain.repository.AssetRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class AssetDetailUiState(
    val loading: Boolean = true,
    val detail: AssetDetail? = null,
    val errorMessage: String? = null,
    val busy: Boolean = false,
)

@HiltViewModel
class AssetDetailViewModel @Inject constructor(
    private val assetRepository: AssetRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val symbolKey: String = savedStateHandle.get<String>("symbolKey") ?: ""

    private val _uiState = MutableStateFlow(AssetDetailUiState())
    val uiState: StateFlow<AssetDetailUiState> = _uiState.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, errorMessage = null) }
            try {
                val d = assetRepository.detail(symbolKey)
                _uiState.update { it.copy(loading = false, detail = d, errorMessage = null) }
            } catch (e: AppError) {
                _uiState.update { it.copy(loading = false, errorMessage = e.userMessage()) }
            }
        }
    }

    fun updateSector(sector: String, onDone: () -> Unit) {
        val trimmed = sector.trim()
        if (trimmed.isEmpty() || trimmed.length > 64) {
            _messages.trySend("行业名称需为 1–64 个字符")
            return
        }
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            try {
                val d = assetRepository.patchSector(symbolKey, trimmed)
                _uiState.update { it.copy(detail = d) }
                _messages.trySend("行业已更新")
                onDone()
            } catch (e: AppError) {
                _messages.trySend(e.userMessage())
            } finally {
                _uiState.update { it.copy(busy = false) }
            }
        }
    }
}