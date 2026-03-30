package com.example.gpsnmeareceiver

import android.content.Context
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.Build

class MockLocationProvider(context: Context) {

    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager

    private var isActive = false

    fun start() {
        if (isActive) return
        try {
            locationManager.addTestProvider(
                LocationManager.GPS_PROVIDER,
                false, false, false, false, true, true, true,
                ProviderProperties.POWER_USAGE_LOW,
                ProviderProperties.ACCURACY_FINE
            )
            locationManager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true)
            isActive = true
        } catch (e: SecurityException) {
            throw IllegalStateException(
                "App must be set as mock location provider in Developer Settings", e
            )
        } catch (e: IllegalArgumentException) {
            // Provider may already exist, try enabling
            try {
                locationManager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, true)
                isActive = true
            } catch (ex: Exception) {
                throw IllegalStateException("Cannot set up mock location provider", ex)
            }
        }
    }

    fun pushLocation(location: Location) {
        if (!isActive) return
        try {
            locationManager.setTestProviderLocation(LocationManager.GPS_PROVIDER, location)
        } catch (_: Exception) {
            // Silently ignore if provider was removed externally
        }
    }

    fun stop() {
        if (!isActive) return
        try {
            locationManager.setTestProviderEnabled(LocationManager.GPS_PROVIDER, false)
            locationManager.removeTestProvider(LocationManager.GPS_PROVIDER)
        } catch (_: Exception) {
            // Ignore cleanup errors
        }
        isActive = false
    }
}
