package io.legado.app.help.http

import android.webkit.WebResourceResponse
import io.legado.app.constant.AppLog
import okhttp3.Request

/**
 * 让 WebView 的白名单请求也走代理。

 * WebView 有独立网络栈，不受 OkHttp 的 ProxySelector 影响；命中白名单的请求在
 * shouldInterceptRequest 里用 OkHttp（其 ProxySelector 会命中同一份白名单）代取，
 * 再把结果包成 WebResourceResponse 交给 WebView。未命中白名单返回 null，交回系统直连。
 */
object WebViewProxyInterceptor {

    fun intercept(url: String?, forceProxy: Boolean = false): WebResourceResponse? {
        val target = url ?: return null
        if (forceProxy) {
            if (!ProxyPolicy.enabled()) return null
        } else if (!ProxyPolicy.shouldProxy(target)) {
            return null
        }
        return runCatching {
            val request = Request.Builder().url(target).get().build()
            val client = if (forceProxy) {
                getProxyClient("http://${ProxyPolicy.BUILT_IN_HOST}:${ProxyPolicy.BUILT_IN_PORT}")
            } else {
                okHttpClient
            }
            val response = client.newCall(request).execute()
            val body = response.body ?: return null
            val contentType = body.contentType()
            WebResourceResponse(
                contentType?.let { it.type + "/" + it.subtype } ?: "text/html",
                contentType?.charset()?.name() ?: "utf-8",
                response.code,
                response.message,
                response.headers.toMultimap().mapValues { entry -> entry.value.joinToString(",") },
                body.byteStream()
            )
        }.onFailure {
            AppLog.put("WebView 代理请求失败：" + target, it)
        }.getOrNull()
    }
}
