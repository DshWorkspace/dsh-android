package dev.dsh.mobile

import android.webkit.WebView

/**
 * 输入法的返回由系统先处理。只在可见的弹层上发送 Escape，避免普通会话触发停止生成。
 * 网页没有 DSH Mobile 插件时，同样可以关闭 DSH 自带的菜单和抽屉。
 */
fun WebView.dismissOverlay(done: (Boolean) -> Unit) {
    evaluateJavascript("""
        (() => {
          const visible = node => node.getClientRects().length && !node.closest('[inert],[aria-hidden="true"]')
          const last = selector => Array.from(document.querySelectorAll(selector)).filter(visible).pop()
          const popup = last('[role=menu], [role=listbox], [role=dialog][aria-modal=true]')
          if (popup) {
            if (popup.matches('[data-shortcut-modal=sidebar]')) {
              popup.querySelector('[data-sidebar-toggle]')?.click()
            } else {
              const target = popup.contains(document.activeElement) ? document.activeElement : popup
              target.dispatchEvent(new KeyboardEvent('keydown', {
                key: 'Escape', code: 'Escape', bubbles: true, cancelable: true
              }))
            }
            return true
          }
          const expanded = last('[data-dsm-header] button[aria-expanded=true], [data-dsm-tools] > button[aria-expanded=true]')
          if (expanded) {
            expanded.click()
            return true
          }
          return false
        })()
    """.trimIndent()) { done(it == "true") }
}
