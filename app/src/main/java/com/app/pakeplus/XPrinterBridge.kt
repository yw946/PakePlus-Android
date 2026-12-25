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
import org.json.JSONObject

class XPrinterBridge(private val webView: WebView) {

    private var posPrinter: PosprinterService.MyBinder? = null
    private var connected = false
    private var bound = false
    private var binding = false
    private val pendingActions = mutableListOf<() -> Unit>()

    @JavascriptInterface
    fun getXprinter(): XPrinterBridge = this

    @JavascriptInterface
    fun init() {
        Log.i("XPrinterBridge", "init() called, bound=$bound, binding=$binding")
        if (bound) {
            callback("init", true, "")
            return
        }
        if (binding) {
            // 正在绑定中，绑定完成后会回调 init
            return
        }
        binding = true
        val intent = Intent(webView.context, PosprinterService::class.java)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                Log.i("XPrinterBridge", "onServiceConnected")
                binding = false
                posPrinter = service as? PosprinterService.MyBinder
                bound = posPrinter != null
                callback("init", bound, if (bound) "" else "service binder is null")
                if (bound) {
                    // 执行 init 之前排队的操作
                    val actions = pendingActions.toList()
                    pendingActions.clear()
                    actions.forEach { it() }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                Log.i("XPrinterBridge", "onServiceDisconnected")
                binding = false
                bound = false
                posPrinter = null
                connected = false
            }
        }
        val ok = webView.context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        Log.i("XPrinterBridge", "bindService returned $ok")
        if (!ok) {
            binding = false
            callback("init", false, "bindService returned false (service not declared or context invalid)")
        }
    }

    @JavascriptInterface
    fun connectBtPort(address: String) {
        Log.i("XPrinterBridge", "connectBtPort($address), binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            // 服务尚未绑定完成，排队，等 init 回调后再执行
            pendingActions.add { connectBtPort(address) }
            return
        }

        // 在子线程发起连接；结果完全由 SDK 的异步回调决定，不做同步判断
        Thread {
            try {
                binder.ConnectBtPort(address) { result ->
                    connected = result
                    Log.i("XPrinterBridge", "ConnectBtPort callback: $result")
                    callback(
                        "connectBtPort",
                        result,
                        if (result) "" else "ConnectBtPort failed (未配对 / 打印机被占用 / 权限未授予)"
                    )
                }
            } catch (e: Exception) {
                connected = false
                Log.e("XPrinterBridge", "ConnectBtPort exception", e)
                callback("connectBtPort", false, e.message ?: "exception in ConnectBtPort")
            }
        }.start()
    }

    @JavascriptInterface
    fun checkLinkedState() {
        Log.i("XPrinterBridge", "checkLinkedState() called, binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            callback("checkLinkedState", false, "service not bound")
            return
        }
        Thread {
            try {
                binder.CheckLinkedState { success ->
                    connected = success
                    Log.i("XPrinterBridge", "CheckLinkedState callback: $success")
                    callback(
                        "checkLinkedState",
                        success,
                        if (success) "" else "CheckLinkedState returned false"
                    )
                }
            } catch (e: Exception) {
                callback("checkLinkedState", false, e.message ?: "check error")
            }
        }.start()
    }

    @JavascriptInterface
    fun writeSendData(hexData: String) {
        Log.i("XPrinterBridge", "writeSendData() called, hexLen=${hexData.length}, binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            callback("writeSendData", false, "service not bound")
            return
        }

        val bytes: ByteArray
        try {
            bytes = hexToBytes(hexData)
        } catch (e: Exception) {
            Log.e("XPrinterBridge", "hex parse error: ${e.message}")
            callback("writeSendData", false, "hex parse error: ${e.message}")
            return
        }
        if (bytes.isEmpty()) {
            callback("writeSendData", false, "empty data")
            return
        }

        // 不再用可能过期的 connected 标志做硬门槛，直接发，由回调决定成败
        Thread {
            try {
                binder.SendData(bytes) { success ->
                    Log.i("XPrinterBridge", "SendData callback: $success")
                    callback(
                        "writeSendData",
                        success,
                        if (success) "" else "SendData returned false"
                    )
                }
            } catch (e: Exception) {
                callback("writeSendData", false, e.message ?: "send error")
            }
        }.start()
    }

    private fun hexToBytes(hex: String): ByteArray {
        val clean = hex.replace(" ", "").trim()
        if (clean.length % 2 != 0) {
            throw IllegalArgumentException("hex length must be even, got ${clean.length}")
        }
        val data = ByteArray(clean.length / 2)
        var i = 0
        while (i < clean.length) {
            val hi = Character.digit(clean[i], 16)
            val lo = Character.digit(clean[i + 1], 16)
            if (hi == -1 || lo == -1) {
                throw IllegalArgumentException(
                    "invalid hex char at index $i: '${clean[i]}${clean[i + 1]}'"
                )
            }
            data[i / 2] = ((hi shl 4) + lo).toByte()
            i += 2
        }
        return data
    }

    private fun callback(method: String, success: Boolean, message: String) {
        val jsMethod = JSONObject.quote(method)
        val jsMessage = JSONObject.quote(message)
        val js = "window.__xprinterCallback && window.__xprinterCallback($jsMethod, $success, $jsMessage);"
        webView.post { webView.evaluateJavascript(js, null) }
    }
}
