package com.shinku.reader.exh.recs.sources

import com.shinku.reader.core.common.util.system.logcat
import com.shinku.reader.domain.manga.model.Manga
import com.shinku.reader.i18n.sy.SYMR
import dev.icerock.moko.resources.StringResource
import eu.kanade.tachiyomi.network.GET
import eu.kanade.tachiyomi.network.awaitSuccess
import eu.kanade.tachiyomi.network.parseAs
import eu.kanade.tachiyomi.source.model.SManga
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl

class MyAnimeListPagingSource(manga: Manga) : TrackerRecommendationPagingSource(
    "https://api.jikan.moe/v4/", manga,
) {
    override val name: String
        get() = "MyAnimeList"

    override val category: StringResource
        get() = SYMR.strings.community_recommendations

    override val associatedTrackerId: Long
        get() = trackerManager.myAnimeList.id

    override suspend fun getRecsById(id: String): List<SManga> {
        val apiUrl = endpoint.toHttpUrl()
            .newBuilder()
            .addPathSegment("manga")
            .addPathSegment(id)
            .addPathSegment("recommendations")
            .build()

        val data = with(json) { client.newCall(GET(apiUrl)).awaitSuccess().parseAs<JsonObject>() }
        return (data["data"] as? JsonArray).orEmpty().mapNotNull { item ->
            val rec = (item as? JsonObject)?.get("entry") as? JsonObject ?: return@mapNotNull null
            val title = rec.text("title") ?: return@mapNotNull null
            val url = rec.text("url") ?: return@mapNotNull null
            logcat { "MYANIMELIST > RECOMMENDATION: $title" }
            SManga(
                title = title,
                url = url,
                thumbnail_url = (rec["images"] as? JsonObject)?.let(::getImage),
                initialized = true,
            )
        }
    }

    private fun JsonObject.text(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }

    fun getImage(imageObject: JsonObject): String? {
        return (imageObject["webp"] as? JsonObject)?.text("image_url")
            ?: (imageObject["jpg"] as? JsonObject)?.text("image_url")
    }

    override suspend fun getRecsBySearch(search: String): List<SManga> {
        val url = endpoint.toHttpUrl()
            .newBuilder()
            .addPathSegment("manga")
            .addQueryParameter("q", search)
            .build()

        val data = with(json) {
            client.newCall(GET(url)).awaitSuccess()
                .parseAs<JsonObject>()
        }
        val first = (data["data"] as? JsonArray)?.firstOrNull() as? JsonObject
        val malId = first?.text("mal_id") ?: return emptyList()
        return getRecsById(malId)
    }
}
