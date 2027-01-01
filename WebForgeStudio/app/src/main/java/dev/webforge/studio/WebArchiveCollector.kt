package dev.webforge.studio

import android.content.Context
import android.os.Environment
import android.webkit.CookieManager
import android.webkit.WebView
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.net.InetAddress
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Bounded best-effort website archiver. It follows HTML/CSS/JS dependencies, captures
 * same-origin navigable pages, rewrites saved references and emits a machine-readable manifest.
 * Private-network targets are rejected so a page cannot turn the archiver into an SSRF proxy.
 */
class WebArchiveCollector(private val context: Context) {
    data class Result(val message: String, val archive: File? = null, val cancelled: Boolean = false)
    data class Progress(val processed: Int, val saved: Int, val totalBytes: Long, val pending: Int, val currentUrl: String)

    data class AssetRecord(
        val originalUrl: String,
        val localPath: String?,
        val mimeType: String?,
        val sha256: String?,
        val bytes: Long,
        val status: String,
        val note: String? = null,
        val finalUrl: String? = null,
        val referencedBy: List<String> = emptyList(),
        val storedSha256: String? = null,
        val storedBytes: Long? = null
    )

    private data class PendingAsset(val url: String, val parent: String)

    private val gson = Gson()
    private val maxAssets = 1500
    private val maxBytesPerAsset = 24L * 1024L * 1024L
    private val maxArchiveBytes = 250L * 1024L * 1024L
    private val client = OkHttpClient.Builder()
        .followRedirects(false)
        .followSslRedirects(false)
        // Pin each request to the exact DNS result that passed the public-address check.
        .dns(object : Dns {
            override fun lookup(hostname: String): List<InetAddress> {
                val addresses = InetAddress.getAllByName(hostname).toList()
                if (addresses.isEmpty() || addresses.any { !ArchiveUrlUtils.isPublicAddress(it) }) {
                    throw UnknownHostException("拒绝解析到本地或非公网地址：$hostname")
                }
                return addresses
            }
        })
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .callTimeout(45, TimeUnit.SECONDS)
        .build()

    fun capture(
        webView: WebView,
        pageUrl: String,
        onProgress: (Progress) -> Unit = {},
        control: ArchiveTaskControl = ArchiveTaskControl(),
        callback: (Result) -> Unit
    ) {
        webView.post {
            val script = """(function(){
              const out=new Set(window.__wfRequests||[]);
              const add=u=>{try{const v=typeof u==='string'?u:(u&&u.url);if(!v)return;const x=new URL(v,document.baseURI);if(x.protocol==='http:'||x.protocol==='https:')out.add(x.href)}catch(e){}};
              try{performance.getEntriesByType('resource').slice(-2000).forEach(e=>add(e.name))}catch(e){}
              document.querySelectorAll('[src],[poster],[srcset],link[href],object[data],meta[property="og:image"][content],meta[name="twitter:image"][content]').forEach(e=>{
                ['src','href','poster','data','content'].forEach(a=>add(e.getAttribute(a)));
                const ss=e.getAttribute('srcset');if(ss){ss.split(/\s*,\s*/).forEach(x=>add(x.trim().split(/\s+/)[0]))}
              });
              document.querySelectorAll('[style],style').forEach(e=>{const css=e.tagName==='STYLE'?e.textContent:e.getAttribute('style');const re=/url\(\s*['"]?([^)'" ]+)/ig;let m;while((m=re.exec(css||'')))add(m[1]);});
              return JSON.stringify({title:document.title,html:'<!doctype html>\n'+document.documentElement.outerHTML,urls:[...out],base:document.baseURI});
            })();"""
            webView.evaluateJavascript(script) { raw ->
                try {
                    val json = raw?.let { if (it.startsWith("\"")) gson.fromJson(it, String::class.java) else it }
                        ?: error("页面数据为空")
                    val type = object : TypeToken<Map<String, Any?>>() {}.type
                    val payload: Map<String, Any?> = gson.fromJson(json, type)
                    val html = payload["html"] as? String ?: error("无法读取页面 DOM")
                    val urls = (payload["urls"] as? List<*>)?.filterIsInstance<String>().orEmpty()
                    val base = payload["base"] as? String ?: pageUrl
                    Thread {
                        val result = runCatching { buildArchive(pageUrl, base, html, urls, onProgress, control) }
                        if (result.isFailure) control.cleanupWorkDirectory()
                        webView.post {
                            callback(result.fold(
                                { Result("归档完成：${it.name}", it) },
                                { error -> if (error is InterruptedException || control.isCancelled()) Result("归档任务已取消", cancelled = true)
                                    else Result("归档失败：${error.message ?: error.javaClass.simpleName}") }
                            ))
                        }
                    }.start()
                } catch (e: Exception) {
                    callback(Result("页面采集失败：${e.message ?: e.javaClass.simpleName}"))
                }
            }
        }
    }

    private fun buildArchive(
        pageUrl: String,
        documentBaseUrl: String,
        html: String,
        initialUrls: List<String>,
        onProgress: (Progress) -> Unit,
        control: ArchiveTaskControl
    ): File {
        val parent = context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir
        val root = File(parent, "WebForge/archives").apply { mkdirs() }
        val id = "archive-${System.currentTimeMillis()}"
        val work = File(context.cacheDir, id).apply { deleteRecursively(); mkdirs() }
        control.registerWorkDirectory(work)
        val records = linkedMapOf<String, AssetRecord>()
        val references = linkedMapOf<String, MutableSet<String>>()
        val queue = java.util.ArrayDeque<PendingAsset>()
        val enqueued = mutableSetOf<String>()
        var totalBytes = 0L
        var savedCount = 0
        var lastProgressAt = 0L
        val cookieManager = CookieManager.getInstance()
        val userAgent = System.getProperty("http.agent") ?: "WebForgeStudio/0.2"

        fun enqueue(rawUrl: String, from: String) {
            val canonical = ArchiveUrlUtils.canonicalHttpUrl(rawUrl, from) ?: return
            references.getOrPut(canonical) { linkedSetOf() }.add(from)
            if (!records.containsKey(canonical) && enqueued.add(canonical)) queue.addLast(PendingAsset(canonical, from))
        }

        extractHtmlReferences(html, documentBaseUrl).forEach { enqueue(it, pageUrl) }
        initialUrls.forEach { enqueue(it, pageUrl) }

        while (queue.isNotEmpty() && records.size < maxAssets) {
            control.awaitIfPaused()
            val item = queue.removeFirst()
            val url = item.url
            if (records.containsKey(url)) continue
            try {
                if (!ArchiveUrlUtils.isPublicInternetUrl(url)) {
                    records[url] = AssetRecord(url, null, null, null, 0, "blocked", "非公网 HTTP(S) 地址被安全策略拦截", referencedBy = references[url].orEmpty().toList())
                    continue
                }
                executeWithSafeRedirects(url, pageUrl, userAgent, cookieManager, control).use { response ->
                    val finalUrl = response.request.url.toString()
                    if (!response.isSuccessful) {
                        records[url] = AssetRecord(url, null, response.header("Content-Type"), null, 0, "http_error", "HTTP ${response.code}", finalUrl, references[url].orEmpty().toList())
                        return@use
                    }
                    val body = response.body ?: throw IOException("响应体为空")
                    val length = body.contentLength()
                    if (length > maxBytesPerAsset) {
                        records[url] = AssetRecord(url, null, response.header("Content-Type"), null, 0, "skipped", "单文件超过 ${maxBytesPerAsset / 1024 / 1024} MB 限制", finalUrl, references[url].orEmpty().toList())
                        return@use
                    }
                    val bytes = readBodyLimited(body, maxBytesPerAsset)
                    if (totalBytes + bytes.size > maxArchiveBytes) {
                        records[url] = AssetRecord(url, null, response.header("Content-Type"), null, 0, "skipped", "归档总容量超过 ${maxArchiveBytes / 1024 / 1024} MB 限制", finalUrl, references[url].orEmpty().toList())
                        return@use
                    }
                    totalBytes += bytes.size
                    val mime = response.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase()
                    val extension = extensionFor(mime, response.request.url.encodedPath)
                    val hash = sha256(bytes)
                    // Text resources with relative dependencies are URL-salted: identical CSS/HTML
                    // served from different directories may resolve relative URLs differently.
                    val hasRelativeDependencyContext = mime?.contains("css") == true ||
                        mime?.contains("html") == true || mime?.contains("javascript") == true ||
                        mime?.contains("json") == true || extension in setOf(".css", ".html", ".htm", ".js", ".mjs", ".json", ".webmanifest")
                    val pathKey = if (hasRelativeDependencyContext) "${hash.take(16)}-${sha256(url.toByteArray(Charsets.UTF_8)).take(8)}" else hash.take(24)
                    val localPath = "assets/$pathKey$extension"
                    val target = File(work, localPath)
                    target.parentFile?.mkdirs()
                    if (!target.exists()) target.writeBytes(bytes)
                    val note = if (finalUrl != url) "redirected" else null
                    records[url] = AssetRecord(url, localPath, mime, hash, bytes.size.toLong(), "saved", note, finalUrl, references[url].orEmpty().toList())
                    savedCount++

                    when {
                        mime?.contains("css") == true || extension == ".css" -> {
                            extractReferences(bytes.toString(Charsets.UTF_8), finalUrl).forEach { enqueue(it, url) }
                        }
                        mime?.contains("html") == true || extension in setOf(".html", ".htm") -> {
                            extractHtmlReferences(bytes.toString(Charsets.UTF_8), finalUrl).forEach { enqueue(it, url) }
                        }
                        mime?.contains("javascript") == true || extension in setOf(".js", ".mjs") -> {
                            extractReferences(bytes.toString(Charsets.UTF_8), finalUrl).forEach { enqueue(it, url) }
                        }
                        mime?.contains("json") == true -> {
                            // Best-effort web-app manifest references (icons, start_url, screenshots).
                            extractJsonReferences(bytes.toString(Charsets.UTF_8), finalUrl).forEach { enqueue(it, url) }
                        }
                    }
                }
            } catch (e: Exception) {
                if (e is InterruptedException || control.isCancelled()) throw InterruptedException("归档任务已取消")
                val status = if (e.message?.contains("大小限制") == true) "skipped" else "error"
                records[url] = AssetRecord(url, null, null, null, 0, status, e.message?.take(300), referencedBy = references[url].orEmpty().toList())
            }
            val now = System.currentTimeMillis()
            // Avoid posting a UI/SharedPreferences update for every asset on large sites.
            if (records.size % 5 == 0 || now - lastProgressAt >= 500L || queue.isEmpty()) {
                onProgress(Progress(
                    processed = records.size,
                    saved = savedCount,
                    totalBytes = totalBytes,
                    pending = queue.size,
                    currentUrl = url
                ))
                lastProgressAt = now
            }
        }

        control.awaitIfPaused()
        // Record work not reached because the archive resource cap was reached.
        queue.forEach { pending ->
            if (!records.containsKey(pending.url)) {
                records[pending.url] = AssetRecord(pending.url, null, null, null, 0, "not_attempted", "达到资源数量上限", referencedBy = references[pending.url].orEmpty().toList())
            }
        }

        val localByUrl = linkedMapOf<String, String>()
        records.values.filter { it.status == "saved" }.forEach { record ->
            val localPath = record.localPath ?: return@forEach
            localByUrl[record.originalUrl] = localPath
            record.finalUrl?.let { final -> ArchiveUrlUtils.canonicalHttpUrl(final)?.let { localByUrl[it] = localPath } }
        }

        // Main document resolves against document.baseURI, not merely the navigation URL.
        val mainDocument = rewriteHtmlDocument(html, documentBaseUrl, localByUrl, fromAsset = false)
        File(work, "index.html").writeText("<!doctype html>\n${mainDocument.outerHtml()}", Charsets.UTF_8)

        // Also rewrite recursively saved HTML documents so iframe and same-origin page links stay local.
        records.values.filter { record ->
            record.status == "saved" && (record.mimeType?.contains("html") == true ||
                record.localPath?.endsWith(".html", true) == true || record.localPath?.endsWith(".htm", true) == true)
        }
            .forEach { record ->
                val file = File(work, record.localPath!!)
                if (file.isFile) {
                    val source = file.readText(Charsets.UTF_8)
                    val base = record.finalUrl ?: record.originalUrl
                    val rewritten = rewriteHtmlDocument(source, base, localByUrl, fromAsset = true)
                    file.writeText("<!doctype html>\n${rewritten.outerHtml()}", Charsets.UTF_8)
                }
            }

        // CSS and JS assets share the assets/ directory, so sibling references are basenames.
        records.values.filter { it.status == "saved" }.forEach { record ->
            val path = record.localPath ?: return@forEach
            val file = File(work, path)
            if (!file.isFile) return@forEach
            when {
                record.mimeType?.contains("css") == true || path.endsWith(".css", true) ->
                    file.writeText(rewriteCss(file.readText(Charsets.UTF_8), record.finalUrl ?: record.originalUrl, localByUrl), Charsets.UTF_8)
                record.mimeType?.contains("javascript") == true || path.endsWith(".js", true) || path.endsWith(".mjs", true) ->
                    file.writeText(rewriteJs(file.readText(Charsets.UTF_8), record.finalUrl ?: record.originalUrl, localByUrl), Charsets.UTF_8)
                record.mimeType?.contains("json") == true || path.endsWith(".json", true) || path.endsWith(".webmanifest", true) ->
                    file.writeText(rewriteJson(file.readText(Charsets.UTF_8), record.finalUrl ?: record.originalUrl, localByUrl), Charsets.UTF_8)
            }
        }

        control.awaitIfPaused()
        val manifestRecords = records.values.map { record ->
            val storedFile = record.localPath?.let { File(work, it) }
            val storedHash = if (record.status == "saved" && storedFile?.isFile == true) sha256(storedFile) else null
            record.copy(
                referencedBy = references[record.originalUrl].orEmpty().toList(),
                storedSha256 = storedHash,
                storedBytes = storedFile?.takeIf { it.isFile }?.length()
            )
        }
        val missingLocalFiles = records.values.filter { record ->
            record.status == "saved" && (record.localPath?.let { File(work, it).isFile } != true)
        }
        val incomplete = records.values.filter { it.status != "saved" }
        val title = Jsoup.parse(html, documentBaseUrl).title()
        val report = linkedMapOf<String, Any?>(
            "schemaVersion" to 2,
            "createdAt" to System.currentTimeMillis(),
            "pageUrl" to pageUrl,
            "documentBaseUrl" to documentBaseUrl,
            "title" to title,
            "resourceCount" to records.size,
            "savedCount" to records.values.count { it.status == "saved" },
            "failedCount" to records.values.count { it.status in setOf("error", "http_error") },
            "blockedCount" to records.values.count { it.status == "blocked" },
            "notAttemptedCount" to records.values.count { it.status == "not_attempted" },
            "unresolvedCount" to incomplete.size,
            "missingLocalFileCount" to missingLocalFiles.size,
            "totalBytes" to totalBytes,
            "assets" to manifestRecords,
            "limitations" to listOf(
                "动态运行时生成但未被 WebView 观察到的资源可能缺失",
                "POST/鉴权签名接口、DRM/加密媒体、Blob/Data URL 与服务端会话状态无法保证离线复现",
                "JavaScript 运行时行为、Service Worker 缓存与跨域安全策略无法完整复制"
            )
        )
        File(work, "manifest.json").writeText(gson.toJson(report), Charsets.UTF_8)
        File(work, "README.md").writeText(buildReadme(pageUrl, title, records.values.toList(), totalBytes, missingLocalFiles.size), Charsets.UTF_8)

        control.awaitIfPaused()
        val zip = File(root, "$id.zip")
        try {
            ZipOutputStream(FileOutputStream(zip)).use { output ->
                work.walkTopDown().filter { it.isFile }.forEach { file ->
                    control.awaitIfPaused()
                    val relative = file.relativeTo(work).invariantSeparatorsPath
                    output.putNextEntry(ZipEntry(relative))
                    file.inputStream().use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
            control.awaitIfPaused()
        } catch (error: Exception) {
            zip.delete()
            work.deleteRecursively()
            throw error
        }
        // Persist a lightweight archive history entry only after the ZIP has closed successfully.
        runCatching { ArchiveLibrary(context).add(zip, pageUrl) }
        work.deleteRecursively()
        control.clearWorkDirectory()
        return zip
    }

    private fun executeWithSafeRedirects(
        initialUrl: String,
        pageUrl: String,
        userAgent: String,
        cookieManager: CookieManager,
        control: ArchiveTaskControl
    ): Response {
        var current = initialUrl
        repeat(6) { hop ->
            if (!ArchiveUrlUtils.isPublicInternetUrl(current)) throw IOException("拒绝访问非公网或本地网络地址")
            val request = Request.Builder().url(current)
                .header("User-Agent", userAgent)
                .apply {
                    ArchiveUrlUtils.archiveReferer(pageUrl, current)?.let { header("Referer", it) }
                    cookieManager.getCookie(current)?.takeIf { it.isNotBlank() }?.let { header("Cookie", it) }
                }
                .build()
            val call = client.newCall(request)
            control.registerActiveCancel { call.cancel() }
            if (control.isCancelled()) call.cancel()
            val response = try { call.execute() } finally { control.registerActiveCancel(null) }
            if (control.isCancelled()) {
                response.close()
                throw InterruptedException("归档任务已取消")
            }
            if (response.code !in setOf(301, 302, 303, 307, 308)) return response
            val location = response.header("Location")
            val next = location?.let { response.request.url.resolve(it)?.toString() }
            response.close()
            if (next.isNullOrBlank() || hop == 5) throw IOException("重定向次数超限或 Location 无效")
            val canonicalNext = ArchiveUrlUtils.canonicalHttpUrl(next) ?: throw IOException("重定向目标不是有效 HTTP(S) URL")
            if (current.startsWith("https://") && canonicalNext.startsWith("http://")) throw IOException("拒绝 HTTPS 降级重定向")
            if (!ArchiveUrlUtils.isPublicInternetUrl(canonicalNext)) throw IOException("拒绝重定向到非公网或本地网络地址")
            current = canonicalNext
        }
        throw IOException("重定向次数超限")
    }

    private fun extractHtmlReferences(html: String, baseUrl: String): Set<String> {
        val document = Jsoup.parse(html, baseUrl)
        val effectiveBase = document.selectFirst("base[href]")?.absUrl("href")
            ?.takeIf { it.isNotBlank() } ?: baseUrl
        val references = linkedSetOf<String>()

        document.select("[src], [poster], [srcset], link[href], object[data], a[href], area[href]").forEach elementLoop@ { element ->
            val tag = element.normalName()
            val attributes = when (tag) {
                "object" -> listOf("data")
                "a", "area", "link" -> listOf("href")
                else -> listOf("src", "poster")
            }
            attributes.forEach attributeLoop@ { attribute ->
                val raw = element.attr(attribute).takeIf { it.isNotBlank() } ?: return@attributeLoop
                val resolved = ArchiveUrlUtils.resolve(raw, effectiveBase) ?: return@attributeLoop
                // Follow links as pages only on the current origin; external hosts are resources only.
                if (tag == "a" || tag == "area") {
                    if (ArchiveUrlUtils.sameOrigin(baseUrl, resolved)) references += resolved
                } else {
                    references += resolved
                }
            }
            ArchiveUrlUtils.parseSrcset(element.attr("srcset")).forEach { candidate ->
                ArchiveUrlUtils.resolve(candidate, effectiveBase)?.let(references::add)
            }
        }
        document.select("[style]").forEach { element -> references += extractReferences(element.attr("style"), effectiveBase) }
        document.select("style").forEach { element -> references += extractReferences(element.data(), effectiveBase) }
        document.select("script:not([src])").forEach { element -> references += extractReferences(element.data(), effectiveBase) }
        return references
    }

    private fun extractReferences(content: String, baseUrl: String): Set<String> {
        val references = linkedSetOf<String>()
        val patterns = listOf(
            Regex("""url\(\s*['\"]?([^'\")\s]+)""", RegexOption.IGNORE_CASE),
            Regex("""@import\s+(?:url\()?['\"]([^'\"]+)""", RegexOption.IGNORE_CASE),
            Regex("""import\s*\(\s*['\"]([^'\"]+)['\"]\s*\)""", RegexOption.IGNORE_CASE),
            Regex("""(?:import|export)\s+(?:[^'\"]*?\s+from\s+)?['\"]([^'\"]+)['\"]""", RegexOption.IGNORE_CASE),
            Regex("""require\s*\(\s*['\"]([^'\"]+)['\"]\s*\)""", RegexOption.IGNORE_CASE),
            Regex("""(?:fetch|importScripts)\s*\(\s*['\"]([^'\"]+)['\"]""", RegexOption.IGNORE_CASE),
            Regex("""new\s+URL\(\s*['\"]([^'\"]+)['\"]""", RegexOption.IGNORE_CASE),
            Regex("""sourceMappingURL\s*=\s*([^\s*]+)""", RegexOption.IGNORE_CASE)
        )
        patterns.forEach { regex -> regex.findAll(content).forEach { match ->
            ArchiveUrlUtils.resolve(match.groupValues[1].trim(), baseUrl)?.let(references::add)
        } }
        return references
    }

    private fun extractJsonReferences(json: String, baseUrl: String): Set<String> {
        val references = linkedSetOf<String>()
        val patterns = listOf(
            Regex(""""(?:src|start_url|href|srcset)"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE),
            Regex(""""src"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
        )
        patterns.forEach { regex -> regex.findAll(json).forEach { match ->
            ArchiveUrlUtils.resolve(match.groupValues[1], baseUrl)?.let(references::add)
        } }
        return references
    }

    private fun rewriteHtmlDocument(
        html: String,
        baseUrl: String,
        localByUrl: Map<String, String>,
        fromAsset: Boolean
    ): Document {
        val document = Jsoup.parse(html, baseUrl)
        // A saved local document must not retain the remote <base>, otherwise relative local
        // paths are resolved back against the original website.
        document.select("base").remove()
        document.select("[src], [href], [poster], [srcset], object[data]").forEach elementLoop@ { element ->
            listOf("src", "href", "poster", "data").forEach attributeLoop@ { attribute ->
                val raw = element.attr(attribute)
                if (raw.isBlank() || raw.startsWith("#") || raw.startsWith("data:", true) || raw.startsWith("blob:", true)) return@attributeLoop
                val canonical = ArchiveUrlUtils.resolve(raw, baseUrl) ?: return@attributeLoop
                val localPath = localByUrl[canonical] ?: return@attributeLoop
                val relativePath = if (fromAsset) localPath.substringAfterLast('/') else localPath
                val fragment = runCatching { URI(raw).rawFragment }.getOrNull()?.let { "#$it" }.orEmpty()
                element.attr(attribute, relativePath + fragment)
            }
            val srcset = element.attr("srcset")
            if (srcset.isNotBlank()) {
                val rewritten = ArchiveUrlUtils.parseSrcsetEntries(srcset).map { candidate ->
                    val canonical = ArchiveUrlUtils.resolve(candidate.url, baseUrl)
                    val local = canonical?.let(localByUrl::get)
                    val rewrittenUrl = local?.let { if (fromAsset) it.substringAfterLast('/') else it } ?: candidate.url
                    rewrittenUrl + if (candidate.descriptor.isBlank()) "" else " ${candidate.descriptor}"
                }
                if (rewritten.isNotEmpty()) element.attr("srcset", rewritten.joinToString(", "))
            }
            val inlineStyle = element.attr("style")
            if (inlineStyle.isNotBlank()) element.attr("style", rewriteCss(inlineStyle, baseUrl, localByUrl))
        }
        document.select("style").forEach { it.html(rewriteCss(it.data(), baseUrl, localByUrl)) }
        document.select("script:not([src])").forEach { it.html(rewriteJs(it.data(), baseUrl, localByUrl)) }
        return document
    }

    private fun rewriteCss(css: String, baseUrl: String, localByUrl: Map<String, String>): String {
        val urlPattern = Regex("""url\(\s*(['\"]?)([^'\")]+)\1\s*\)""", RegexOption.IGNORE_CASE)
        var rewritten = urlPattern.replace(css) { match ->
            val canonical = ArchiveUrlUtils.resolve(match.groupValues[2].trim(), baseUrl)
            val local = canonical?.let(localByUrl::get)?.substringAfterLast('/')
            if (local != null) "url(\"$local\")" else match.value
        }
        val importPattern = Regex("""@import\s+(['\"])([^'\"]+)\1""", RegexOption.IGNORE_CASE)
        rewritten = importPattern.replace(rewritten) { match ->
            val canonical = ArchiveUrlUtils.resolve(match.groupValues[2], baseUrl)
            val local = canonical?.let(localByUrl::get)?.substringAfterLast('/')
            if (local != null) "@import \"$local\"" else match.value
        }
        return rewritten
    }

    private fun rewriteJs(source: String, baseUrl: String, localByUrl: Map<String, String>): String {
        val importPattern = Regex("""((?:import|export)\s+(?:[^'\"]*?\s+from\s+)?|import\s*\(\s*|importScripts\s*\(\s*|require\s*\(\s*|new\s+Worker\(\s*|new\s+URL\(\s*)['\"]([^'\"]+)['\"]""")
        var rewritten = importPattern.replace(source) { match ->
            val canonical = ArchiveUrlUtils.resolve(match.groupValues[2], baseUrl)
            val local = canonical?.let(localByUrl::get)?.substringAfterLast('/')
            if (local != null) match.groupValues[1] + "\"$local\"" else match.value
        }
        val sourceMapPattern = Regex("""(sourceMappingURL\s*=\s*)([^\s*]+)""")
        rewritten = sourceMapPattern.replace(rewritten) { match ->
            val canonical = ArchiveUrlUtils.resolve(match.groupValues[2], baseUrl)
            val local = canonical?.let(localByUrl::get)?.substringAfterLast('/')
            if (local != null) match.groupValues[1] + local else match.value
        }
        return rewritten
    }

    private fun rewriteJson(json: String, baseUrl: String, localByUrl: Map<String, String>): String {
        val urlFieldPattern = Regex("""("(?:src|start_url|href)"\s*:\s*")([^"]+)(")""", RegexOption.IGNORE_CASE)
        return urlFieldPattern.replace(json) { match ->
            val canonical = ArchiveUrlUtils.resolve(match.groupValues[2], baseUrl)
            val local = canonical?.let(localByUrl::get)?.substringAfterLast('/')
            if (local != null) match.groupValues[1] + local + match.groupValues[3] else match.value
        }
    }

    private fun readBodyLimited(body: ResponseBody, limit: Long): ByteArray {
        val output = ByteArrayOutputStream(minOf(64 * 1024L, limit).toInt())
        body.byteStream().use { input ->
            val buffer = ByteArray(8192)
            var total = 0L
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                total += count
                if (total > limit) throw IOException("单文件大小限制：超过 ${limit / 1024 / 1024} MB")
                output.write(buffer, 0, count)
            }
        }
        return output.toByteArray()
    }

    private fun extensionFor(mime: String?, encodedPath: String): String {
        val pathExtension = encodedPath.substringAfterLast('/', "").substringAfterLast('.', "")
            .takeIf { it.matches(Regex("[A-Za-z0-9]{1,8}")) }
        if (!pathExtension.isNullOrBlank()) return ".$pathExtension".lowercase()
        return when {
            mime == "text/css" -> ".css"
            mime?.contains("javascript") == true -> ".js"
            mime == "text/html" || mime == "application/xhtml+xml" -> ".html"
            mime == "image/svg+xml" -> ".svg"
            mime == "image/png" -> ".png"
            mime == "image/jpeg" -> ".jpg"
            mime == "image/webp" -> ".webp"
            mime == "image/gif" -> ".gif"
            mime == "image/avif" -> ".avif"
            mime == "image/bmp" -> ".bmp"
            mime?.contains("woff2") == true -> ".woff2"
            mime?.contains("woff") == true -> ".woff"
            mime == "font/ttf" || mime == "application/x-font-ttf" -> ".ttf"
            mime == "font/otf" || mime == "application/x-font-opentype" -> ".otf"
            mime == "video/mp4" -> ".mp4"
            mime == "video/webm" -> ".webm"
            mime == "audio/mpeg" -> ".mp3"
            mime == "audio/ogg" -> ".ogg"
            mime == "audio/mp4" -> ".m4a"
            mime == "application/wasm" -> ".wasm"
            mime == "application/pdf" -> ".pdf"
            mime == "application/json" || mime?.endsWith("+json") == true -> ".json"
            else -> ".bin"
        }
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    /** Hash rewritten archive files incrementally instead of loading each entire file into RAM. */
    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(16 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun buildReadme(pageUrl: String, title: String, records: List<AssetRecord>, totalBytes: Long, missingLocalCount: Int): String {
        val saved = records.count { it.status == "saved" }
        val incomplete = records.filter { it.status != "saved" }
        return buildString {
            appendLine("# WebForge 网页归档")
            appendLine()
            appendLine("- 页面：$title")
            appendLine("- 原始地址：$pageUrl")
            appendLine("- 资源条目：${records.size}")
            appendLine("- 已保存：$saved")
            appendLine("- 未完整保存：${incomplete.size}")
            appendLine("- 缺失本地文件：$missingLocalCount")
            appendLine("- 数据大小：$totalBytes bytes")
            appendLine()
            appendLine("从 `index.html` 打开。此归档是尽力采集，不等于完整网站镜像。")
            appendLine()
            appendLine("## 未完成资源")
            if (incomplete.isEmpty()) appendLine("无") else incomplete.forEach { record ->
                appendLine("- `${record.status}` ${record.originalUrl} — ${record.note ?: "未保存"}")
            }
            appendLine()
            appendLine("## 说明")
            appendLine("动态运行时生成资源、POST 接口、DRM/加密媒体、Blob/Data URL、Service Worker 状态和登录后服务端会话无法保证离线复现。")
            appendLine("详细记录见 `manifest.json`；Cookie 不会写入归档报告。")
        }
    }
}
