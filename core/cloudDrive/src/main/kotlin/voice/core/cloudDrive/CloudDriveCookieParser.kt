package voice.core.cloudDrive

import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

public data class CloudDriveCookie(
  val name: String,
  val value: String,
  val expiresAtMillis: Long,
)

/**
 * Parses one `Set-Cookie` header without `okhttp3.Cookie.parse`, because this
 * app ships without OkHttp's `PublicSuffixDatabase.list` resource and any
 * `Domain=` attribute would throw `IllegalStateException`.
 */
public fun parseCloudDriveSetCookie(
  host: String,
  header: String,
  nowMillis: Long = System.currentTimeMillis(),
): CloudDriveCookie? {
  val segments = header.split(';')
  val pair = segments.firstOrNull()?.trim().orEmpty()
  val separator = pair.indexOf('=')
  if (separator <= 0) return null
  val name = pair.substring(0, separator).trim()
  val value = pair.substring(separator + 1).trim()
  if (name.isEmpty()) return null

  var domain: String? = null
  var maxAgeSeconds: Long? = null
  var expiresAtMillis: Long? = null
  segments.drop(1).forEach { segment ->
    val attribute = segment.trim()
    if (attribute.isEmpty()) return@forEach
    val eq = attribute.indexOf('=')
    val key = (if (eq < 0) attribute else attribute.substring(0, eq)).trim().lowercase(Locale.ROOT)
    val raw = if (eq < 0) "" else attribute.substring(eq + 1).trim()
    when (key) {
      "domain" -> domain = raw.removePrefix(".").lowercase(Locale.ROOT).takeIf { it.isNotEmpty() }
      "max-age" -> maxAgeSeconds = raw.toLongOrNull()
      "expires" -> expiresAtMillis = parseHttpDate(raw)
      else -> Unit
    }
  }

  val normalizedHost = host.lowercase(Locale.ROOT)
  val scopedDomain = domain
  if (scopedDomain != null) {
    if (!scopedDomain.contains('.')) return null
    if (normalizedHost != scopedDomain && !normalizedHost.endsWith(".$scopedDomain")) return null
  }

  val expiresAt = when {
    maxAgeSeconds != null && maxAgeSeconds <= 0L -> 0L
    maxAgeSeconds != null -> {
      if (maxAgeSeconds > (Long.MAX_VALUE - nowMillis) / 1000L) {
        Long.MAX_VALUE
      } else {
        nowMillis + maxAgeSeconds * 1000L
      }
    }
    expiresAtMillis != null -> expiresAtMillis
    else -> Long.MAX_VALUE
  }
  return CloudDriveCookie(name = name, value = value, expiresAtMillis = expiresAt)
}

private fun parseHttpDate(raw: String): Long? {
  if (raw.isBlank()) return null
  for (pattern in HTTP_DATE_PATTERNS) {
    val formatter = SimpleDateFormat(pattern, Locale.US).apply {
      isLenient = false
      timeZone = GMT
    }
    val parsed = runCatching { formatter.parse(raw)?.time }.getOrNull()
    if (parsed != null) return parsed
  }
  return null
}

private val GMT: TimeZone = TimeZone.getTimeZone("GMT")
private val HTTP_DATE_PATTERNS = listOf(
  "EEE, dd MMM yyyy HH:mm:ss zzz",
  "EEE, dd-MMM-yy HH:mm:ss zzz",
  "EEE, dd-MMM-yyyy HH:mm:ss zzz",
  "EEE MMM d HH:mm:ss yyyy",
)
