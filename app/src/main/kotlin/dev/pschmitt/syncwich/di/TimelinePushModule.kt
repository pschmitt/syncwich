package dev.pschmitt.syncwich.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import dev.pschmitt.syncwich.data.repository.TimelinePush
import dev.pschmitt.syncwich.sync.TimelinePushScheduler

@Module
@InstallIn(SingletonComponent::class)
abstract class TimelinePushModule {
    @Binds abstract fun bindTimelinePush(scheduler: TimelinePushScheduler): TimelinePush
}
