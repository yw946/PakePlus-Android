package com.app.pakeplus

import android.webkit.JavascriptInterface
import android.webkit.WebView
import net.posprinter.POSPrinter

class XPrinterBridge(private val webView: WebView) {

    private var posPrinter: POSPrinter? = null
    private var connected = false

    /**
     * 前端通过 jsBridge.xprinter 访问桥接对象。
     * 返回自身，使 jsBridge.xprinter.init(...) 能够命中这里的方法。
     */
    @JavascriptInterface
    fun getXprinter(): XPrinterBridge = this

    @JavascriptInterface
    fun init() {
        // 芯烨 SDK 通常不需要显式 init，连接时自动初始化。
        // 这里直接回调成功，让前端继续执行 connectBtPort。
        callback("init", true, "")
    }

    @JavascriptInterface
    fun connectBtPort(address: String) {
        try {
            posPrinter = POSPrinter()
            posPrinter?.connectBtPort(address) { success ->
                connected = success
                callback("connectBtPort", success, "")
            }
        } catch (e: Exception) {
            connected = false
            callback("connectBtPort", false, e.message ?: "connect error")
        }
    }

    @JavascriptInterface
    fun checkLinkedState() {
        callback("checkLinkedState", connected, "")
    }

    @JavascriptInterface
    fun writeSendData(hexData: String) {
        if (!connected || posPrinter == null) {
            callback("writeSendData", false, "not connected")
            return
        }
        try {
            val bytes = hexToBytes(hexData)
            posPrinter?.sendData(bytes) { success ->
                callback("writeSendData", success, "")
            }
        } catch (e: Exception) {
            callback("writeSendData", false, e.message ?: "send error")
        }
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "")
        val len = clean.length
        val data = ByteArray(len / 2)
        var i = 0
        while (i < len) {
            data[i / 2] = ((Character.digit(clean[i], 16) shl 4) +
                    Character.digit(clean[i + 1], 16)).toByte()
            i += 2
        }
        return data
    }

    /**
     * 把结果回传给前端的 window.__xprinterCallback(method, success, message)。
     * 前端在调用每个接口时，会在 window 上临时挂载回调函数。
     */
    private fun callback(method: String, success: Boolean, message: String) {
        val msg = message.replace("'", "\\'")
        val js = "window.__xprinterCallback && window.__xprinterCallback('$method', $success, '$msg');"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
