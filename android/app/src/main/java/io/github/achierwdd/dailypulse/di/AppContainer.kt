package io.github.achierwdd.dailypulse.di

import io.github.achierwdd.dailypulse.BuildConfig
import io.github.achierwdd.dailypulse.data.remote.StaticFeedClient
import io.github.achierwdd.dailypulse.data.repository.NewsDataSource
import io.github.achierwdd.dailypulse.data.repository.NewsRepository

class AppContainer(
    baseUrl: String = BuildConfig.DEFAULT_FEED_BASE_URL
) {
    private val feedClient: StaticFeedClient by lazy {
        StaticFeedClient(baseUrl = baseUrl)
    }

    val newsRepository: NewsDataSource by lazy {
        NewsRepository(feedClient = feedClient)
    }
}
