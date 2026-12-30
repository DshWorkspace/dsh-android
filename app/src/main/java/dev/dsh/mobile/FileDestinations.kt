package dev.dsh.mobile

import android.app.Activity
import android.app.DownloadManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.TimeUnit

private const val STORAGE = "com.android.externalstorage.documents"
private const val DOWNLOADS = "com.android.providers.downloads.documents"
internal const val APK = "application/vnd.android.package-archive"

/** 系统选择器负责选择目标，初始目录不可用时由系统决定。 */
internal fun newDocument(name: String, mime: String) = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
    addCategory(Intent.CATEGORY_OPENABLE)
    type = mime
    putExtra(Intent.EXTRA_TITLE, name)
    putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(
        STORAGE, "primary:${Environment.DIRECTORY_DOWNLOADS}"))
}

internal fun fileType(name: String, supplied: String): String {
    val type = supplied.substringBefore(';').trim()
    if (type != "application/octet-stream" && type.matches(Regex("[a-zA-Z0-9.+_-]+/[a-zA-Z0-9.+_-]+"))) return type
    return MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase())
        ?: "application/octet-stream"
}

/** 保存和分享都先收齐原始字节。分享后为接收应用保留读取时间，下次传输清理过期副本。 */
internal fun stageFile(cache: File, name: String): File {
    val root = File(cache, "outgoing")
    root.mkdirs()
    val expiry = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
    root.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.deleteRecursively() }
    return File(java.nio.file.Files.createTempDirectory(root.toPath(), "transfer-").toFile(), name)
}

internal fun Activity.shareUri(file: File): Uri =
    FileProvider.getUriForFile(this, "$packageName.outgoing", file)

/** 文档提供方可能因重名改变文件名。仅对系统主存储显示路径，其余提供方使用实际显示名。 */
internal fun Activity.displayName(uri: Uri, fallback: String): String {
    if (uri.authority == STORAGE && DocumentsContract.isDocumentUri(this, uri)) {
        val doc = DocumentsContract.getDocumentId(uri)
        if (doc.startsWith("primary:")) return doc.substringAfter(':')
    }
    val label = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null }
    }.getOrNull() ?: fallback
    return if (uri.authority == DOWNLOADS) "${Environment.DIRECTORY_DOWNLOADS}/$label" else label
}

/** 仅系统文档提供方有可识别的目录。让系统文件管理器定位，不给其他应用授予目录权限。 */
internal fun Activity.folderIntent(uri: Uri): Intent? {
    if (uri.authority == DOWNLOADS) return Intent(DownloadManager.ACTION_VIEW_DOWNLOADS)
    if (uri.authority != STORAGE || !DocumentsContract.isDocumentUri(this, uri)) return null
    val id = DocumentsContract.getDocumentId(uri)
    val parent = id.substringBeforeLast('/', id.substringBefore(':') + ":")
    return Intent(Intent.ACTION_VIEW).setDataAndType(
        DocumentsContract.buildDocumentUri(STORAGE, parent), DocumentsContract.Document.MIME_TYPE_DIR)
}

internal fun Activity.fileIntent(uri: Uri, mime: String, share: Boolean): Intent {
    val file = Intent(if (share) Intent.ACTION_SEND else Intent.ACTION_VIEW).apply {
        if (share) {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
        } else setDataAndType(uri, mime)
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    // 本应用只接收文本连接，不能把分享的文本文件当作连接链接。
    return if (share) Intent.createChooser(file, getString(R.string.share))
        .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(componentName)) else file
}

internal fun Activity.launchFileAction(intent: Intent): Boolean {
    return try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    } catch (_: SecurityException) {
        false
    }.also { if (!it) Toast.makeText(this, R.string.no_file_app, Toast.LENGTH_LONG).show() }
}
