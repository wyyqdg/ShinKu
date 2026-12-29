package com.shinku.reader.domain.extensionrepo.model

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

class ExtensionRepoAddress private constructor(val baseUrl: String, val indexFile: String?) {
    companion object {
        fun supportedIndexFile(file: String?): String? = when (file) {
            "index.pb", "index.min.json", "index.json" -> file
            else -> null
        }

        fun parse(input: String): ExtensionRepoAddress? {
            val url = input.trim().toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return null
            val builder = url.newBuilder().query(null).fragment(null)
            if (url.host == "github.com" && url.pathSegments.getOrNull(2) == "blob") {
                builder.setPathSegment(2, "raw")
            }
            val normalized = builder.build().toString().trimEnd('/')
            val last = url.encodedPath.trimEnd('/').substringAfterLast('/')
            val indexFile = supportedIndexFile(last)
            val baseUrl = if (indexFile != null || last == "repo.json") {
                normalized.substringBeforeLast('/').trimEnd('/')
            } else {
                normalized
            }
            return ExtensionRepoAddress(baseUrl, indexFile)
        }
    }
}
