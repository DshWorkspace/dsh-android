package dev.dsh.mobile

import android.webkit.WebView

/** 网页同步取消事件才接管返回。无监听器或脚本未返回有效值时沿用系统导航。 */
fun WebView.dispatchBackRequest(done: (Boolean) -> Unit) {
    evaluateJavascript("!window.dispatchEvent(new Event('dsh:back', { cancelable: true }))") {
        done(it == "true")
    }
}
