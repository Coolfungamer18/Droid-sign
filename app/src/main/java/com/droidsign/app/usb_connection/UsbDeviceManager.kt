package com.droidsign.app.usb_connection

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import android.os.Build

data class DetectedIosUsbDevice(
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
        return usbManager.deviceList.values
            .filter { it.vendorId == APPLE_VENDOR_ID }
            .map { device ->
                DetectedIosUsbDevice(
                    deviceName = device.productName ?: "Apple iPhone (USB 0x05AC)",
                    vendorId = device.vendorId,
                    productId = device.productId,
                    hasPermission = usbManager.hasPermission(device),
                    usbmuxdProtocolReady = false
                )
            }
    }

    fun requestPermission(device: UsbDevice, action: String = ACTION_USB_PERMISSION) {
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val intent = Intent(action).apply { setPackage(context.packageName) }
        val pendingIntent = PendingIntent.getBroadcast(context, 0, intent, flags)
        usbManager.requestPermission(device, pendingIntent)
    }

    companion object {
        const val APPLE_VENDOR_ID = 0x05AC
        const val ACTION_USB_PERMISSION = "com.droidsign.app.USB_PERMISSION"
    }
}
