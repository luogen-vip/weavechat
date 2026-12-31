package com.luogen.weavechat.util

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper

/** 系统定位的薄封装：只用系统 provider，不引入任何商业定位 SDK。 */
object LocationHelper {
    const val REQ = 2401

    fun hasPermission(c: Context): Boolean =
        c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    fun last(c: Context): Location? {
        if (!hasPermission(c)) return null
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        var best: Location? = null
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            try {
                val l = lm.getLastKnownLocation(p) ?: continue
                val old = best
                if (old == null || l.time > old.time) best = l
            } catch (_: SecurityException) {
            } catch (_: Exception) {
            }
        }
        return best
    }

    /**
     * 单次定位：先给最近一次缓存位置（快），再等一次实时更新（准）。
     * 12 秒没有结果就回调 null，界面必须明确说“没拿到位置”，不能假装有坐标。
     */
    fun requestOnce(c: Context, cb: (Location?) -> Unit) {
        if (!hasPermission(c)) {
            cb(null)
            return
        }
        val lm = c.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        if (lm == null) {
            cb(null)
            return
        }
        val main = Handler(Looper.getMainLooper())
        var done = false
        var lastCached: Location? = null
        var listener: LocationListener? = null
        fun finish(l: Location?) {
            if (done) return
            done = true
            main.removeCallbacksAndMessages(null)
            try { listener?.let { lm.removeUpdates(it) } } catch (_: Exception) {}
            cb(l)
        }
        listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                lastCached = location
                finish(location)
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        try {
            val cached = last(c)
            if (cached != null && System.currentTimeMillis() - cached.time < 120_000) {
                lastCached = cached
                finish(cached)
                return
            }
            for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
                try {
                    if (lm.isProviderEnabled(p)) {
                        lm.requestLocationUpdates(p, 0L, 0f, listener!!, Looper.getMainLooper())
                    }
                } catch (_: Exception) {
                }
            }
            main.postDelayed({ finish(lastCached ?: last(c)) }, 12_000)
        } catch (_: SecurityException) {
            finish(null)
        }
    }

    /** 地址优先用系统 Geocoder 的当地语言结果；失败再靠地图页的在线反向地理编码。 */
    fun systemAddress(c: Context, lat: Double, lon: Double): String {
        return try {
            val g = android.location.Geocoder(c, java.util.Locale.getDefault())
            @Suppress("DEPRECATION")
            val list = g.getFromLocation(lat, lon, 1)
            if (list.isNullOrEmpty()) "" else {
                val a = list[0]
                listOfNotNull(
                    a.thoroughfare, a.subThoroughfare, a.locality,
                    a.subAdminArea, a.adminArea, a.countryName
                ).filter { it.isNotBlank() }.distinct().joinToString(" ")
            }
        } catch (_: Exception) {
            ""
        }
    }
}
