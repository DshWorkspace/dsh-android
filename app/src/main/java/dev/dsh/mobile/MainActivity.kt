package dev.dsh.mobile

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.KeyEvent
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher

class MainActivity : Activity() {
    private val preferences by lazy { getSharedPreferences("connection", MODE_PRIVATE) }
    private val manager by lazy { findViewById<View>(R.id.manager) }
    private val address by lazy { findViewById<EditText>(R.id.address) }
    private val connect by lazy { findViewById<Button>(R.id.connect) }
    private val info by lazy { findViewById<TextView>(R.id.info) }
    private val container by lazy { findViewById<FrameLayout>(R.id.content) }
    private val progress by lazy { findViewById<ProgressBar>(R.id.progress) }
    private val attachments by lazy { Attachments(this) { value ->
        progress.progress = value
        progress.visibility = if (value < 100) View.VISIBLE else View.GONE
    } }
    private var web: WebView? = null
    private val transfers = FileTransfers(this)
    private var current: Endpoint? = null
    private var pasted: Endpoint? = null
    private var failed = false
    private var confirmation: AlertDialog? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        setContentView(R.layout.activity_main)
        fitWindow()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::back)
        }
        bindManager()
        val saved = preferences.getString("home", null)?.let(Endpoint::parse)
        when {
            intent.action == Intent.ACTION_SEND -> receiveLink(intent)
            saved != null -> load(saved)
            else -> showManager()
        }
    }

    /** 竖屏窗口由根布局消费一次系统边距，WebView 随键盘缩放，避免重复留白。 */
    @Suppress("DEPRECATION") // API 30–34 仍需主动启用边到边布局。
    private fun fitWindow() {
        val root = findViewById<View>(R.id.root)
        val form = findViewById<View>(R.id.form)
        val maxWidth = (520 * resources.displayMetrics.density).toInt()
        root.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val width = minOf(maxWidth, right - left - root.paddingLeft - root.paddingRight)
            if (width > 0 && form.layoutParams.width != width) {
                form.layoutParams = form.layoutParams.apply { this.width = width }
            }
        }
        if (Build.VERSION.SDK_INT >= 30) {
            if (Build.VERSION.SDK_INT < 35) window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or
                    WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
                WindowInsets.CONSUMED
            }
        }
    }

    private fun bindManager() {
        address.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                pasted = null
                updateAction()
            }
        })
        address.setOnEditorActionListener { _, id, event ->
            // 软键盘通常只发 action。硬件回车在单行输入框会送达按下与抬起两次。
            if (id != EditorInfo.IME_ACTION_GO && event?.keyCode != KeyEvent.KEYCODE_ENTER) return@setOnEditorActionListener false
            if (event == null || event.action == KeyEvent.ACTION_UP) connect.performClick()
            true
        }
        findViewById<Button>(R.id.paste).setOnClickListener {
            val text = getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text
            if (text.isNullOrBlank()) toast(R.string.empty_clipboard) else fillAddress(text.toString())
        }
        connect.setOnClickListener {
            val target = pasted ?: Endpoint.fromInput(address.text.toString())
            when {
                target == null -> address.error = getString(R.string.invalid)
                canResume() -> resumePage()
                target.cleartext -> confirm(R.string.http_title, getString(R.string.http_warning, target.origin),
                    R.string.connect) { load(target) }
                web != null -> confirm(R.string.switch_title, getString(R.string.switch_info, target.origin),
                    R.string.connect) { load(target) }
                else -> load(target)
            }
        }
        findViewById<Button>(R.id.reload).setOnClickListener {
            confirm(R.string.refresh, getString(R.string.refresh_info, current?.origin),
                R.string.refresh, ::forceRefresh)
        }
        findViewById<Button>(R.id.clear).setOnClickListener {
            confirm(R.string.forget, getString(R.string.clear_warning), R.string.clear, ::forget)
        }
    }

    private fun canResume() = web != null && pasted == null && address.text.toString() == current?.home

    private fun updateAction() {
        connect.setText(when {
            canResume() -> R.string.resume
            failed && address.text.toString() == current?.home -> R.string.retry
            else -> R.string.connect
        })
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == Intent.ACTION_SEND) receiveLink(intent)
    }

    private fun receiveLink(shared: Intent) {
        confirmation?.dismiss()
        val text = shared.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        setIntent(Intent(this, MainActivity::class.java))
        showManager()
        fillAddress(text)
    }

    // 分享和显式粘贴均需用户点击连接，界面上只展示过滤后的入口。
    private fun fillAddress(text: String) {
        val token = text.split(Regex("\\s+")).firstOrNull {
            it.startsWith("https://", true) || it.startsWith("http://", true)
        } ?: text.trim()
        val target = Endpoint.fromInput(token)
        if (target == null) {
            address.error = getString(R.string.invalid)
            return
        }
        address.setText(target.home)
        pasted = target.takeIf { it.url != it.home }
        address.setSelection(0)
        updateAction()
    }

    private fun showManager(error: String? = null) {
        hideKeyboard()
        failed = error != null
        manager.visibility = View.VISIBLE
        container.visibility = View.GONE
        findViewById<TextView>(R.id.title).setText(if (current == null) R.string.title else R.string.manage)
        info.text = error ?: current?.origin ?: getString(R.string.intro)
        info.setTextColor(getColor(if (failed) R.color.danger else R.color.muted))
        findViewById<View>(R.id.actions).visibility =
            if (web != null || preferences.contains("home")) View.VISIBLE else View.GONE
        findViewById<View>(R.id.reload).visibility = if (web == null) View.GONE else View.VISIBLE
        findViewById<View>(R.id.help).visibility = if (current == null) View.VISIBLE else View.GONE
        address.setText(current?.home.orEmpty())
        address.error = null
        address.setSelection(0)
        findViewById<View>(R.id.form).requestFocus()
        updateAction()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(address.windowToken, 0)
    }

    private fun resumePage() {
        hideKeyboard()
        address.text.clear()
        manager.visibility = View.GONE
        container.visibility = View.VISIBLE
        web?.requestFocus()
    }

    /** 只清资源缓存，沿用当前页面的地址与登录数据。 */
    private fun forceRefresh() {
        val page = web ?: return
        resumePage()
        page.clearCache(true)
        page.settings.cacheMode = WebSettings.LOAD_NO_CACHE
        page.reload()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun load(target: Endpoint) {
        releasePage()
        current = Endpoint.parse(target.home)
        if (WebView.getCurrentWebViewPackage() == null) {
            showManager(getString(R.string.missing_webview))
            return
        }
        val page = WebView(this)
        web = page
        page.isSaveEnabled = false
        page.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(page, false)
        page.webChromeClient = attachments
        val endpoint = checkNotNull(current)
        transfers.attach(page, endpoint)
        page.webViewClient = SessionClient(endpoint, ::openExternal, ::failure, transfers::onNavigation) {
            if (web == it) {
                // 只在强制刷新期间绕过缓存，后续请求沿用默认策略。
                it.settings.cacheMode = WebSettings.LOAD_DEFAULT
                preferences.edit().putString("home", current?.home).apply()
            }
        }
        container.addView(page)
        resumePage()
        page.loadUrl(target.url)
    }

    private fun failure(page: WebView, message: Int, status: Int) {
        if (page !== web) return
        releasePage()
        showManager(if (status > 0) getString(message, status) else getString(message))
    }

    private fun releasePage() {
        attachments.finish(null)
        val old = web ?: return
        web = null
        transfers.detach()
        container.removeView(old)
        old.destroy()
        progress.visibility = View.GONE
    }

    private fun forget() {
        web?.clearCache(true)
        releasePage()
        preferences.edit().clear().apply()
        current = null
        CookieManager.getInstance().removeAllCookies { CookieManager.getInstance().flush() }
        WebStorage.getInstance().deleteAllData()
        showManager()
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_browser)
        }
    }

    private fun confirm(title: Int, message: String, positive: Int, action: () -> Unit) {
        if (confirmation?.isShowing == true) return
        hideKeyboard()
        confirmation = AlertDialog.Builder(this, if (resources.getBoolean(R.bool.light))
            android.R.style.Theme_DeviceDefault_Light_Dialog_Alert else android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(title).setMessage(message)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(positive) { _, _ -> action() }.show()
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun back() {
        val page = web
        if (manager.visibility == View.VISIBLE) {
            if (page == null) finish() else resumePage()
            return
        }
        if (progress.visibility == View.VISIBLE) {
            showManager()
            return
        }
        page ?: return
        val requestedUrl = page.url
        page.dispatchBackRequest { handled ->
            // 网页回执异步返回，不能让旧请求后退新连接或已跳转的页面。
            if (handled || page !== web || manager.visibility == View.VISIBLE ||
                progress.visibility == View.VISIBLE || page.url != requestedUrl) return@dispatchBackRequest
            if (page.canGoBack()) page.goBack() else showManager()
        }
    }

    // API 33 起使用 onCreate 中注册的 OnBackInvokedDispatcher。此方法只兼容旧系统。
    @SuppressLint("GestureBackNavigation")
    @Deprecated("Android 12 及以下的系统返回入口")
    override fun onBackPressed() = back()

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == FileTransfers.CREATE_FILE) transfers.onDestination(data?.data.takeIf { resultCode == RESULT_OK })
        if (requestCode == Attachments.PICK_FILE) attachments.finish(data.takeIf { resultCode == RESULT_OK })
    }

    override fun onDestroy() {
        confirmation?.dismiss()
        releasePage()
        transfers.close()
        super.onDestroy()
    }
}
