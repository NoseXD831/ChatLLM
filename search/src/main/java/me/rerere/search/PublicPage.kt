package me.rerere.search

import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup

internal fun publicAddress(address: InetAddress): Boolean {
    val b = address.address.map { it.toInt() and 255 }
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
        address.isSiteLocalAddress || address.isMulticastAddress) return false
    if (b.size == 16) return b[0] in 32..63 && !(b[0] == 32 && b[1] in 1..2)
    return b[0] in 1..223 && !(b[0] == 100 && b[1] in 64..127) &&
        !(b[0] == 192 && b[1] in listOf(0, 88)) && !(b[0] == 198 && b[1] in listOf(18,19,51)) &&
        !(b[0] == 203 && b[1] == 0) && address.hostAddress != "168.63.129.16"
}

private val reader by lazy {
    OkHttpClient.Builder().proxy(Proxy.NO_PROXY).followRedirects(false).followSslRedirects(false)
        .callTimeout(15, TimeUnit.SECONDS)
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = Dns.SYSTEM.lookup(hostname)
                if (addresses.isEmpty() || !addresses.all(::publicAddress)) throw UnknownHostException("Non-public host")
                return addresses
            }
        }).build()
}

internal suspend fun readPublicPage(raw: String): ScrapedResult {
    val url = raw.toHttpUrl()
    require(url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty())
    // OkHttp can bypass DNS for literal addresses. Accept DNS names only.
    require(':' !in url.host && url.host.any { it.isLetter() } && '.' in url.host)
    return reader.newCall(Request.Builder().url(url).build()).await().use { response ->
        require(response.isSuccessful) { "Page HTTP ${response.code}" }
        val type = response.body.contentType()
        require(type?.type == "text" && type.subtype in setOf("html", "plain"))
        val stream = response.body.source()
        require(!stream.request(2_097_153L)) { "Page exceeds 2 MiB" }
        val html = stream.readString(type.charset() ?: Charsets.UTF_8)
        val doc = Jsoup.parse(html, url.toString())
        doc.select("script,style,noscript,iframe,form,template,[hidden],nav,footer").remove()
        val content = (doc.selectFirst("article,main") ?: doc.body()).text()
        require(content.isNotBlank()) { "No static content" }
        ScrapedResult(listOf(ScrapedResultUrl(url.toString(), content.take(32000),
            ScrapedResultMetadata(doc.title(), doc.selectFirst("meta[name=description]")?.attr("content"),
                doc.selectFirst("html")?.attr("lang"), doc.selectFirst("time[datetime]")?.attr("datetime")))))
    }
}
