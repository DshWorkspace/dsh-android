package dev.dsh.mobile

import java.net.URI

/** 初次配对可能携带片段凭据。只持久化服务路径与模式，避免在日志或下次启动时重放它。 */
class Endpoint private constructor(val url: String, val origin: String, val home: String) {
    val cleartext get() = origin.startsWith("http://")

    fun owns(value: String): Boolean = parse(value)?.origin == origin

    companion object {
        private val mode = Regex("mode=[A-Za-z0-9._:+%-]+")
        private val hostPort = Regex("""(?:\[[0-9a-fA-F:]+]|[A-Za-z0-9.-]+):[0-9]+(?:[/?#].*)?""")

        /** 只给手工输入的主机补协议。网页发起的导航必须自带有效的 HTTP(S) 协议。 */
        fun fromInput(text: String): Endpoint? {
            val value = text.trim()
            return when {
                "://" in value -> parse(value)
                hostPort.matches(value) -> parse("http://$value")
                value.startsWith("/") || ':' in value -> null
                else -> parse("https://$value")
            }
        }

        fun parse(value: String): Endpoint? {
            val uri = try { URI(value) } catch (_: java.net.URISyntaxException) { return null }
            val scheme = uri.scheme?.lowercase()
            if (scheme != "http" && scheme != "https") return null
            val host = uri.host?.lowercase() ?: return null
            if (uri.rawUserInfo != null || uri.rawAuthority.endsWith(':')) return null
            val port = uri.port
            if (port != -1 && port !in 1..65535) return null
            val default = if (scheme == "http") 80 else 443
            val origin = "$scheme://$host" + if (port == -1 || port == default) "" else ":$port"
            val path = uri.rawPath.ifEmpty { "/" }
            val selected = uri.rawQuery?.split('&')?.firstOrNull(mode::matches)
            val home = origin + path + (selected?.let { "?$it" } ?: "")
            return Endpoint(value, origin, home)
        }
    }
}
