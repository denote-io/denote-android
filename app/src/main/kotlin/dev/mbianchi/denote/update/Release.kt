package dev.mbianchi.denote.update

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A published version of this app, newer than the installed one. */
data class Release(val version: String, val url: String, val size: Long, val sha256: String)

@Serializable
private data class GitHubRelease(
    @SerialName("tag_name") val tag: String,
    val draft: Boolean = false,
    val prerelease: Boolean = false,
    val assets: List<GitHubAsset> = emptyList(),
)

@Serializable
private data class GitHubAsset(
    val name: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val url: String,
)

private const val MAX_APK_BYTES = 200L * 1024 * 1024
private val json = Json { ignoreUnknownKeys = true }
private val sha256 = Regex("sha256:([0-9a-f]{64})")
private val versionName = Regex("""v?(\d{1,4})\.(\d{1,3})\.(\d{1,3})""")

private fun versionOf(text: String): List<Int>? =
    versionName.matchEntire(text)?.groupValues?.drop(1)?.map(String::toInt)

internal fun isNewer(candidate: String, installed: String): Boolean {
    val new = versionOf(candidate) ?: return false
    val old = versionOf(installed) ?: return false
    return new.zip(old).firstOrNull { (a, b) -> a != b }?.let { (a, b) -> a > b } ?: false
}

/**
 * The update in GitHub's answer for the latest release, or null when [installed]
 * is up to date. Throws when a newer release has no APK that can be verified.
 */
internal fun parseRelease(body: String, installed: String, downloads: String): Release? {
    val latest = json.decodeFromString(GitHubRelease.serializer(), body)
    if (latest.draft || latest.prerelease || !isNewer(latest.tag, installed)) return null
    val version = latest.tag.removePrefix("v")
    val apk = latest.assets.singleOrNull { it.name.endsWith(".apk") }
        ?: error("Version $version has no single APK")
    val digest = apk.digest?.let(sha256::matchEntire)?.groupValues?.get(1)
        ?: error("The APK of version $version has no SHA-256")
    check(apk.url.startsWith(downloads)) { "The APK of version $version is not hosted with the releases" }
    check(apk.size in 1..MAX_APK_BYTES) { "The APK of version $version has an implausible size" }
    return Release(version, apk.url, apk.size, digest)
}
