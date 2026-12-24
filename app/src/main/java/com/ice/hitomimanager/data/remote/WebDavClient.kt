package com.ice.hitomimanager.data.remote

import okhttp3.Call
import kotlinx.coroutines.CancellationException
import java.net.ConnectException
import java.net.UnknownHostException
import java.io.IOException
import okhttp3.Response
import okhttp3.HttpUrl
import okhttp3.Credentials
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import com.ice.hitomimanager.data.model.LibrarySource
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.SocketTimeoutException
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.DocumentBuilderFactory

class WebDavClient private constructor(
    private val clientCache: ConcurrentHashMap<ClientKey, OkHttpClient>,
    private val scanning: Boolean
) {
    constructor() : this(ConcurrentHashMap(), false)

    // One scan runs one network operation at a time; it never owns the shared pool.
    @Volatile private var pending: Call? = null
    @Volatile private var cancelled = false

    internal fun forScan() = WebDavClient(clientCache, true)

    internal fun cancelScan() {
        cancelled = true
        pending?.cancel()
    }

    private inline fun <T> request(source: LibrarySource, builder: Request.Builder, read: (Response) -> T): T {
        val call = client(source).newCall(builder.build())
        if (!scanning) return call.execute().use(read)
        pending = call
        try {
            if (cancelled) throw CancellationException("扫描已停止")
            return call.execute().use(read)
        } finally {
            pending = null
        }
    }

    private val xmlFactory by lazy {
        DocumentBuilderFactory.newInstance().apply {
            isNamespaceAware = true
            runCatching { setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
            runCatching { setFeature("http://xml.org/sax/features/external-general-entities", false) }
            runCatching { setFeature("http://xml.org/sax/features/external-parameter-entities", false) }
            runCatching { isXIncludeAware = false }
            runCatching { isExpandEntityReferences = false }
        }
    }

    fun normalizeBaseUrl(value: String): String {
        val trimmed = value.trim().trimEnd('/')
        require(trimmed.isNotEmpty()) { "WebDAV 服务器地址不能为空" }
        val address = if ("://" in trimmed) trimmed else "https://$trimmed"
        val url = address.toHttpUrlOrNull() ?: error("WebDAV 服务器地址无效")
        require(url.isHttps) { "WebDAV 要求 HTTPS，请检查服务器地址" }
        require(url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null) {
            "WebDAV 地址不能包含账号密码、查询参数或片段"
        }
        return url.toString().trimEnd('/')
    }

    fun validateSource(source: LibrarySource) {
        normalizeBaseUrl(source.webDavBaseUrl.orEmpty())
        require(source.webDavRootPath.orEmpty().split('/').none { it == "." || it == ".." }) {
            "扫描根路径不能包含 . 或 .."
        }
    }

    fun authHeaders(source: LibrarySource, password: String?, url: String): Map<String, String> {
        val base = source.webDavBaseUrl.orEmpty().toHttpUrl()
        require(sameServer(base, url.toHttpUrl())) { "WebDAV 文件地址与当前服务器不符，请重新扫描" }
        if (password.isNullOrBlank()) {
            require(source.webDavUsername.isNullOrBlank()) { "网络盘密码不可用，请在目录设置中重新输入" }
            return emptyMap()
        }
        require(base.isHttps) { "WebDAV 认证要求 HTTPS" }
        val username = source.webDavUsername.orEmpty().trim()
        return mapOf("Authorization" to Credentials.basic(username, password, Charsets.UTF_8))
    }

    fun buildUrl(source: LibrarySource, path: String): String {
        val base = normalizeBaseUrl(source.webDavBaseUrl.orEmpty())
        val segments = listOf(source.webDavRootPath.orEmpty(), path).flatMap { it.split('/') }.filter { it.isNotEmpty() }
        if (segments.isEmpty()) return base
        val builder = base.toHttpUrl().newBuilder()
        segments.forEach { part ->
            require(part != "." && part != "..") { "WebDAV 路径无效" }
            builder.addPathSegment(part)
        }
        return builder.build().toString()
    }

    fun listUrl(source: LibrarySource, password: String?, url: String): List<WebDavEntry> {
        validateSource(source)
        val requestBody = ByteArray(0).toRequestBody("application/xml".toMediaType())
        val builder = Request.Builder()
            .url(url)
            .method("PROPFIND", requestBody)
            .header("Depth", "1")
            .header("Accept", "application/xml,text/xml,*/*")
            .header("User-Agent", "HitomiManager/1.0")
        authHeaders(source, password, url).forEach(builder::header)
        return executeWithReadableErrors(source, url) {
            request(source, builder) { response ->
                if (!response.isSuccessful) error(httpError(source, url, response))
                val bytes = response.body?.bytes() ?: error("WebDAV 返回的目录响应为空")
                parseMultistatus(bytes, response.request.url.toString())
            }
        }
    }

    fun readRange(
        source: LibrarySource,
        password: String?,
        url: String,
        start: Long,
        endInclusive: Long
    ): ByteArray {
        require(start >= 0L && endInclusive >= start && endInclusive - start < Int.MAX_VALUE)
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=$start-$endInclusive")
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "HitomiManager/1.0")
        authHeaders(source, password, url).forEach(builder::header)
        return executeWithReadableErrors(source, url) {
            request(source, builder) { response ->
                if (response.code == 200) {
                    throw RangeNotSupportedException("WebDAV 服务器忽略了 Range 请求（HTTP 200）")
                }
                if (response.code != 206) {
                    throw IllegalStateException(httpError(source, url, response))
                }
                val contentRange = response.header("Content-Range").orEmpty()
                val match = CONTENT_RANGE.matchEntire(contentRange.trim())
                val parsedStart = match?.groupValues?.getOrNull(1)?.toLongOrNull()
                val parsedEnd = match?.groupValues?.getOrNull(2)?.toLongOrNull()
                val total = match?.groupValues?.getOrNull(3)?.toLongOrNull()
                if (parsedStart != start || parsedEnd != endInclusive || (total != null && endInclusive >= total)) {
                    throw RangeNotSupportedException("WebDAV 返回了无效 Content-Range：$contentRange")
                }
                val body = response.body ?: error("WebDAV Range 响应体为空")
                val expected = endInclusive - start + 1L
                if (body.contentLength() >= 0L && body.contentLength() != expected) {
                    throw RangeNotSupportedException("WebDAV Range 长度不一致：期望 $expected，实际 ${body.contentLength()}")
                }
                // Never load an unbounded response if the server ignores the requested length.
                val input = body.source()
                if (!input.request(expected) || input.request(expected + 1)) {
                    throw RangeNotSupportedException("WebDAV 返回的分段大小与请求不一致")
                }
                input.readByteArray(expected)
            }
        }
    }

    fun contentLength(source: LibrarySource, password: String?, url: String): Long {
        val builder = Request.Builder()
            .url(url)
            .head()
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "HitomiManager/1.0")
        authHeaders(source, password, url).forEach(builder::header)
        return executeWithReadableErrors(source, url) {
            request(source, builder) { response ->
                if (!response.isSuccessful) {
                    error(httpError(source, url, response))
                }
                response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0L }
                    ?: error("WebDAV 未返回文件大小，无法随机读取压缩包")
            }
        }
    }

    fun download(
        source: LibrarySource,
        password: String?,
        url: String,
        target: File,
        expectedSize: Long,
        onProgress: (Long, Long) -> Unit
    ) {
        val builder = Request.Builder()
            .url(url)
            .get()
            .header("Accept-Encoding", "identity")
            .header("User-Agent", "HitomiManager/1.0")
        authHeaders(source, password, url).forEach(builder::header)
        executeWithReadableErrors(source, url) {
            request(source, builder) { response ->
                if (!response.isSuccessful) {
                    error(httpError(source, url, response))
                }
                val body = response.body ?: error("WebDAV 下载响应体为空")
                val total = body.contentLength().takeIf { it > 0L } ?: expectedSize
                target.parentFile?.mkdirs()
                FileOutputStream(target).use { output ->
                    body.byteStream().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        var done = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            done += count
                            onProgress(done, total)
                        }
                    }
                }
            }
        }
    }

    private inline fun <T> executeWithReadableErrors(
        source: LibrarySource,
        url: String,
        block: () -> T
    ): T {
        try {
            return block()
        } catch (error: RangeNotSupportedException) {
            throw error
        } catch (error: UnknownHostException) {
            throw IllegalStateException("找不到 WebDAV 服务器，请检查主机名：${source.webDavBaseUrl}", error)
        } catch (error: ConnectException) {
            throw IllegalStateException("无法连接 WebDAV 服务器，请检查地址和端口：${source.webDavBaseUrl}", error)
        } catch (error: SocketTimeoutException) {
            throw IllegalStateException("WebDAV 连接或读取超时：${error.message ?: "timeout"}", error)
        } catch (error: SSLException) {
            throw IllegalStateException(certError(source), error)
        } catch (error: IllegalArgumentException) {
            throw IllegalStateException("WebDAV 返回或请求地址无效：$url；${error.message.orEmpty()}", error)
        }
    }

    private fun certError(source: LibrarySource): String =
        "WebDAV 证书或 HTTPS 连接异常，请检查“${source.name}”的服务器地址与证书设置"

    private fun httpError(source: LibrarySource, url: String, response: Response): String = buildString {
        val code = response.code
        val message = response.message
        val body = runCatching { response.peekBody(2048).string() }.getOrNull()
        when (code) {
            401, 403 -> append("WebDAV 认证失败或无权限")
            404 -> append("WebDAV 路径不存在")
            405, 501 -> append("WebDAV 服务不支持 ${response.request.method}")
            else -> append("WebDAV 请求失败")
        }
        append("（HTTP $code")
        if (message.isNotBlank()) append(" $message")
        append("）\n请求 URL：").append(url)
        append("\n服务器：").append(source.webDavBaseUrl.orEmpty())
        append("\n根路径：").append(source.webDavRootPath.orEmpty().ifBlank { "/" })
        body?.replace(Regex("\\s+"), " ")?.trim()?.take(300)?.takeIf(String::isNotBlank)?.let {
            append("\n响应片段：").append(it)
        }
    }

    private fun client(source: LibrarySource): OkHttpClient {
        val key = ClientKey(
            source.connectTimeoutSeconds.coerceIn(5, 300),
            source.readTimeoutSeconds.coerceIn(5, 600),
            source.webDavAllowInsecureTls
        )
        return clientCache.getOrPut(key) {
            val builder = OkHttpClient.Builder()
                .followRedirects(false)
                .addInterceptor { chain ->
                    val request = chain.request()
                    var response = chain.proceed(request)
                    var redirects = 0
                    while (response.isRedirect) {
                        val location = response.header("Location") ?: break
                        val next = response.request.url.resolve(location)
                        response.close()
                        if (next == null || !sameServer(request.url, next)) {
                            throw IOException("WebDAV 重定向到了其他服务器，请检查服务器地址")
                        }
                        if (++redirects > 5) throw IOException("WebDAV 重定向次数过多")
                        // Preserve PROPFIND and Depth when a server appends a trailing slash.
                        response = chain.proceed(request.newBuilder().url(next).build())
                    }
                    response
                }
                .connectTimeout(key.connect.toLong(), TimeUnit.SECONDS)
                .readTimeout(key.read.toLong(), TimeUnit.SECONDS)
            if (key.insecure) {
                val trustManager = object : X509TrustManager {
                    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
                    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
                }
                val context = SSLContext.getInstance("TLS")
                context.init(null, arrayOf(trustManager), SecureRandom())
                builder.sslSocketFactory(context.socketFactory, trustManager)
                builder.hostnameVerifier { _, _ -> true }
            }
            builder.build()
        }
    }

    internal fun parseMultistatus(bytes: ByteArray, requestUrl: String): List<WebDavEntry> {
        val builder = synchronized(xmlFactory) { xmlFactory.newDocumentBuilder() }
        val document = builder.parse(ByteArrayInputStream(bytes))
        require(document.documentElement.localName == "multistatus") { "WebDAV 未返回目录列表，请检查服务器地址与登录状态" }
        val request = requestUrl.toHttpUrl()
        val directory = request.newBuilder().apply {
            if (!request.encodedPath.endsWith('/')) addPathSegment("")
        }.build()
        val parent = request.pathSegments.dropLastWhile { it.isEmpty() }
        val responses = document.getElementsByTagNameNS("*", "response")
        require(responses.length > 0) { "WebDAV 返回的目录响应不完整，请重试" }
        val entries = linkedMapOf<String, WebDavEntry>()
        for (index in 0 until responses.length) {
            val element = responses.item(index) as? Element ?: continue
            val href = element.childText("href") ?: error("WebDAV 目录项缺少 href")
            val url = directory.resolve(href) ?: error("WebDAV 返回了无效的文件地址")
            require(sameServer(request, url)) { "WebDAV 返回了其他服务器的地址，请检查网络盘配置" }
            // HttpUrl already decodes each path segment once. '+' is literal in paths.
            val segments = url.pathSegments.dropLastWhile { it.isEmpty() }
            if (segments == parent) continue
            require(segments.size == parent.size + 1 && segments.take(parent.size) == parent) {
                "WebDAV 目录项不属于当前目录，请检查根路径"
            }
            val name = segments.last()
            require(name.isNotBlank() && '/' !in name && '\\' !in name && '\u0000' !in name) {
                "WebDAV 返回了无效的文件名"
            }
            entries[url.toString()] = WebDavEntry(
                name = name,
                url = url.toString(),
                isDirectory = element.getElementsByTagNameNS("*", "collection").length > 0,
                size = element.childText("getcontentlength")?.toLongOrNull() ?: 0L,
                lastModified = element.childText("getlastmodified")?.let(::parseHttpDate) ?: 0L,
                etag = element.childText("getetag")?.trim()?.trim('"')?.takeIf(String::isNotBlank)
            )
        }
        return entries.values.toList()
    }

    private fun sameServer(base: HttpUrl, target: HttpUrl): Boolean =
        target.username.isEmpty() && target.password.isEmpty() &&
            base.scheme == target.scheme && base.host == target.host && base.port == target.port

    private fun Element.childText(name: String): String? {
        val nodes = getElementsByTagNameNS("*", name)
        return if (nodes.length == 0) null else nodes.item(0)?.textContent?.trim()?.takeIf(String::isNotBlank)
    }

    private fun parseHttpDate(value: String): Long? {
        for (format in HTTP_DATE_FORMATS) {
            val parsed = runCatching { SimpleDateFormat(format, Locale.US).parse(value)?.time }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private data class ClientKey(val connect: Int, val read: Int, val insecure: Boolean)

    private companion object {
        val CONTENT_RANGE = Regex("bytes\\s+(\\d+)-(\\d+)/(\\d+|\\*)", RegexOption.IGNORE_CASE)
        val HTTP_DATE_FORMATS = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEEE, dd-MMM-yy HH:mm:ss zzz",
            "EEE MMM d HH:mm:ss yyyy"
        )
    }
}

class RangeNotSupportedException(message: String) : java.io.IOException(message)

data class WebDavEntry(
    val name: String,
    val url: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long,
    val etag: String?
)
