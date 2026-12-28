package com.watchfit.spotifycontroller.wear

import android.content.Context
import com.huawei.wearengine.HiWear
import com.huawei.wearengine.auth.AuthCallback
import com.huawei.wearengine.auth.Permission
import com.huawei.wearengine.device.Device
import com.huawei.wearengine.p2p.Message
import com.huawei.wearengine.p2p.Receiver
import com.huawei.wearengine.p2p.SendCallback
import java.io.File

class WearEngineBridge(
    private val context: Context,
    private val onLog: (String) -> Unit,
    private val onCommandReceived: (WatchCommand) -> Unit
) {
    companion object {
        // Debe coincidir con bundleName en watch-app/entry/src/main/config.json
        const val WATCH_PACKAGE_NAME = "com.watchfit.spotifycontroller.watch"

        // Huella SHA-256 del certificado WatchFitDebug.cer con el que firmamos el .hap en DevEco Studio
        const val WATCH_FINGERPRINT = "DF21A3C09F7954579305F85C64F80CAD86F79853EE3A887C1DEC95D218DF3A37"
    }

    private val authClient = HiWear.getAuthClient(context)
    private val deviceClient = HiWear.getDeviceClient(context)
    private val p2pClient = HiWear.getP2pClient(context).apply {
        setPeerPkgName(WATCH_PACKAGE_NAME)
        setPeerFingerPrint(WATCH_FINGERPRINT)
    }

    private var connectedDevice: Device? = null
    private var receiverRegistered: Boolean = false

    private val receiver = Receiver { message ->
        val payload = message?.data?.toString(Charsets.UTF_8).orEmpty()
        onLog("Watch -> Phone: $payload")
        val parsed = Protocol.parseWatchCommand(payload)
        if (parsed != null) {
            onCommandReceived(parsed)
        }
    }

    fun requestPermissions(onResult: (Boolean) -> Unit) {
        val callback = object : AuthCallback {
            override fun onOk(permissions: Array<out Permission>?) {
                onLog("Wear Engine: permisos concedidos")
                onResult(true)
            }

            override fun onCancel() {
                onLog("Wear Engine: permisos cancelados por el usuario")
                onResult(false)
            }
        }

        authClient.requestPermission(callback, Permission.DEVICE_MANAGER)
            .addOnFailureListener { e ->
                onLog("Wear Engine auth error (¿ya aprobó Huawei Wear Engine?): ${e.message}")
                onResult(false)
            }
    }

    fun connectWatch(onDeviceFound: (String?) -> Unit) {
        deviceClient.bondedDevices
            .addOnSuccessListener { devices ->
                val active = devices?.firstOrNull { it.isConnected }
                connectedDevice = active
                if (active != null) {
                    onLog("Reloj conectado: ${active.name}")
                    registerMessageReceiver(active)
                    onDeviceFound(active.name)
                } else {
                    onLog("No se encontró ningún Huawei Watch conectado en Huawei Health")
                    onDeviceFound(null)
                }
            }
            .addOnFailureListener { e ->
                onLog("Error buscando dispositivos Wear Engine: ${e.message}")
                onDeviceFound(null)
            }
    }

    private fun registerMessageReceiver(device: Device) {
        if (receiverRegistered) {
            p2pClient.unregisterReceiver(receiver)
            receiverRegistered = false
        }
        p2pClient.registerReceiver(device, receiver)
            .addOnSuccessListener {
                receiverRegistered = true
                onLog("Escuchando comandos del Watch Fit 5")
            }
            .addOnFailureListener { e -> onLog("Error al registrar receiver P2P: ${e.message}") }
    }

    fun sendJson(json: String) {
        val device = connectedDevice
        if (device == null) {
            onLog("Sin reloj en caché, intentando reconectar...")
            connectWatch { name ->
                if (name != null) sendJson(json)
            }
            return
        }

        val message = Message.Builder()
            .setPayload(json.toByteArray(Charsets.UTF_8))
            .build()

        val sendCallback = object : SendCallback {
            override fun onSendResult(resultCode: Int) {
                onLog("Phone -> Watch resultado=$resultCode")
            }

            override fun onSendProgress(progress: Long) {
                // Mensajes JSON cortos se envían de inmediato
            }
        }

        p2pClient.send(device, message, sendCallback)
            .addOnFailureListener { e -> onLog("Error enviando al reloj: ${e.message}") }
    }

    fun sendFile(file: File) {
        val device = connectedDevice
        if (device == null || !file.exists()) return

        val message = Message.Builder()
            .setPayload(file)
            .build()

        val sendCallback = object : SendCallback {
            override fun onSendResult(resultCode: Int) {
                onLog("Phone -> Watch portada (${file.name}) resultado=$resultCode")
            }

            override fun onSendProgress(progress: Long) {}
        }

        p2pClient.send(device, message, sendCallback)
            .addOnFailureListener { e -> onLog("Error enviando portada: ${e.message}") }
    }

    fun unregister() {
        if (receiverRegistered) {
            p2pClient.unregisterReceiver(receiver)
            receiverRegistered = false
        }
        connectedDevice = null
    }
}
