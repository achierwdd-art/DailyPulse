package io.github.achierwdd.dailypulse.di

import android.content.Context
import io.github.achierwdd.dailypulse.BuildConfig
import io.github.achierwdd.dailypulse.data.local.DailyPulseDatabase
import io.github.achierwdd.dailypulse.data.local.LocalNewsStore
import io.github.achierwdd.dailypulse.data.local.RoomLocalNewsStore
import io.github.achierwdd.dailypulse.data.remote.StaticFeedClient
import io.github.achierwdd.dailypulse.data.repository.NewsDataSource
import io.github.achierwdd.dailypulse.data.repository.NewsRepository

class AppContainer(
    context: Context,
    baseUrl: String = BuildConfig.DEFAULT_FEED_BASE_URL
) {
    private val appContext = context.applicationContext

    val database: DailyPulseDatabase by lazy {
        DailyPulseDatabase.create(appContext)
    }

    private val localNewsStore: LocalNewsStore by lazy {
        RoomLocalNewsStore(database)
    }

    private val feedClient: StaticFeedClient by lazy {
        StaticFeedClient(baseUrl = baseUrl)
    }

    val newsRepository: NewsDataSource by lazy {
        NewsRepository(
            feedClient = feedClient,
            localStore = localNewsStore
        )
    }
}
