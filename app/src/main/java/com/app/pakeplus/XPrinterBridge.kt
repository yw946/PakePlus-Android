package com.app.pakeplus

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import net.posprinter.service.PosprinterService

class XPrinterBridge(private val webView: WebView) {

    private var posPrinter: PosprinterService.MyBinder? = null
    private var connected = false
    private var bound = false

    @JavascriptInterface
    fun getXprinter(): XPrinterBridge = this

    @JavascriptInterface
    fun init() {
        Log.d("XPrinterBridge", "init() called, bound=$bound")
        if (bound) {
            callback("init", true, "")
            return
        }
        val intent = Intent(webView.context, PosprinterService::class.java)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                Log.d("XPrinterBridge", "onServiceConnected")
                posPrinter = service as? PosprinterService.MyBinder
                bound = posPrinter != null
                callback("init", bound, if (bound) "" else "service binder is null")
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.d("XPrinterBridge", "onServiceDisconnected")
                bound = false
                posPrinter = null
            }
        }
        val ok = webView.context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        Log.d("XPrinterBridge", "bindService returned $ok")
        if (!ok) {
            callback("init", false, "bindService returned false (service not declared or context invalid)")
        }
    }

    @JavascriptInterface
    fun connectBtPort(address: String) {
        Log.d("XPrinterBridge", "connectBtPort($address), binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            callback("connectBtPort", false, "service not bound, call init() first")
            return
        }

        // 蓝牙连接必须在子线程执行，避免主线程 I/O 超时或返回 false
        Thread {
            var lastError = ""
            var success = false

            // 首次尝试
            try {
                binder.ConnectBtPort(address) { result ->
                    success = result
                    if (!result) {
                        lastError = "ConnectBtPort returned false (first attempt)"
                    }
                }
            } catch (e: Exception) {
                lastError = e.message ?: "exception in ConnectBtPort"
            }

            // 如果首次失败，短暂等待后重试一次
            if (!success) {
                Log.w("XPrinterBridge", "first connect failed: $lastError, retrying...")
                Thread.sleep(500)
                try {
                    binder.ConnectBtPort(address) { result ->
                        success = result
                        if (!result) {
                            lastError = "ConnectBtPort returned false (after retry)"
                        }
                    }
                } catch (e: Exception) {
                    lastError = e.message ?: "exception in ConnectBtPort (retry)"
                }
            }

            connected = success
            Log.d("XPrinterBridge", "ConnectBtPort final success=$success, error=$lastError")
            callback("connectBtPort", success, if (success) "" else lastError)
        }.start()
    }

    @JavascriptInterface
    fun checkLinkedState() {
        val binder = posPrinter
        if (binder == null) {
            callback("checkLinkedState", false, "service not bound")
            return
        }
        Thread {
            try {
                binder.CheckLinkedState { success ->
                    connected = success
                    callback("checkLinkedState", success, if (success) "" else "CheckLinkedState returned false")
                }
            } catch (e: Exception) {
                callback("checkLinkedState", false, e.message ?: "check error")
            }
        }.start()
    }

    @JavascriptInterface
    fun writeSendData(hexData: String) {
        val binder = posPrinter
        if (binder == null) {
            callback("writeSendData", false, "service not bound")
            return
        }
        if (!connected) {
            callback("writeSendData", false, "not connected, call connectBtPort first")
            return
        }
        Thread {
            try {
                val bytes = hexToBytes(hexData)
                binder.SendData(bytes) { success ->
                    callback("writeSendData", success, if (success) "" else "SendData returned false")
                }
            } catch (e: Exception) {
                callback("writeSendData", false, e.message ?: "send error")
            }
        }.start()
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

    private fun callback(method: String, success: Boolean, message: String) {
        val escaped = message.replace("'", "\\'").replace("\n", " ")
        val js = "window.__xprinterCallback && window.__xprinterCallback('$method', $success, '$escaped');"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
