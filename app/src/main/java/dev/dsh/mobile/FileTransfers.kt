package dev.dsh.mobile

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.net.Uri
import android.webkit.WebView
import android.widget.Toast
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.URLUtilCompat
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.util.concurrent.Executors

/**
 * 只向已连接站点的主页面提供文件写入通道。系统选择器的回执、网页消息和活动任务在主线程匹配，
 * 打开文档、逐块写入、失败清理都排在同一个后台线程，避免阻塞 WebView 或交错写入。
 */
internal class FileTransfers(private val activity: Activity) : Closeable {
    private val io = Executors.newSingleThreadExecutor()
    private var page: WebView? = null
    @Volatile private var active: Export? = null
    private var picker: Export? = null
    private var dialog: AlertDialog? = null

    private class Export(val id: String, val reply: JavaScriptReplyProxy, val name: String,
                         val mime: String, val size: Long, val share: Boolean) {
        var writable = false
        var destination: Uri? = null
        var temporary: File? = null
        var output: FileOutput? = null

        fun respond(state: String) {
            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                reply.postMessage(JSONObject().put("id", id).put("state", state).toString())
            }
        }
    }

    fun attach(view: WebView, endpoint: Endpoint) {
        page = view
        // 包括脚本生成的导出。由页面取得原始内容，客户端不按网页提供的网址另发网络请求。
        view.setDownloadListener { url, _, disposition, type, _ ->
            if (view !== page) return@setDownloadListener
            if (!endpoint.owns(url.removePrefix("blob:"))) {
                toast(R.string.no_transfer)
                return@setDownloadListener
            }
            val name = URLUtilCompat.guessFileName(url, disposition, type)
            val detail = JSONObject().put("name", name).put("mediaType", type).put("url", url)
            view.evaluateJavascript(
                "!window.dispatchEvent(new CustomEvent('dsh:download',{cancelable:true,detail:$detail}))"
            ) { if (it != "true" && view === page) toast(R.string.no_transfer) }
        }
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) ||
            !WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_ARRAY_BUFFER)) return
        WebViewCompat.addWebMessageListener(view, "dshFileTransfer", setOf(endpoint.origin)) {
                sender, message, origin, mainFrame, reply ->
            if (sender !== page || !mainFrame || !endpoint.owns(origin.toString())) return@addWebMessageListener
            when (message.type) {
                WebMessageCompat.TYPE_STRING -> {
                    val command = runCatching { JSONObject(message.data.orEmpty()) }.getOrNull()
                    if (command != null) request(command, reply)
                }
                WebMessageCompat.TYPE_ARRAY_BUFFER -> {
                    val file = active ?: return@addWebMessageListener
                    if (file.reply === reply && file.writable) {
                        file.writable = false
                        write(file, message.arrayBuffer)
                    }
                }
            }
        }
    }

    private fun request(request: JSONObject, reply: JavaScriptReplyProxy) {
        val id = request.optString("id")
        val action = request.optString("action")
        if (action == "cancel") {
            if (active?.reply === reply && active?.id == id) cancel()
            return
        }
        val name = suggestedName(request.optString("name"))
        val file = Export(id, reply, name, fileType(name, request.optString("type")),
            request.optLong("size", -1L), action == "share")
        if (id.isEmpty() || file.size < 0 || (!file.share && action != "save") ||
            active != null || picker != null || page?.isShown != true) {
            file.respond("error")
            return
        }
        active = file
        if (file.share) {
            dialog = AlertDialog.Builder(activity).setTitle(R.string.share)
                .setMessage(activity.getString(R.string.share_request, name))
                .setPositiveButton(R.string.share) { _, _ -> prepare(file) }
                .setNegativeButton(R.string.cancel) { _, _ -> finish(file, "cancelled") }
                .setOnCancelListener { finish(file, "cancelled") }.show()
            return
        }
        try {
            picker = file
            activity.startActivityForResult(newDocument(name, file.mime), CREATE_FILE)
        } catch (_: ActivityNotFoundException) {
            picker = null
            toast(R.string.no_picker)
            finish(file, "error")
        }
    }

    /** 切换站点不会复用上一次系统选择器的授权。 */
    fun onDestination(uri: Uri?) {
        val file = picker ?: return
        picker = null
        if (active !== file) return
        if (uri == null || uri.scheme != "content") {
            finish(file, if (uri == null) "cancelled" else "error")
            return
        }
        file.destination = uri
        prepare(file)
    }

    private fun prepare(file: Export) {
        if (active !== file) return
        io.execute {
            try {
                val copy = stageFile(activity.cacheDir, file.name)
                file.temporary = copy
                file.output = FileOutput(copy.outputStream(), file.size)
                if (file.size == 0L) writeChunk(file, byteArrayOf()) else ready(file)
            } catch (_: Exception) {
                failed(file)
            }
        }
    }

    private fun ready(file: Export) = activity.runOnUiThread {
        if (active === file) {
            file.writable = true
            file.respond("ready")
        }
    }

    private fun write(file: Export, bytes: ByteArray) {
        io.execute {
            try {
                writeChunk(file, bytes)
            } catch (_: Exception) {
                failed(file)
            }
        }
    }

    private fun writeChunk(file: Export, bytes: ByteArray) {
        if (!checkNotNull(file.output).write(bytes)) return ready(file)
        if (active !== file) return
        val copy = checkNotNull(file.temporary)
        val uri = file.destination
        if (uri == null) {
            val shared = activity.shareUri(copy)
            activity.runOnUiThread {
                if (active !== file) return@runOnUiThread
                val started = activity.launchFileAction(activity.fileIntent(shared, file.mime, true))
                finish(file, if (started) "done" else "error")
            }
            return
        }
        // 选择器可能返回用户已有的文档。中途取消或长度错误时不能截断它，更不能删除它。
        copy.inputStream().use { input ->
            checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use { input.copyTo(it) }
        }
        discardCopy(file)
        val label = activity.displayName(uri, file.name)
        activity.runOnUiThread {
            if (active !== file) return@runOnUiThread
            val result = AlertDialog.Builder(activity).setTitle(R.string.saved).setMessage(label)
                .setNeutralButton(R.string.share) { _, _ ->
                    activity.launchFileAction(activity.fileIntent(uri, file.mime, true))
                }
                .setNegativeButton(R.string.close, null)
                .setOnDismissListener { finish(file, "done") }
            // 打开 APK 会触发安装权限检查。本应用只提供保存位置，不请求安装其他应用。
            if (file.mime == APK) {
                activity.folderIntent(uri)?.let { folder ->
                    result.setPositiveButton(R.string.show_location) { _, _ -> activity.launchFileAction(folder) }
                }
            } else {
                result.setPositiveButton(R.string.open) { _, _ ->
                    activity.launchFileAction(activity.fileIntent(uri, file.mime, false))
                }
            }
            dialog = result.show()
        }
    }

    private fun failed(file: Export) = activity.runOnUiThread {
        if (active === file) {
            toast(R.string.save_error)
            finish(file, "error")
        }
    }

    private fun finish(file: Export, state: String) {
        if (active !== file) return
        active = null
        dialog = null
        if (state == "error") cleanup(file)
        file.respond(state)
    }

    private fun discardCopy(file: Export) {
        val copy = file.temporary ?: return
        copy.delete()
        copy.parentFile?.delete()
        file.temporary = null
    }

    private fun cleanup(file: Export) {
        io.execute {
            runCatching { file.output?.close() }
            discardCopy(file)
        }
    }

    private fun cancel() {
        val file = active ?: return
        active = null
        dialog?.dismiss()
        dialog = null
        cleanup(file)
    }

    fun onNavigation(view: WebView) {
        if (page === view) cancel()
    }

    fun detach() {
        page = null
        cancel()
    }

    override fun close() {
        detach()
        io.shutdown()
    }

    private fun toast(message: Int) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()

    companion object {
        const val CREATE_FILE = 82
    }
}
