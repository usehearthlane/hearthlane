package org.hearthlane.updater

import org.json.JSONObject

/** A stable official Hearthlane release that may contain an Android update. */
internal data class UpdateRelease(
    val tagName: String,
    val versionName: String,
    val downloadUrl: String,
    val sha256: String?,
    val releaseUrl: String,
)

internal class UpdateException(message: String) : Exception(message)

/**
 * Parses GitHub's latest-release response and constrains updates to the
 * official stable Hearthlane release asset:
 *
 * - the release must not be a draft or prerelease;
 * - the tag must be a plain stable `vMAJOR.MINOR.PATCH` strictly newer than the
 *   installed version;
 * - the APK asset must be `Hearthlane-<version>.apk` and its download URL must
 *   be exactly the official GitHub release download URL for that tag.
 */
internal object GithubReleaseParser {

    const val OWNER = "usehearthlane"
    const val REPO = "hearthlane"
    const val API_LATEST_RELEASE_URL =
        "https://api.github.com/repos/$OWNER/$REPO/releases/latest"
    const val RELEASE_PAGE_BASE = "https://github.com/$OWNER/$REPO/releases/tag/"
    const val DOWNLOAD_BASE = "https://github.com/$OWNER/$REPO/releases/download/"

    private val stableTag = Regex("^v(\\d+)\\.(\\d+)\\.(\\d+)$")
    private val stableVersion = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)$")
    private val sha256Digest = Regex("^sha256:([0-9a-f]{64})$")

    /**
     * Returns the newer stable official release, or null when the response is
     * not a stable release, is not newer than [currentVersionName], or does
     * not contain the exact official APK asset. Throws on malformed JSON.
     */
    fun parseLatestStable(json: String, currentVersionName: String): UpdateRelease? {
        val root = JSONObject(json)
        if (root.optBoolean("draft", false) || root.optBoolean("prerelease", false)) {
            return null
        }
        val tag = root.optString("tag_name", "").trim()
        val match = stableTag.matchEntire(tag) ?: return null
        val version = tag.removePrefix("v")
        val candidate = SemVer(
            match.groupValues[1].toLongOrNull() ?: return null,
            match.groupValues[2].toLongOrNull() ?: return null,
            match.groupValues[3].toLongOrNull() ?: return null,
        )
        val current = parseStableVersion(currentVersionName) ?: return null
        if (!candidate.isNewerThan(current)) return null

        val expectedName = "Hearthlane-$version.apk"
        val assets = root.optJSONArray("assets") ?: return null
        var apkAsset: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            if (asset.optString("name", "") == expectedName) {
                apkAsset = asset
                break
            }
        }
        val asset = apkAsset ?: return null
        if (asset.optString("state", "").let { it.isNotEmpty() && it != "uploaded" }) {
            return null
        }
        val expectedUrl = "$DOWNLOAD_BASE$tag/$expectedName"
        if (asset.optString("browser_download_url", "") != expectedUrl) {
            return null
        }
        val digestValue = if (asset.isNull("digest")) "" else asset.optString("digest", "").trim()
        val sha256 = if (digestValue.isEmpty()) {
            null
        } else {
            sha256Digest.matchEntire(digestValue.lowercase())?.groupValues?.get(1) ?: return null
        }
        return UpdateRelease(
            tagName = tag,
            versionName = version,
            downloadUrl = expectedUrl,
            sha256 = sha256,
            releaseUrl = "$RELEASE_PAGE_BASE$tag",
        )
    }

    private fun parseStableVersion(value: String): SemVer? {
        val match = stableVersion.matchEntire(value.trim().removePrefix("v")) ?: return null
        return SemVer(
            match.groupValues[1].toLongOrNull() ?: return null,
            match.groupValues[2].toLongOrNull() ?: return null,
            match.groupValues[3].toLongOrNull() ?: return null,
        )
    }

    private data class SemVer(val major: Long, val minor: Long, val patch: Long) {
        fun isNewerThan(other: SemVer): Boolean = when {
            major != other.major -> major > other.major
            minor != other.minor -> minor > other.minor
            else -> patch > other.patch
        }
    }
}
