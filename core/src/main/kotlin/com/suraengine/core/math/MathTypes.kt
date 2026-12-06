package com.suraengine.core.math

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec2(
    var x: Float = 0f,
    var y: Float = 0f,
) {
    fun copyOf(): Vec2 = Vec2(x, y)
    operator fun plus(other: Vec2): Vec2 = Vec2(x + other.x, y + other.y)
    operator fun minus(other: Vec2): Vec2 = Vec2(x - other.x, y - other.y)
    operator fun times(scalar: Float): Vec2 = Vec2(x * scalar, y * scalar)
    operator fun div(scalar: Float): Vec2 = Vec2(x / scalar, y / scalar)
    fun length(): Float = sqrt(x * x + y * y)
    fun normalized(): Vec2 {
        val len = length()
        return if (len > 1e-6f) Vec2(x / len, y / len) else Vec2(0f, 0f)
    }
    fun dot(other: Vec2): Float = x * other.x + y * other.y
    fun distanceTo(other: Vec2): Float = (this - other).length()

    companion object {
        val ZERO: Vec2 get() = Vec2(0f, 0f)
        val ONE: Vec2 get() = Vec2(1f, 1f)
    }
}

data class Vec3(
    var x: Float = 0f,
    var y: Float = 0f,
    var z: Float = 0f,
) {
    fun copyOf(): Vec3 = Vec3(x, y, z)
    operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(scalar: Float): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)
    operator fun div(scalar: Float): Vec3 = Vec3(x / scalar, y / scalar, z / scalar)
    fun length(): Float = sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 0f, 0f)
    }
    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z
    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x,
    )
    fun distanceTo(other: Vec3): Float = (this - other).length()

    companion object {
        val ZERO: Vec3 get() = Vec3(0f, 0f, 0f)
        val ONE: Vec3 get() = Vec3(1f, 1f, 1f)
        val UP: Vec3 get() = Vec3(0f, 1f, 0f)
        val FORWARD: Vec3 get() = Vec3(0f, 0f, -1f)
    }
}

data class ColorRgba(
    var r: Float = 1f,
    var g: Float = 1f,
    var b: Float = 1f,
    var a: Float = 1f,
) {
    fun copyOf(): ColorRgba = ColorRgba(r, g, b, a)

    fun toHexRgb(): String {
        val ri = (MathUtil.clamp(r, 0f, 1f) * 255f).toInt()
        val gi = (MathUtil.clamp(g, 0f, 1f) * 255f).toInt()
        val bi = (MathUtil.clamp(b, 0f, 1f) * 255f).toInt()
        return String.format("#%02X%02X%02X", ri, gi, bi)
    }

    companion object {
        val WHITE: ColorRgba get() = ColorRgba(1f, 1f, 1f, 1f)
        val BLACK: ColorRgba get() = ColorRgba(0f, 0f, 0f, 1f)
        val CHARCOAL_BG: ColorRgba get() = fromHex("#202329")
        val MUTED_BLUE: ColorRgba get() = fromHex("#4A7AB5")
        val SUBTLE_GREEN: ColorRgba get() = fromHex("#4E8C62")
        val MUTED_AMBER: ColorRgba get() = fromHex("#B5894A")

        fun fromHex(hex: String, alpha: Float = 1f): ColorRgba {
            val clean = hex.trim().removePrefix("#")
            return when (clean.length) {
                6 -> {
                    val r = clean.substring(0, 2).toInt(16) / 255f
                    val g = clean.substring(2, 4).toInt(16) / 255f
                    val b = clean.substring(4, 6).toInt(16) / 255f
                    ColorRgba(r, g, b, alpha)
                }
                8 -> {
                    val r = clean.substring(0, 2).toInt(16) / 255f
                    val g = clean.substring(2, 4).toInt(16) / 255f
                    val b = clean.substring(4, 6).toInt(16) / 255f
                    val a = clean.substring(6, 8).toInt(16) / 255f
                    ColorRgba(r, g, b, a)
                }
                else -> ColorRgba(1f, 1f, 1f, alpha)
            }
        }
    }
}

data class Rect2(
    var x: Float = 0f,
    var y: Float = 0f,
    var width: Float = 1f,
    var height: Float = 1f,
) {
    fun copyOf(): Rect2 = Rect2(x, y, width, height)
    fun contains(px: Float, py: Float): Boolean =
        px >= x && px <= x + width && py >= y && py <= y + height
}

data class Bounds3(
    val min: Vec3,
    val max: Vec3,
) {
    val center: Vec3 get() = Vec3((min.x + max.x) * 0.5f, (min.y + max.y) * 0.5f, (min.z + max.z) * 0.5f)
    val extents: Vec3 get() = Vec3((max.x - min.x) * 0.5f, (max.y - min.y) * 0.5f, (max.z - min.z) * 0.5f)

    fun intersects(other: Bounds3): Boolean =
        min.x <= other.max.x && max.x >= other.min.x &&
            min.y <= other.max.y && max.y >= other.min.y &&
            min.z <= other.max.z && max.z >= other.min.z

    companion object {
        fun fromCenterSize(center: Vec3, size: Vec3): Bounds3 {
            val hx = abs(size.x) * 0.5f
            val hy = abs(size.y) * 0.5f
            val hz = abs(size.z) * 0.5f
            return Bounds3(
                min = Vec3(center.x - hx, center.y - hy, center.z - hz),
                max = Vec3(center.x + hx, center.y + hy, center.z + hz),
            )
        }
    }
}

data class Ray3(
    val origin: Vec3,
    val direction: Vec3,
) {
    fun pointAt(t: Float): Vec3 = origin + direction * t
}

object MathUtil {
    const val DEG_TO_RAD: Float = (PI / 180.0).toFloat()
    const val RAD_TO_DEG: Float = (180.0 / PI).toFloat()

    fun clamp(value: Float, minVal: Float, maxVal: Float): Float =
        max(minVal, min(maxVal, value))

    fun lerp(a: Float, b: Float, t: Float): Float = a + (b - a) * t

    fun smoothStep(t: Float): Float {
        val c = clamp(t, 0f, 1f)
        return c * c * (3f - 2f * c)
    }

    /**
     * Tests whether a 2D point lies inside an oriented rectangle centered at (cx, cy).
     */
    fun pointInRotatedBox2D(
        px: Float,
        py: Float,
        cx: Float,
        cy: Float,
        width: Float,
        height: Float,
        rotationDeg: Float,
    ): Boolean {
        val dx = px - cx
        val dy = py - cy
        val rad = -rotationDeg * DEG_TO_RAD
        val cosR = cos(rad.toDouble()).toFloat()
        val sinR = sin(rad.toDouble()).toFloat()
        val localX = dx * cosR - dy * sinR
        val localY = dx * sinR + dy * cosR
        val hw = abs(width) * 0.5f
        val hh = abs(height) * 0.5f
        return localX >= -hw && localX <= hw && localY >= -hh && localY <= hh
    }

    /**
     * Slab method for Ray vs AABB intersection. Returns hit distance t >= 0 or null if missed.
     */
    fun intersectRayBounds(ray: Ray3, bounds: Bounds3): Float? {
        var tmin = Float.NEGATIVE_INFINITY
        var tmax = Float.POSITIVE_INFINITY

        val origins = floatArrayOf(ray.origin.x, ray.origin.y, ray.origin.z)
        val dirs = floatArrayOf(ray.direction.x, ray.direction.y, ray.direction.z)
        val mins = floatArrayOf(bounds.min.x, bounds.min.y, bounds.min.z)
        val maxs = floatArrayOf(bounds.max.x, bounds.max.y, bounds.max.z)

        for (i in 0..2) {
            if (abs(dirs[i]) < 1e-7f) {
                if (origins[i] < mins[i] || origins[i] > maxs[i]) return null
            } else {
                val invD = 1f / dirs[i]
                var t1 = (mins[i] - origins[i]) * invD
                var t2 = (maxs[i] - origins[i]) * invD
                if (t1 > t2) {
                    val tmp = t1
                    t1 = t2
                    t2 = tmp
                }
                tmin = max(tmin, t1)
                tmax = min(tmax, t2)
                if (tmin > tmax) return null
            }
        }
        return when {
            tmax < 0f -> null
            tmin >= 0f -> tmin
            else -> tmax
        }
    }

    /**
     * Ray vs Sphere intersection. Returns nearest positive t or null.
     */
    fun intersectRaySphere(ray: Ray3, center: Vec3, radius: Float): Float? {
        val dir = ray.direction.normalized()
        val oc = ray.origin - center
        val b = oc.dot(dir)
        val c = oc.dot(oc) - radius * radius
        val discriminant = b * b - c
        if (discriminant < 0f) return null
        val sqrtD = sqrt(discriminant)
        val t1 = -b - sqrtD
        if (t1 >= 0f) return t1
        val t2 = -b + sqrtD
        return if (t2 >= 0f) t2 else null
    }
}
