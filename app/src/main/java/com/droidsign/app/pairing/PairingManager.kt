package com.droidsign.app.pairing

import com.droidsign.app.database.DroidSignDao
import com.droidsign.app.database.PairedDeviceRecord

class PairingManager(private val dao: DroidSignDao) {

    suspend fun recordDeviceTrust(
        udid: String,
        name: String,
        iosVersion: String,
        transportType: String,
        lastKnownIp: String? = null,
        isPaired: Boolean
    ) {
        dao.upsertDevice(
            PairedDeviceRecord(
                udid = udid,
                name = name,
                iosVersion = iosVersion,
                transportType = transportType,
                lastKnownIp = lastKnownIp,
                isPaired = isPaired,
                lastSeenMs = System.currentTimeMillis()
            )
        )
    }
}
