package com.example.gpsnmeareceiver

import android.location.Location
import android.location.LocationManager
import android.os.SystemClock

/**
 * Parses NMEA 0183 sentences (GGA, RMC) and produces Android Location objects.
 */
class NmeaParser {

    var latitude: Double = 0.0
        private set
    var longitude: Double = 0.0
        private set
    var altitude: Double = 0.0
        private set
    var speed: Float = 0f
        private set
    var bearing: Float = 0f
        private set
    var satelliteCount: Int = 0
        private set
    var hasFix: Boolean = false
        private set

    fun parse(sentence: String): Location? {
        val trimmed = sentence.trim()
        if (trimmed.length < 6 || trimmed.length > 82) return null
        if (!trimmed.startsWith("$")) return null
        if (!verifyChecksum(trimmed)) return null

        val parts = trimmed.substringBefore('*').split(',')
        if (parts.size < 2) return null

        val type = parts[0]
        return when {
            type.endsWith("GGA") -> parseGGA(parts)
            type.endsWith("RMC") -> parseRMC(parts)
            else -> null
        }
    }

    private fun parseGGA(parts: List<String>): Location? {
        // $xxGGA,time,lat,N/S,lon,E/W,quality,numSat,hdop,alt,M,geoid,M,age,ref*cs
        if (parts.size < 10) return null

        val quality = parts[6].toIntOrNull() ?: 0
        if (quality == 0) {
            hasFix = false
            return null
        }

        hasFix = true
        latitude = parseLatitude(parts[2], parts[3])
        longitude = parseLongitude(parts[4], parts[5])
        if (!isValidCoordinate(latitude, longitude)) { hasFix = false; return null }
        satelliteCount = parts[7].toIntOrNull() ?: 0
        altitude = parts[9].toDoubleOrNull() ?: 0.0

        return buildLocation()
    }

    private fun parseRMC(parts: List<String>): Location? {
        // $xxRMC,time,status,lat,N/S,lon,E/W,speed,course,date,magvar,E/W*cs
        if (parts.size < 8) return null

        val status = parts[2]
        if (status != "A") {
            hasFix = false
            return null
        }

        hasFix = true
        latitude = parseLatitude(parts[3], parts[4])
        longitude = parseLongitude(parts[5], parts[6])
        if (!isValidCoordinate(latitude, longitude)) { hasFix = false; return null }
        speed = parts[7].toFloatOrNull()?.let { it * 0.514444f } ?: 0f // knots to m/s
        bearing = if (parts.size > 8) parts[8].toFloatOrNull() ?: 0f else 0f

        return buildLocation()
    }

    private fun parseLatitude(value: String, direction: String): Double {
        if (value.isEmpty() || value.length < 3) return Double.NaN
        val degrees = value.substring(0, 2).toDoubleOrNull() ?: return Double.NaN
        val minutes = value.substring(2).toDoubleOrNull() ?: return Double.NaN
        val result = degrees + minutes / 60.0
        return if (direction == "S") -result else result
    }

    private fun parseLongitude(value: String, direction: String): Double {
        if (value.isEmpty() || value.length < 4) return Double.NaN
        val degrees = value.substring(0, 3).toDoubleOrNull() ?: return Double.NaN
        val minutes = value.substring(3).toDoubleOrNull() ?: return Double.NaN
        val result = degrees + minutes / 60.0
        return if (direction == "W") -result else result
    }

    private fun isValidCoordinate(lat: Double, lon: Double): Boolean {
        return lat.isFinite() && lon.isFinite()
                && lat >= -90.0 && lat <= 90.0
                && lon >= -180.0 && lon <= 180.0
    }

    private fun verifyChecksum(sentence: String): Boolean {
        val asteriskIndex = sentence.indexOf('*')
        if (asteriskIndex < 0) return false // require checksum for security

        val data = sentence.substring(1, asteriskIndex)
        val expected = sentence.substring(asteriskIndex + 1).trim().uppercase()
        var checksum = 0
        for (c in data) {
            checksum = checksum xor c.code
        }
        val computed = "%02X".format(checksum)
        return computed == expected
    }

    private fun buildLocation(): Location {
        return Location(LocationManager.GPS_PROVIDER).apply {
            this.latitude = this@NmeaParser.latitude
            this.longitude = this@NmeaParser.longitude
            this.altitude = this@NmeaParser.altitude
            this.speed = this@NmeaParser.speed
            this.bearing = this@NmeaParser.bearing
            this.accuracy = 1.0f
            this.time = System.currentTimeMillis()
            this.elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
        }
    }
}
