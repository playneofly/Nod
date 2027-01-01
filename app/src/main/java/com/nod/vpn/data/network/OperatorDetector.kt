package com.nod.vpn.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import com.nod.vpn.data.model.OperatorInfo

object OperatorDetector {

    private val knownIranOperators = mapOf(
        "43211" to "همراه اول",
        "43235" to "ایرانسل",
        "43220" to "رایتل",
        "43232" to "تالیا",
        "43208" to "شاتل موبایل",
        "43212" to "سامانتل",
        "43219" to "MTCE",
        "43270" to "TCI",
        "43214" to "کیش سل"
    )

    fun detectCurrent(context: Context): OperatorInfo {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val activeNetwork = cm?.activeNetwork
        val capabilities = cm?.getNetworkCapabilities(activeNetwork)

        if (capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            return OperatorInfo(
                key = "wifi",
                displayName = "وای‌فای",
                isWifi = true
            )
        }

        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
        val mccMnc = tm?.networkOperator?.takeIf { it.length >= 5 }
            ?: tm?.simOperator?.takeIf { it.length >= 5 }
        val carrierName = tm?.networkOperatorName?.trim()?.takeIf { it.isNotEmpty() }
            ?: tm?.simOperatorName?.trim()?.takeIf { it.isNotEmpty() }

        if (mccMnc != null) {
            val localized = knownIranOperators[mccMnc] ?: carrierName ?: "اپراتور $mccMnc"
            return OperatorInfo(
                key = "op_$mccMnc",
                displayName = localized,
                isWifi = false
            )
        }

        if (carrierName != null) {
            return OperatorInfo(
                key = "op_${carrierName.lowercase().replace(" ", "_")}",
                displayName = carrierName,
                isWifi = false
            )
        }

        return OperatorInfo(
            key = "unknown",
            displayName = "شبکه نامشخص",
            isWifi = false
        )
    }
}
