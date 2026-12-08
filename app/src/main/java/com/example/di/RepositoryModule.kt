package com.example.di

import com.example.data.ai.AiEngineRepositoryImpl
import com.example.data.repository.ChatRepositoryImpl
import com.example.data.repository.ProjectRepositoryImpl
import com.example.data.repository.SettingsRepositoryImpl
import com.example.data.repository.WebSearchRepositoryImpl
import com.example.domain.repository.AiEngineRepository
import com.example.domain.repository.ChatRepository
import com.example.domain.repository.ProjectRepository
import com.example.domain.repository.SettingsRepository
import com.example.domain.repository.WebSearchRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindAiEngineRepository(impl: AiEngineRepositoryImpl): AiEngineRepository

    @Binds
    @Singleton
    abstract fun bindChatRepository(impl: ChatRepositoryImpl): ChatRepository

    @Binds
    @Singleton
    abstract fun bindProjectRepository(impl: ProjectRepositoryImpl): ProjectRepository

    @Binds
    @Singleton
    abstract fun bindSettingsRepository(impl: SettingsRepositoryImpl): SettingsRepository

    @Binds
    @Singleton
    abstract fun bindWebSearchRepository(impl: WebSearchRepositoryImpl): WebSearchRepository
}
