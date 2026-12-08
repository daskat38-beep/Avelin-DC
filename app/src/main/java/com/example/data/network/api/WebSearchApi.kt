package com.example.data.network.api

import com.squareup.moshi.Json
import com.squareup.moshi.JsonClass
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

@JsonClass(generateAdapter = true)
data class DuckDuckGoResponse(
    @Json(name = "Heading") val heading: String? = null,
    @Json(name = "AbstractText") val abstractText: String? = null,
    @Json(name = "AbstractURL") val abstractUrl: String? = null,
    @Json(name = "RelatedTopics") val relatedTopics: List<DuckDuckGoTopic>? = null
)

@JsonClass(generateAdapter = true)
data class DuckDuckGoTopic(
    @Json(name = "Text") val text: String? = null,
    @Json(name = "FirstURL") val firstUrl: String? = null
)

@JsonClass(generateAdapter = true)
data class GitHubRepoSearchResponse(
    @Json(name = "items") val items: List<GitHubRepoItem>? = null
)

@JsonClass(generateAdapter = true)
data class GitHubRepoItem(
    @Json(name = "full_name") val fullName: String? = null,
    @Json(name = "html_url") val htmlUrl: String? = null,
    @Json(name = "description") val description: String? = null,
    @Json(name = "language") val language: String? = null,
    @Json(name = "stargazers_count") val stars: Int? = null
)

@JsonClass(generateAdapter = true)
data class WikipediaSearchResponse(
    @Json(name = "query") val query: WikipediaQuery? = null
)

@JsonClass(generateAdapter = true)
data class WikipediaQuery(
    @Json(name = "search") val search: List<WikipediaHit>? = null
)

@JsonClass(generateAdapter = true)
data class WikipediaHit(
    @Json(name = "title") val title: String? = null,
    @Json(name = "snippet") val snippet: String? = null,
    @Json(name = "pageid") val pageId: Long? = null
)

interface DuckDuckGoApi {
    @GET("?format=json&no_html=1&skip_disambig=1")
    suspend fun instantAnswer(@Query("q") query: String): DuckDuckGoResponse
}

interface GitHubSearchApi {
    @GET("search/repositories")
    suspend fun searchRepositories(
        @Query("q") query: String,
        @Query("sort") sort: String = "stars",
        @Query("per_page") perPage: Int = 3,
        @Header("Accept") accept: String = "application/vnd.github+json"
    ): GitHubRepoSearchResponse
}

interface WikipediaSearchApi {
    @GET("w/api.php?action=query&list=search&format=json&utf8=1&srlimit=3")
    suspend fun searchArticles(@Query("srsearch") query: String): WikipediaSearchResponse
}
