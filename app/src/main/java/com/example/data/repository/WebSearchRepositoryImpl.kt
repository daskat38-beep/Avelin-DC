package com.example.data.repository

import android.util.Log
import com.example.data.network.api.DuckDuckGoApi
import com.example.data.network.api.GitHubSearchApi
import com.example.data.network.api.WikipediaSearchApi
import com.example.domain.model.WebSearchResult
import com.example.domain.repository.WebSearchRepository
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class WebSearchRepositoryImpl @Inject constructor(
    private val duckDuckGoApi: DuckDuckGoApi,
    private val gitHubSearchApi: GitHubSearchApi,
    private val wikipediaSearchApi: WikipediaSearchApi
) : WebSearchRepository {

    companion object {
        private const val TAG = "WebSearchRepo"
        private val HTML_TAG_REGEX = Regex("<[^>]+>")
    }

    override suspend fun search(query: String, maxResults: Int): List<WebSearchResult> = coroutineScope {
        val cleanQuery = query.trim().take(180)
        if (cleanQuery.isBlank()) return@coroutineScope emptyList()

        val ddgDeferred = async {
            runCatching { duckDuckGoApi.instantAnswer(cleanQuery) }
                .onFailure { Log.w(TAG, "DuckDuckGo search warning: ${it.javaClass.simpleName}") }
                .getOrNull()
        }
        val ghDeferred = async {
            runCatching { gitHubSearchApi.searchRepositories(cleanQuery) }
                .onFailure { Log.w(TAG, "GitHub search warning: ${it.javaClass.simpleName}") }
                .getOrNull()
        }
        val wikiDeferred = async {
            runCatching { wikipediaSearchApi.searchArticles(cleanQuery) }
                .onFailure { Log.w(TAG, "Wikipedia search warning: ${it.javaClass.simpleName}") }
                .getOrNull()
        }

        val results = mutableListOf<WebSearchResult>()

        ddgDeferred.await()?.let { ddg ->
            val abs = ddg.abstractText.orEmpty()
            val url = ddg.abstractUrl.orEmpty()
            if (abs.isNotBlank() && url.isNotBlank()) {
                results.add(
                    WebSearchResult(
                        title = ddg.heading?.ifBlank { cleanQuery } ?: cleanQuery,
                        url = url,
                        snippet = abs.take(260),
                        source = "DuckDuckGo"
                    )
                )
            }
            ddg.relatedTopics.orEmpty().take(2).forEach { topic ->
                val txt = topic.text.orEmpty()
                val tUrl = topic.firstUrl.orEmpty()
                if (txt.isNotBlank() && tUrl.isNotBlank()) {
                    results.add(
                        WebSearchResult(
                            title = txt.substringBefore(" - ").take(80),
                            url = tUrl,
                            snippet = txt.take(240),
                            source = "DuckDuckGo"
                        )
                    )
                }
            }
        }

        ghDeferred.await()?.items.orEmpty().take(2).forEach { repo ->
            val name = repo.fullName.orEmpty()
            val url = repo.htmlUrl.orEmpty()
            if (name.isNotBlank() && url.isNotBlank()) {
                val lang = repo.language ?: "Code"
                val stars = repo.stars ?: 0
                results.add(
                    WebSearchResult(
                        title = "$name ($lang · ★$stars)",
                        url = url,
                        snippet = repo.description?.take(220) ?: "GitHub open-source repository",
                        source = "GitHub"
                    )
                )
            }
        }

        wikiDeferred.await()?.query?.search.orEmpty().take(2).forEach { hit ->
            val title = hit.title.orEmpty()
            val pageId = hit.pageId
            if (title.isNotBlank() && pageId != null) {
                val cleanSnippet = hit.snippet.orEmpty().replace(HTML_TAG_REGEX, "")
                results.add(
                    WebSearchResult(
                        title = title,
                        url = "https://en.wikipedia.org/?curid=$pageId",
                        snippet = cleanSnippet.take(220),
                        source = "Wikipedia"
                    )
                )
            }
        }

        results.distinctBy { it.url }.take(maxResults)
    }
}
