package dev.skyfall.portal.location

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import androidx.core.content.ContextCompat
import dev.skyfall.portal.config.ConfigStore
import org.json.JSONObject

/**
 * Provides opt-in device GPS/network location snapshots when explicitly enabled in Settings.
 */
object DeviceLocationReader {

    @SuppressLint("MissingPermission")
    fun readLocation(context: Context): JSONObject {
        if (!ConfigStore.locationSharingEnabled) {
            throw IllegalStateException("Location sharing is disabled in Skyfall settings")
        }
        val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) {
            throw IllegalStateException("Location permission is not granted")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val bg = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
            if (!bg) {
                throw IllegalStateException("Background location permission (Allow all the time) is required")
            }
        }

        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: throw IllegalStateException("LocationManager unavailable")

        val providers = lm.getProviders(true)
        var best: Location? = null
        for (provider in providers) {
            val loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull() ?: continue
            if (best == null || loc.accuracy < best.accuracy) {
                best = loc
            }
        }
        val loc = best ?: throw IllegalStateException("No cached device location available yet")
        return JSONObject().apply {
            put("latitude", loc.latitude)
            put("longitude", loc.longitude)
            put("accuracy", loc.accuracy.toDouble())
            put("provider", loc.provider.orEmpty())
            put("timestamp", loc.time)
        }
    }
}
