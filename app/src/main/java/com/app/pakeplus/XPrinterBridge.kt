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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class XPrinterBridge(private val webView: WebView) {

    private var posPrinter: PosprinterService.MyBinder? = null
    private var connected = false
    private var bound = false
    private var binding = false
    private val pendingActions = mutableListOf<() -> Unit>()
    private val logFile = File(webView.context.filesDir, "xprinter_debug.log")
    private val sdf = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    init {
        log("XPrinterBridge constructed, logFile=${logFile.absolutePath}")
    }

    private fun log(msg: String) {
        try { Log.i("XPrinterBridge", msg) } catch (_: Throwable) {}
        try {
            if (logFile.exists() && logFile.length() > 200 * 1024) {
                logFile.writeText("")
            }
            logFile.appendText("${sdf.format(Date())} $msg\n")
        } catch (e: Throwable) {
            try { Log.e("XPrinterBridge", "file log write error", e) } catch (_: Throwable) {}
        }
    }

    @JavascriptInterface
    fun getXprinter(): XPrinterBridge = this

    @JavascriptInterface
    fun init() {
        log("init() called, bound=$bound, binding=$binding")
        if (bound) {
            callback("init", true, "")
            return
        }
        if (binding) {
            return
        }
        binding = true
        val intent = Intent(webView.context, PosprinterService::class.java)
        val conn = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                log("onServiceConnected, service=${service?.javaClass?.name}")
                binding = false
                posPrinter = service as? PosprinterService.MyBinder
                bound = posPrinter != null
                callback("init", bound, if (bound) "" else "service binder is null")
                if (bound) {
                    val actions = pendingActions.toList()
                    pendingActions.clear()
                    actions.forEach { it() }
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) {
                log("onServiceDisconnected")
                binding = false
                bound = false
                posPrinter = null
                connected = false
            }
        }
        val ok = webView.context.bindService(intent, conn, Context.BIND_AUTO_CREATE)
        log("bindService returned $ok")
        if (!ok) {
            binding = false
            callback("init", false, "bindService returned false")
        }
    }

    @JavascriptInterface
    fun connectBtPort(address: String) {
        log("connectBtPort($address), binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            log("connectBtPort queued, service not bound yet")
            pendingActions.add { connectBtPort(address) }
            return
        }
        Thread {
            try {
                binder.ConnectBtPort(address) { result ->
                    connected = result
                    log("ConnectBtPort callback: $result")
                    callback(
                        "connectBtPort",
                        result,
                        if (result) "" else "ConnectBtPort failed"
                    )
                }
            } catch (e: Exception) {
                connected = false
                log("ConnectBtPort exception: ${e.message}")
                callback("connectBtPort", false, e.message ?: "exception")
            }
        }.start()
    }

    @JavascriptInterface
    fun checkLinkedState() {
        log("checkLinkedState() called, binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            callback("checkLinkedState", false, "service not bound")
            return
        }
        Thread {
            try {
                binder.CheckLinkedState { success ->
                    connected = success
                    log("CheckLinkedState callback: $success")
                    callback("checkLinkedState", success, if (success) "" else "not linked")
                }
            } catch (e: Exception) {
                log("CheckLinkedState exception: ${e.message}")
                callback("checkLinkedState", false, e.message ?: "check error")
            }
        }.start()
    }

    @JavascriptInterface
    fun writeSendData(hexData: String) {
        log("writeSendData() called, hexLen=${hexData.length}, binder=${posPrinter != null}")
        val binder = posPrinter
        if (binder == null) {
            callback("writeSendData", false, "service not bound")
            return
        }
        val bytes: ByteArray
        try {
            bytes = hexToBytes(hexData)
        } catch (e: Exception) {
            log("hexToBytes error: ${e.message}")
            callback("writeSendData", false, "hex parse error: ${e.message}")
            return
        }
        if (bytes.isEmpty()) {
            callback("writeSendData", false, "empty data")
            return
        }
        log("writeSendData sending ${bytes.size} bytes")
        Thread {
            try {
                binder.SendData(bytes) { success ->
                    log("SendData callback: $success")
                    callback("writeSendData", success, if (success) "" else "SendData returned false")
                }
            } catch (e: Exception) {
                log("SendData exception: ${e.message}")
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
                throw IllegalArgumentException("invalid hex at index $i: '${clean[i]}${clean[i + 1]}'")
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
