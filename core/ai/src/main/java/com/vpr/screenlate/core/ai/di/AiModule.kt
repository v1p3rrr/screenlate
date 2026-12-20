package com.vpr.screenlate.core.ai.di

import android.content.Context
import com.vpr.screenlate.core.ai.AiActionDispatcher
import com.vpr.screenlate.core.ai.AiResponseCache
import com.vpr.screenlate.core.ai.AiSecretStore
import com.vpr.screenlate.core.ai.AiService
import com.vpr.screenlate.core.ai.AiSettingsRepository
import com.vpr.screenlate.core.ai.KeystoreAiSecretStore
import com.vpr.screenlate.core.common.network.LocalNetwork
import com.vpr.screenlate.core.common.settings.AppSettingsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import okhttp3.OkHttpClient

@Module
@InstallIn(SingletonComponent::class)
abstract class AiBindingsModule {
    @Binds
    @Singleton
    abstract fun bindAiSecretStore(impl: KeystoreAiSecretStore): AiSecretStore

    @Binds
    @Singleton
    abstract fun bindAiActionDispatcher(impl: AiService): AiActionDispatcher
}

@Module
@InstallIn(SingletonComponent::class)
object AiProvidesModule {
    @Provides
    @Singleton
    fun provideAiResponseCache(): AiResponseCache = AiResponseCache()

    @Provides
    @Singleton
    fun provideAiService(
        @ApplicationContext context: Context,
        settingsRepository: AiSettingsRepository,
        secretStore: AiSecretStore,
        appSettings: AppSettingsRepository,
        okHttpClient: OkHttpClient,
        cache: AiResponseCache,
    ): AiService = AiService(
        settingsRepository = settingsRepository,
        secretStore = secretStore,
        isOffline = AiService.offlineCheck(appSettings),
        baseOkHttpClient = okHttpClient,
        isLocalNetworkPermissionMissing = { url -> LocalNetwork.isPermissionMissing(context, url) },
        cache = cache,
    )
}
