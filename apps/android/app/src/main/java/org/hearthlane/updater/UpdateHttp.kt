package org.hearthlane.updater

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

internal interface UpdateHttpClient {
    fun fetchText(url: String): String
    fun download(url: String, destination: File)
}

/**
 * Minimal HTTPS client for the GitHub release API and its official APK asset.
 * Redirects are followed by HttpURLConnection only over HTTPS; the final APK is
 * additionally verified by SHA-256 (when GitHub supplies a digest), package
 * name, versionCode and signing identity before it can reach PackageInstaller.
 */
internal class HttpUrlConnectionUpdateHttpClient(
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 60_000,
    private val maxDownloadBytes: Long = DEFAULT_MAX_DOWNLOAD_BYTES,
) : UpdateHttpClient {

    override fun fetchText(url: String): String {
        val connection = open(url, accept = "application/vnd.github+json")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("GitHub release lookup failed: HTTP ${connection.responseCode}")
            }
            return connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }

    override fun download(url: String, destination: File) {
        val connection = open(url, accept = "application/octet-stream")
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                throw IOException("Update download failed: HTTP ${connection.responseCode}")
            }
            if (connection.contentLengthLong > maxDownloadBytes) {
                throw IOException("Update APK is too large")
            }
            destination.parentFile?.mkdirs()
            var total = 0L
            connection.inputStream.use { input ->
                FileOutputStream(destination).use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        total += read
                        if (total > maxDownloadBytes) {
                            throw IOException("Update APK is too large")
                        }
                        output.write(buffer, 0, read)
                    }
                    output.flush()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun open(url: String, accept: String): HttpURLConnection {
        val parsed = URL(url)
        if (!parsed.protocol.equals("https", ignoreCase = true)) {
            throw IOException("Update URL must use HTTPS")
        }
        val connection = parsed.openConnection() as HttpURLConnection
        connection.connectTimeout = connectTimeoutMs
        connection.readTimeout = readTimeoutMs
        connection.instanceFollowRedirects = true
        connection.requestMethod = "GET"
        connection.setRequestProperty("Accept", accept)
        connection.setRequestProperty("User-Agent", "Hearthlane-Android")
        return connection
    }

    private companion object {
        const val DEFAULT_MAX_DOWNLOAD_BYTES = 250L * 1024L * 1024L
    }
}

internal object UpdateCrypto {
    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
