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

    /**
     * 手机直连外部行情源用的干净客户端：不走自己的 baseUrl / Token 拦截器，
     * 超时也给得短一些（行情取不到就快速失败，界面继续用最后已知价）。
     */
    @Provides
    @Singleton
    @Named("external")
    fun provideExternalOkHttpClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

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

    /**
     * 个人业务库：与缓存库物理分库（portfolio_user.db）。
     * 清缓存、升级缓存结构永远不会碰到用户自己的组合 / 持仓 / 家庭资产 / 备份数据。
     */
    @Provides
    @Singleton
    fun providePortfolioDatabase(
        @dagger.hilt.android.qualifiers.ApplicationContext context: android.content.Context,
    ): com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase =
        androidx.room.Room.databaseBuilder(
            context,
            com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase::class.java,
            "portfolio_user.db",
        ).addMigrations(
            com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase.MIGRATION_1_2,
            com.pfapp.portfolio.data.local.portfolio.PortfolioDatabase.MIGRATION_2_3,
        ).build()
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

    @Binds
    @Singleton
    abstract fun bindLedgerRepository(
        impl: com.pfapp.portfolio.data.repository.LedgerRepositoryImpl,
    ): com.pfapp.portfolio.domain.repository.LedgerRepository

}