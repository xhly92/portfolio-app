package com.pfapp.portfolio.core.di

import com.pfapp.portfolio.core.network.AiDiagnosisApi
import com.pfapp.portfolio.core.network.AuthInterceptor
import com.pfapp.portfolio.core.network.DynamicBaseUrlInterceptor
import com.pfapp.portfolio.core.network.PortfolioApi
import com.pfapp.portfolio.data.local.CacheDao
import com.pfapp.portfolio.data.local.CacheDatabase
import com.pfapp.portfolio.data.local.IoDispatcher
import com.pfapp.portfolio.data.repository.AssetRepositoryImpl
import com.pfapp.portfolio.data.repository.FamilyAssetRepositoryImpl
import com.pfapp.portfolio.data.repository.MarketRepositoryImpl
import com.pfapp.portfolio.data.repository.PortfolioRepositoryImpl
import com.pfapp.portfolio.domain.repository.AssetRepository
import com.pfapp.portfolio.domain.repository.FamilyAssetRepository
import com.pfapp.portfolio.domain.repository.MarketRepository
import com.pfapp.portfolio.domain.repository.PortfolioRepository
import com.pfapp.portfolio.BuildConfig
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import java.util.concurrent.TimeUnit
import javax.inject.Named
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides
    @Singleton
    @IoDispatcher
    fun provideIoDispatcher(): CoroutineDispatcher = Dispatchers.IO
}

@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    @Provides
    @Singleton
    fun provideJson(): Json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(
        dynamicBaseUrlInterceptor: DynamicBaseUrlInterceptor,
        authInterceptor: AuthInterceptor,
    ): OkHttpClient {
        val builder = OkHttpClient.Builder()
            .addInterceptor(dynamicBaseUrlInterceptor)
            .addInterceptor(authInterceptor)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
        if (BuildConfig.DEBUG) {
            builder.addInterceptor(
                HttpLoggingInterceptor().apply {
                    level = HttpLoggingInterceptor.Level.BODY
                    redactHeader("Authorization")
                },
            )
        }
        return builder.build()
    }

    @Provides
    @Singleton
    fun provideRetrofit(client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl("http://localhost/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides
    @Singleton
    fun providePortfolioApi(retrofit: Retrofit): PortfolioApi = retrofit.create(PortfolioApi::class.java)

    /** AI 诊断专用：七维详细报告生成较慢（20~60s），单独放宽读超时到 120s */
    @Provides
    @Singleton
    @Named("ai")
    fun provideAiOkHttpClient(base: OkHttpClient): OkHttpClient = base.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(150, TimeUnit.SECONDS)
        .build()

    @Provides
    @Singleton
    @Named("ai")
    fun provideAiRetrofit(@Named("ai") client: OkHttpClient, json: Json): Retrofit = Retrofit.Builder()
        .baseUrl("http://localhost/")
        .client(client)
        .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
        .build()

    @Provides
    @Singleton
    fun provideAiDiagnosisApi(@Named("ai") retrofit: Retrofit): AiDiagnosisApi =
        retrofit.create(AiDiagnosisApi::class.java)
}

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideCacheDatabase(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ): CacheDatabase = androidx.room.Room.databaseBuilder(context, CacheDatabase::class.java, "cache.db").build()

    @Provides
    fun provideCacheDao(db: CacheDatabase): CacheDao = db.cacheDao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds
    @Singleton
    abstract fun bindPortfolioRepository(impl: PortfolioRepositoryImpl): PortfolioRepository

    @Binds
    @Singleton
    abstract fun bindAssetRepository(impl: AssetRepositoryImpl): AssetRepository

    @Binds
    @Singleton
    abstract fun bindMarketRepository(impl: MarketRepositoryImpl): MarketRepository

    @Binds
    @Singleton
    abstract fun bindFamilyAssetRepository(impl: FamilyAssetRepositoryImpl): FamilyAssetRepository
}