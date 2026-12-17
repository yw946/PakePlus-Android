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
                bound = true
                callback("init", posPrinter != null, if (posPrinter == null) "binder null" else "")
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
            callback("init", false, "bindService failed")
        }
    }

    @JavascriptInterface
    fun connectBtPort(address: String) {
        Log.d("XPrinterBridge", "connectBtPort($address), binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            callback("connectBtPort", false, "service not bound, call init first")
            return
        }
        try {
            binder.ConnectBtPort(address) { success ->
                Log.d("XPrinterBridge", "ConnectBtPort callback success=$success")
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
        val binder = posPrinter
        if (binder == null) {
            callback("checkLinkedState", false, "service not bound")
            return
        }
        try {
            binder.CheckLinkedState { success ->
                connected = success
                callback("checkLinkedState", success, "")
            }
        } catch (e: Exception) {
            callback("checkLinkedState", false, e.message ?: "check error")
        }
    }

    @JavascriptInterface
    fun writeSendData(hexData: String) {
        val binder = posPrinter
        if (binder == null || !connected) {
            callback("writeSendData", false, "not connected")
            return
        }
        try {
            val bytes = hexToBytes(hexData)
            binder.SendData(bytes) { success ->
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

    private fun callback(method: String, success: Boolean, message: String) {
        val msg = message.replace("'", "\\'")
        val js = "window.__xprinterCallback && window.__xprinterCallback('$method', $success, '$msg');"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
