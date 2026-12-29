package dev.dsh.mobile

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Toast

/** 只把系统选择器授予的文档返回当前页面，切换站点或取消时结束原回调。 */
class Attachments(private val activity: Activity, private val progress: (Int) -> Unit) : WebChromeClient() {
    private var pending: ValueCallback<Array<Uri>>? = null
    private var multiple = false

    override fun onProgressChanged(view: WebView, newProgress: Int) = progress(newProgress)

    override fun onShowFileChooser(view: WebView, result: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
        if (pending != null) return false
        multiple = params.mode == FileChooserParams.MODE_OPEN_MULTIPLE
        val types = params.acceptTypes.flatMap { it.split(',') }.map { it.trim() }
            .filter { it.contains('/') }.distinct()
        val pick = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = types.singleOrNull() ?: "*/*"
            if (types.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, types.toTypedArray())
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, multiple)
        }
        pending = result
        try {
            activity.startActivityForResult(pick, PICK_FILE)
        } catch (_: ActivityNotFoundException) {
            finish(null)
            Toast.makeText(activity, R.string.no_picker, Toast.LENGTH_SHORT).show()
        }
        return true
    }

    fun finish(data: Intent?) {
        val callback = pending ?: return
        pending = null
        val selected = buildList {
            data?.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { add(it) }
            }
            data?.data?.let { add(it) }
        }.filter { it.scheme == "content" }.distinct()
        val files = if (multiple) selected else selected.take(1)
        callback.onReceiveValue(files.takeIf { it.isNotEmpty() }?.toTypedArray())
    }

    companion object {
        const val PICK_FILE = 81
    }
}
