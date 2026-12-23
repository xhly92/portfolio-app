package com.pfapp.portfolio.feature.article

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.api.TranslateRequestDto
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ArticleViewModel @Inject constructor(
    private val api: PortfolioApi,
) : ViewModel() {

    /** 批量翻译一段英文文本（后端 /api/v1/translate，复用资讯翻译的缓存与词表）；失败或条数不一致返回 null */
    fun translate(texts: List<String>, onResult: (List<String>?) -> Unit) {
        viewModelScope.launch {
            val result = runCatching {
                val res = api.translate(TranslateRequestDto(texts = texts)).translations
                if (res.size == texts.size) res else null
            }.getOrNull()
            onResult(result)
        }
    }
}