package com.droidsign.app.usb_connection

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbManager
import android.os.Build

data class DetectedIosUsbDevice(
    val usbPath: String,
    val deviceName: String,
    val vendorId: Int,
    val productId: Int,
    val hasPermission: Boolean,
    val usbmuxdProtocolReady: Boolean
)

class UsbDeviceManager(private val context: Context) {

    private val usbManager: UsbManager by lazy {
        context.getSystemService(Context.USB_SERVICE) as UsbManager
    }

    fun findConnectedAppleUsbDevices(): List<DetectedIosUsbDevice> {
        return usbManager.deviceList.entries
            .filter { it.value.vendorId == APPLE_VENDOR_ID }
            .map { entry ->
                val device = entry.value
                // Reading the product name can throw on Android 10+ without USB permission.
                val name: String? = try {
                    device.productName
                } catch (_: SecurityException) {
                    null
                }
                DetectedIosUsbDevice(
                    usbPath = entry.key,
                    deviceName = name ?: "Apple device (USB 0x05AC)",
                    vendorId = device.vendorId,
                    productId = device.productId,
                    hasPermission = usbManager.hasPermission(device),
                    usbmuxdProtocolReady = false
                )
            }
    }

    fun requestPermissionForPath(usbPath: String) {
        val device = usbManager.deviceList[usbPath] ?: return
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(ACTION_USB_PERMISSION).apply { setPackage(context.packageName) }
        val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
        usbManager.requestPermission(device, pendingIntent)
    }

    companion object {
        const val APPLE_VENDOR_ID = 0x05AC
        const val ACTION_USB_PERMISSION = "com.droidsign.app.USB_PERMISSION"
    }
}
