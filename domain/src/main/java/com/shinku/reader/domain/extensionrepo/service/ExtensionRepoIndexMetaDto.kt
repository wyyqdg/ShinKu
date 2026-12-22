@file:OptIn(kotlinx.serialization.ExperimentalSerializationApi::class)

package com.shinku.reader.domain.extensionrepo.service

import com.shinku.reader.domain.extensionrepo.model.ExtensionRepo
import com.shinku.reader.domain.extensionrepo.model.normalizeSigningKeyFingerprint
import kotlinx.serialization.Serializable
import kotlinx.serialization.protobuf.ProtoNumber

@Serializable
internal data class ExtensionRepoIndexMetaDto(
    @ProtoNumber(1) val name: String = "",
    @ProtoNumber(2) val badgeLabel: String = "",
    @ProtoNumber(3) val signingKey: String = "",
    @ProtoNumber(4) val contact: Contact? = null,
    @ProtoNumber(5) val iconUrl: String = "",
) {
    @Serializable
    data class Contact(
        @ProtoNumber(1) val website: String = "",
        @ProtoNumber(2) val discord: String? = null,
    )

    fun toExtensionRepo(baseUrl: String): ExtensionRepo? {
        val repoName = name.trim().takeIf { it.isNotBlank() } ?: return null
        val fingerprint = normalizeSigningKeyFingerprint(signingKey) ?: return null
        return ExtensionRepo(
            baseUrl = baseUrl,
            name = repoName,
            shortName = badgeLabel.trim().takeIf { it.isNotBlank() },
            website = contact?.website?.trim().orEmpty(),
            signingKeyFingerprint = fingerprint,
            iconUrl = iconUrl.trim().takeIf { it.isNotBlank() },
        )
    }
}
