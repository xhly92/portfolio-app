package com.pfapp.portfolio.data.repository

import com.pfapp.portfolio.core.event.AuthEventBus
import com.pfapp.portfolio.core.event.DataChangeBus
import com.pfapp.portfolio.core.network.AppError
import com.pfapp.portfolio.core.network.ErrorMapper
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.api.FamilyAssetItemDto
import com.pfapp.portfolio.data.api.FamilyAssetSummaryOutDto
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.local.PayloadCache
import com.pfapp.portfolio.data.mapper.toDomain
import com.pfapp.portfolio.domain.model.Cached
import com.pfapp.portfolio.domain.model.FamilyAssetCategory
import com.pfapp.portfolio.domain.model.FamilyAssetSnapshot
import com.pfapp.portfolio.domain.model.FamilyAssetSummary
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FamilyAssetRepositoryImpl @Inject constructor(
    private val api: PortfolioApi,
    private val cache: PayloadCache,
    private val json: Json,
    private val authEventBus: AuthEventBus,
    private val dataChangeBus: DataChangeBus,
    @IoDispatcher private val io: CoroutineDispatcher,
) : FamilyAssetRepository {

    private companion object {
        const val SUMMARY_KEY = "familyAssets:summary"
        const val PREFIX = "familyAssets:"
    }

    private suspend fun <T> call(block: suspend () -> T): T =
        try {
            block()
        } catch (t: Throwable) {
            val e = ErrorMapper.from(t, json)
            if (e is AppError.Unauthorized) authEventBus.notifyUnauthorized()
            throw e
        }

    override suspend fun summary(): Cached<FamilyAssetSummary> = withContext(io) {
        try {
            val dto = call { api.familyAssetSummary() }
            val savedAt = System.currentTimeMillis()
            cache.put(SUMMARY_KEY, FamilyAssetSummaryOutDto.serializer(), dto)
            Cached(dto.toDomain(), fromCache = false, savedAt = savedAt)
        } catch (e: AppError) {
            if (e is AppError.Unauthorized) throw e
            val hit = cache.get(SUMMARY_KEY, FamilyAssetSummaryOutDto.serializer()) ?: throw e
            Cached(hit.first.toDomain(), fromCache = true, savedAt = hit.second)
        }
    }

    override suspend fun cachedSummary(): FamilyAssetSummary? = withContext(io) {
        cache.get(SUMMARY_KEY, FamilyAssetSummaryOutDto.serializer())?.first?.toDomain()
    }

    private fun toDto(
        category: FamilyAssetCategory,
        name: String,
        amount: BigDecimal,
        currency: String,
        note: String?,
    ) = FamilyAssetItemDto(
        category = category.key,
        name = name.trim(),
        amount = amount.toPlainString(),
        currency = currency,
        note = note?.trim()?.takeIf { it.isNotEmpty() },
    )

    private suspend fun afterMutation() {
        cache.deleteByPrefix(PREFIX)
        dataChangeBus.notifyChanged()
    }

    override suspend fun createItem(
        category: FamilyAssetCategory,
        name: String,
        amount: BigDecimal,
        currency: String,
        note: String?,
    ) = withContext(io) {
        call { api.createFamilyAssetItem(toDto(category, name, amount, currency, note)) }
        afterMutation()
        Unit
    }

    override suspend fun updateItem(
        id: String,
        category: FamilyAssetCategory,
        name: String,
        amount: BigDecimal,
        currency: String,
        note: String?,
    ) = withContext(io) {
        call { api.updateFamilyAssetItem(id, toDto(category, name, amount, currency, note)) }
        afterMutation()
        Unit
    }

    override suspend fun deleteItem(id: String) = withContext(io) {
        call { api.deleteFamilyAssetItem(id) }
        afterMutation()
        Unit
    }

    override suspend fun snapshots(limit: Int): List<FamilyAssetSnapshot> = withContext(io) {
        call { api.familyAssetSnapshots(limit) }.toDomain()
    }
}