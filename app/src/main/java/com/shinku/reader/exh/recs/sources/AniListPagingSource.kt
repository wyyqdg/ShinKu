package com.shinku.reader.exh.recs.sources

import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.data.source.NoResultsException
import com.shinku.reader.domain.manga.model.Manga
import com.shinku.reader.i18n.sy.SYMR
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.network.POST
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody

class AniListPagingSource(manga: Manga) : TrackerRecommendationPagingSource(
    "https://graphql.anilist.co/", manga,
) {
    override val name: String
        get() = "AniList"

    override val category: StringResource
        get() = SYMR.strings.community_recommendations

    override val associatedTrackerId: Long
        get() = trackerManager.aniList.id

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    private fun JsonObject.synonyms(): List<String> = (this["synonyms"] as? JsonArray).orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank) }

    private fun getTitle(obj: JsonObject): String? {
        val titles = obj["title"] as? JsonObject
        val romaji = titles?.text("romaji")
        return titles?.text("english")
            ?: romaji?.takeIf { obj.text("countryOfOrigin") == "JP" }
            ?: obj.synonyms().firstOrNull()
            ?: romaji
            ?: titles?.text("native")
    }

    private suspend fun getRecs(
        query: String,
        variables: JsonObject,
        filter: List<JsonObject>.() -> List<JsonObject> = { this },
    ): List<SManga> {
        val payload = buildJsonObject {
            put("query", query)
            put("variables", variables)
        }
        val payloadBody = payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType())

        val data = with(json) {
            client.newCall(POST(endpoint, body = payloadBody)).awaitSuccess()
                .parseAs<JsonObject>()
        }

        val page = (data["data"] as? JsonObject)?.get("Page") as? JsonObject
        val media = (page?.get("media") as? JsonArray).orEmpty()
            .filterIsInstance<JsonObject>()
            .ifEmpty { throw NoResultsException() }
            .filter()

        return media.flatMap { item ->
            val recommendations = item["recommendations"] as? JsonObject
            (recommendations?.get("edges") as? JsonArray).orEmpty()
        }.mapNotNull { edge ->
            val rec = (edge as? JsonObject)
                ?.get("node")?.let { it as? JsonObject }
                ?.get("mediaRecommendation")?.let { it as? JsonObject }
                ?: return@mapNotNull null
            val siteUrl = rec.text("siteUrl") ?: return@mapNotNull null
            val coverUrl = (rec["coverImage"] as? JsonObject)?.text("large")
            val recTitle = getTitle(rec) ?: return@mapNotNull null
            logcat { "ANILIST > RECOMMENDATION: $recTitle" }
            SManga(
                title = recTitle,
                thumbnail_url = coverUrl,
                initialized = true,
                url = siteUrl,
            )
        }
    }

    override suspend fun getRecsById(id: String): List<SManga> {
        val query =
            """
            |query Recommendations(${'$'}id: Int!) {
                |Page {
                    |media(id: ${'$'}id, type: MANGA) {
                        |recommendations {
                            |edges {
                                |node {
                                    |mediaRecommendation {
                                        |countryOfOrigin
                                        |siteUrl
                                        |title {
                                            |romaji
                                            |english
                                            |native
                                        |}
                                        |synonyms
                                        |coverImage {
                                            |large
                                        |}
                                    |}
                                |}
                            |}
                        |}
                    |}
                |}
            |}
            |
            """.trimMargin()
        val variables = buildJsonObject {
            put("id", id)
        }

        return getRecs(
            query = query,
            variables = variables,
        )
    }

    override suspend fun getRecsBySearch(search: String): List<SManga> {
        val query =
            """
            |query Recommendations(${'$'}search: String!) {
                |Page {
                    |media(search: ${'$'}search, type: MANGA) {
                        |title {
                            |romaji
                            |english
                            |native
                        |}
                        |synonyms
                        |recommendations {
                            |edges {
                                |node {
                                    |mediaRecommendation {
                                        |countryOfOrigin
                                        |siteUrl
                                        |title {
                                            |romaji
                                            |english
                                            |native
                                        |}
                                        |synonyms
                                        |coverImage {
                                            |large
                                        |}
                                    |}
                                |}
                            |}
                        |}
                    |}
                |}
            |}
            |
            """.trimMargin()
        val variables = buildJsonObject {
            put("search", search)
        }
        return getRecs(
            query = query,
            variables = variables,
            filter = {
                val matched = filter { item ->
                    val titles = item["title"] as? JsonObject
                    listOf("romaji", "english", "native").any { titles?.text(it)?.contains(search, true) == true } ||
                        item.synonyms().any { it.contains(search, true) }
                }
                matched.ifEmpty { take(1) }
            },
        )
    }
}
