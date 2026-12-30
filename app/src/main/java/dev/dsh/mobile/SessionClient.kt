package dev.dsh.mobile

import android.graphics.Bitmap
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient

/** 登录、WebSocket 和插件均由原站负责。跨站顶层跳转交由浏览器，不接受任意跨站跳转。 */
class SessionClient(
    private val endpoint: Endpoint,
    private val openLink: (Uri) -> Unit,
    private val fail: (WebView, Int, Int) -> Unit,
    private val navigated: (WebView) -> Unit,
    private val ready: (WebView) -> Unit
) : WebViewClient() {
    private var failed = false

    // 离开 Chromium 的加载回调后才释放当前 WebView，失败页不写入自动连接记录。
    private fun loadError(view: WebView, message: Int, status: Int = 0) {
        if (failed) return
        failed = true
        view.post { fail(view, message, status) }
    }

    override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) = navigated(view)

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        if (!request.isForMainFrame) return false
        val uri = request.url
        if (endpoint.owns(uri.toString())) return false
        if (request.hasGesture() && Endpoint.parse(uri.toString()) != null) openLink(uri)
        return true
    }

    // shouldOverrideUrlLoading 不覆盖 POST。仅约束顶层，允许 DSH 原有的资源请求和预览 iframe。
    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        if (request.isForMainFrame && !endpoint.owns(request.url.toString())) {
            return WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", emptyMap(), null)
        }
        return null
    }

    override fun onPageFinished(view: WebView, url: String) {
        if (!failed && endpoint.owns(url)) {
            CookieManager.getInstance().flush()
            ready(view)
        }
    }

    override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
        if (request.isForMainFrame && error.errorCode != ERROR_UNSUPPORTED_SCHEME) {
            loadError(view, R.string.offline)
        }
    }

    override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
        // DSH 会返回 401 和可操作的设备配对页面。
        if (request.isForMainFrame && response.statusCode >= 400 && response.statusCode != 401) {
            loadError(view, R.string.http_error, response.statusCode)
        }
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        fail(view, R.string.webview_error, 0)
        return true
    }
}
