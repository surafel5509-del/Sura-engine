package com.suraengine.core.models

import com.suraengine.core.math.Vec2
import com.suraengine.core.math.Vec3
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Editable triangle/polygon face referencing vertex and UV indices.
 */
data class MeshFace(
    val vertexIndices: IntArray,
    val uvIndices: IntArray = IntArray(vertexIndices.size) { 0 },
) {
    fun copyOf(): MeshFace = MeshFace(vertexIndices.copyOf(), uvIndices.copyOf())
}

data class MeshBounds3D(val min: Vec3, val max: Vec3) {
    val size: Vec3 get() = max - min
    val center: Vec3 get() = (min + max) * 0.5f
}

data class Triangle3D(
    val a: Vec3,
    val b: Vec3,
    val c: Vec3,
    val normal: Vec3,
)

enum class ModelTemplate3D(val displayName: String, val category: String) {
    CUBE("Beveled Cube", "Primitives"),
    SPHERE("UV Sphere", "Primitives"),
    CYLINDER("Cylinder", "Primitives"),
    CONE("Cone", "Primitives"),
    TORUS("Torus Ring", "Primitives"),
    CAPSULE("Capsule", "Primitives"),
    PYRAMID("Pyramid", "Primitives"),
    SPORTS_CAR("Sports Race Car", "Vehicles"),
    RACING_WHEEL("Racing Tire & Rim", "Vehicles"),
    START_GANTRY("Race Start Gantry", "Track"),
    RAMP_JUMP("Stunt Jump Ramp", "Track"),
    ROAD_BARREL("Track Barrier Cone", "Track"),
    CITY_BUILDING("Skyscraper Tower", "Environment"),
    PINE_TREE("Low-Poly Pine Tree", "Environment"),
}

/**
 * Full procedural & editable 3D mesh representation powering SURA ENGINE v3.0's
 * on-device 3D Model Editor, built-in 3D asset pack, and Wavefront .obj import/export.
 */
class ProceduralMesh3D(
    var name: String = "CustomModel",
    val vertices: MutableList<Vec3> = mutableListOf(),
    val uvs: MutableList<Vec2> = mutableListOf(Vec2(0f, 0f), Vec2(1f, 0f), Vec2(1f, 1f), Vec2(0f, 1f)),
    val faces: MutableList<MeshFace> = mutableListOf(),
) {
    val vertexCount: Int get() = vertices.size
    val faceCount: Int get() = faces.size
    val triangleCount: Int
        get() = faces.sumOf { max(0, it.vertexIndices.size - 2) }

    fun copy(): ProceduralMesh3D = ProceduralMesh3D(
        name = name,
        vertices = vertices.map { it.copyOf() }.toMutableList(),
        uvs = uvs.map { it.copyOf() }.toMutableList(),
        faces = faces.map { it.copyOf() }.toMutableList(),
    )

    fun computeBounds(): MeshBounds3D {
        if (vertices.isEmpty()) return MeshBounds3D(Vec3.ZERO, Vec3.ZERO)
        var minX = Float.POSITIVE_INFINITY; var minY = Float.POSITIVE_INFINITY; var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY; var maxZ = Float.NEGATIVE_INFINITY
        for (v in vertices) {
            if (v.x < minX) minX = v.x; if (v.x > maxX) maxX = v.x
            if (v.y < minY) minY = v.y; if (v.y > maxY) maxY = v.y
            if (v.z < minZ) minZ = v.z; if (v.z > maxZ) maxZ = v.z
        }
        return MeshBounds3D(Vec3(minX, minY, minZ), Vec3(maxX, maxY, maxZ))
    }

    fun computeTriangles(): List<Triangle3D> {
        val out = ArrayList<Triangle3D>(triangleCount)
        for (f in faces) {
            val idx = f.vertexIndices
            if (idx.size < 3) continue
            val v0 = vertices.getOrNull(idx[0]) ?: continue
            for (k in 1 until idx.size - 1) {
                val v1 = vertices.getOrNull(idx[k]) ?: continue
                val v2 = vertices.getOrNull(idx[k + 1]) ?: continue
                val n = (v1 - v0).cross(v2 - v0).normalized()
                out.add(Triangle3D(v0, v1, v2, if (n.lengthSquared() < 1e-6f) Vec3.UP else n))
            }
        }
        return out
    }

    // ────────────────────────── 3D Modeling Operations ──────────────────────────

    fun scale(sx: Float, sy: Float, sz: Float): ProceduralMesh3D {
        for (i in vertices.indices) {
            val v = vertices[i]
            vertices[i] = Vec3(v.x * sx, v.y * sy, v.z * sz)
        }
        return this
    }

    fun translate(dx: Float, dy: Float, dz: Float): ProceduralMesh3D {
        for (i in vertices.indices) {
            val v = vertices[i]
            vertices[i] = Vec3(v.x + dx, v.y + dy, v.z + dz)
        }
        return this
    }

    fun rotateY(degrees: Float): ProceduralMesh3D {
        val rad = Math.toRadians(degrees.toDouble())
        val c = cos(rad).toFloat()
        val s = sin(rad).toFloat()
        for (i in vertices.indices) {
            val v = vertices[i]
            vertices[i] = Vec3(v.x * c + v.z * s, v.y, -v.x * s + v.z * c)
        }
        return this
    }

    /** Tapers X & Z scale progressively from bottom (1.0) to top ([topScale]). */
    fun taperY(topScale: Float): ProceduralMesh3D {
        val b = computeBounds()
        val span = (b.max.y - b.min.y).coerceAtLeast(1e-4f)
        for (i in vertices.indices) {
            val v = vertices[i]
            val t = ((v.y - b.min.y) / span).coerceIn(0f, 1f)
            val s = 1f + (topScale - 1f) * t
            vertices[i] = Vec3(v.x * s, v.y, v.z * s)
        }
        return this
    }

    /** Twists geometry smoothly around the Y axis by [degrees] from bottom to top. */
    fun twistY(degrees: Float): ProceduralMesh3D {
        val b = computeBounds()
        val span = (b.max.y - b.min.y).coerceAtLeast(1e-4f)
        val totalRad = Math.toRadians(degrees.toDouble())
        for (i in vertices.indices) {
            val v = vertices[i]
            val t = ((v.y - b.min.y) / span) - 0.5f
            val angle = totalRad * t
            val c = cos(angle).toFloat()
            val s = sin(angle).toFloat()
            vertices[i] = Vec3(v.x * c - v.z * s, v.y, v.x * s + v.z * c)
        }
        return this
    }

    /** Bends geometry along Z into an arch along Y by [degrees]. */
    fun bendZ(degrees: Float): ProceduralMesh3D {
        val b = computeBounds()
        val span = (b.max.z - b.min.z).coerceAtLeast(1e-4f)
        val maxRad = Math.toRadians(degrees.toDouble()).toFloat()
        for (i in vertices.indices) {
            val v = vertices[i]
            val t = (v.z - b.center.z) / span
            val a = t * maxRad
            val lift = (1f - cos(a.toDouble()).toFloat()) * span * 0.5f
            vertices[i] = Vec3(v.x, v.y + lift * (if (degrees >= 0f) 1f else -1f), v.z)
        }
        return this
    }

    /** Midpoint triangle subdivision (4x triangle density per pass, capped safely for mobile). */
    fun subdivide(): ProceduralMesh3D {
        if (triangleCount > 2400) return this
        val edgeMidCache = HashMap<Long, Int>()
        fun midpoint(i0: Int, i1: Int): Int {
            val lo = min(i0, i1).toLong()
            val hi = max(i0, i1).toLong()
            val key = (hi shl 32) or (lo and 0xFFFFFFFFL)
            return edgeMidCache.getOrPut(key) {
                val mid = (vertices[i0] + vertices[i1]) * 0.5f
                vertices.add(mid)
                vertices.lastIndex
            }
        }
        val newFaces = ArrayList<MeshFace>(faces.size * 4)
        for (f in faces) {
            val idx = f.vertexIndices
            if (idx.size < 3) continue
            for (k in 1 until idx.size - 1) {
                val a = idx[0]; val b = idx[k]; val c = idx[k + 1]
                val ab = midpoint(a, b)
                val bc = midpoint(b, c)
                val ca = midpoint(c, a)
                newFaces.add(MeshFace(intArrayOf(a, ab, ca)))
                newFaces.add(MeshFace(intArrayOf(ab, b, bc)))
                newFaces.add(MeshFace(intArrayOf(ca, bc, c)))
                newFaces.add(MeshFace(intArrayOf(ab, bc, ca)))
            }
        }
        faces.clear()
        faces.addAll(newFaces)
        generateBoxUVs()
        return this
    }

    /** Extrudes the highest upward-facing faces along +Y with optional [inset] factor. */
    fun extrudeTopFaces(height: Float = 0.35f, inset: Float = 0.86f): ProceduralMesh3D {
        if (faces.isEmpty() || faces.size > 1600) return this
        val b = computeBounds()
        val thresholdY = b.max.y - (b.max.y - b.min.y) * 0.22f
        val topIndices = ArrayList<Int>()
        for (fi in faces.indices) {
            val f = faces[fi]
            if (f.vertexIndices.size < 3) continue
            val v0 = vertices[f.vertexIndices[0]]
            val v1 = vertices[f.vertexIndices[1]]
            val v2 = vertices[f.vertexIndices[2]]
            val normal = (v1 - v0).cross(v2 - v0).normalized()
            val avgY = f.vertexIndices.map { vertices[it].y }.average().toFloat()
            if (normal.y > 0.55f && avgY >= thresholdY) {
                topIndices.add(fi)
            }
        }
        if (topIndices.isEmpty()) return this

        val addedFaces = ArrayList<MeshFace>()
        for (fi in topIndices) {
            val f = faces[fi]
            val n = f.vertexIndices.size
            var cx = 0f; var cy = 0f; var cz = 0f
            for (vi in f.vertexIndices) {
                val v = vertices[vi]; cx += v.x; cy += v.y; cz += v.z
            }
            cx /= n; cy /= n; cz /= n
            val newCap = IntArray(n)
            for (k in 0 until n) {
                val orig = vertices[f.vertexIndices[k]]
                val extruded = Vec3(
                    cx + (orig.x - cx) * inset,
                    orig.y + height,
                    cz + (orig.z - cz) * inset,
                )
                vertices.add(extruded)
                newCap[k] = vertices.lastIndex
            }
            for (k in 0 until n) {
                val next = (k + 1) % n
                val b0 = f.vertexIndices[k]
                val b1 = f.vertexIndices[next]
                val t1 = newCap[next]
                val t0 = newCap[k]
                addedFaces.add(MeshFace(intArrayOf(b0, b1, t1, t0)))
            }
            faces[fi] = MeshFace(newCap)
        }
        faces.addAll(addedFaces)
        generateBoxUVs()
        return this
    }

    /** Organic deterministic noise displacement for rocks, terrain, foliage, and sculpts. */
    fun sculptNoise(amplitude: Float = 0.08f, seed: Int = 1337): ProceduralMesh3D {
        for (i in vertices.indices) {
            val v = vertices[i]
            val nx = sin((v.x * 4.3f + v.y * 2.9f + seed * 0.13f).toDouble()).toFloat()
            val ny = cos((v.y * 3.7f + v.z * 5.1f + seed * 0.27f).toDouble()).toFloat()
            val nz = sin((v.z * 4.7f - v.x * 3.1f + seed * 0.41f).toDouble()).toFloat()
            vertices[i] = Vec3(v.x + nx * amplitude, v.y + ny * amplitude, v.z + nz * amplitude)
        }
        return this
    }

    /** Mirrors the mesh across the X=0 plane (adding a symmetric counterpart). */
    fun mirrorX(): ProceduralMesh3D {
        val baseV = vertices.size
        val origVerts = vertices.map { it.copyOf() }
        val origFaces = faces.map { it.copyOf() }
        for (v in origVerts) {
            vertices.add(Vec3(-v.x, v.y, v.z))
        }
        for (f in origFaces) {
            val mirroredIdx = IntArray(f.vertexIndices.size) { k ->
                baseV + f.vertexIndices[f.vertexIndices.size - 1 - k]
            }
            val mirroredUv = IntArray(f.uvIndices.size) { k ->
                f.uvIndices[f.uvIndices.size - 1 - k]
            }
            faces.add(MeshFace(mirroredIdx, mirroredUv))
        }
        return this
    }

    /** Reverses face winding order (flips all normals inside-out). */
    fun flipNormals(): ProceduralMesh3D {
        for (i in faces.indices) {
            val f = faces[i]
            faces[i] = MeshFace(f.vertexIndices.reversedArray(), f.uvIndices.reversedArray())
        }
        return this
    }

    /** Centers X and Z at 0 and rests the lowest point on Y = 0 (game-ready ground pivot!). */
    fun snapToGround(): ProceduralMesh3D {
        val b = computeBounds()
        return translate(-b.center.x, -b.min.y, -b.center.z)
    }

    /** Generates clean tri-planar Box UV coordinates for every face corner. */
    fun generateBoxUVs(uvScale: Float = 1f): ProceduralMesh3D {
        val b = computeBounds()
        val spanX = (b.max.x - b.min.x).coerceAtLeast(0.01f)
        val spanY = (b.max.y - b.min.y).coerceAtLeast(0.01f)
        val spanZ = (b.max.z - b.min.z).coerceAtLeast(0.01f)
        uvs.clear()
        for (fi in faces.indices) {
            val f = faces[fi]
            if (f.vertexIndices.size < 3) continue
            val v0 = vertices[f.vertexIndices[0]]
            val v1 = vertices[f.vertexIndices[1]]
            val v2 = vertices[f.vertexIndices[2]]
            val n = (v1 - v0).cross(v2 - v0).normalized()
            val ax = abs(n.x); val ay = abs(n.y); val az = abs(n.z)
            val uvIdx = IntArray(f.vertexIndices.size)
            for (k in f.vertexIndices.indices) {
                val p = vertices[f.vertexIndices[k]]
                val uv = when {
                    ay >= ax && ay >= az -> Vec2(((p.x - b.min.x) / spanX) * uvScale, ((p.z - b.min.z) / spanZ) * uvScale)
                    ax >= az -> Vec2(((p.z - b.min.z) / spanZ) * uvScale, ((p.y - b.min.y) / spanY) * uvScale)
                    else -> Vec2(((p.x - b.min.x) / spanX) * uvScale, ((p.y - b.min.y) / spanY) * uvScale)
                }
                uvs.add(uv)
                uvIdx[k] = uvs.lastIndex
            }
            faces[fi] = MeshFace(f.vertexIndices, uvIdx)
        }
        return this
    }

    /** Merges another mesh's geometry into this mesh. */
    fun merge(other: ProceduralMesh3D): ProceduralMesh3D {
        val vOffset = vertices.size
        val uvOffset = uvs.size
        vertices.addAll(other.vertices.map { it.copyOf() })
        uvs.addAll(other.uvs.map { it.copyOf() })
        for (f in other.faces) {
            val vi = IntArray(f.vertexIndices.size) { f.vertexIndices[it] + vOffset }
            val ui = IntArray(f.uvIndices.size) { f.uvIndices[it] + uvOffset }
            faces.add(MeshFace(vi, ui))
        }
        return this
    }

    // ────────────────────────── Wavefront .OBJ Export & Import ──────────────────────────

    fun toObj(smoothNormals: Boolean = false): String {
        if (uvs.isEmpty()) generateBoxUVs()
        val sb = StringBuilder(4096)
        sb.append("# SURA ENGINE v3.0 3D Model Export\n")
        sb.append("o ").append(name.replace(Regex("[^A-Za-z0-9_\\-]"), "_")).append('\n')
        for (v in vertices) {
            sb.append(String.format(Locale.US, "v %.5f %.5f %.5f\n", v.x, v.y, v.z))
        }
        for (uv in uvs) {
            sb.append(String.format(Locale.US, "vt %.5f %.5f\n", uv.x, uv.y))
        }

        if (smoothNormals) {
            val accum = Array(vertices.size) { Vec3.ZERO }
            for (f in faces) {
                if (f.vertexIndices.size < 3) continue
                val v0 = vertices[f.vertexIndices[0]]
                val v1 = vertices[f.vertexIndices[1]]
                val v2 = vertices[f.vertexIndices[2]]
                val n = (v1 - v0).cross(v2 - v0).normalized()
                for (vi in f.vertexIndices) accum[vi] = accum[vi] + n
            }
            for (n in accum) {
                val u = n.normalized().let { if (it.lengthSquared() < 1e-6f) Vec3.UP else it }
                sb.append(String.format(Locale.US, "vn %.5f %.5f %.5f\n", u.x, u.y, u.z))
            }
            for (f in faces) {
                val idx = f.vertexIndices
                if (idx.size < 3) continue
                for (k in 1 until idx.size - 1) {
                    val a = idx[0] + 1; val b = idx[k] + 1; val c = idx[k + 1] + 1
                    val ua = (f.uvIndices.getOrElse(0) { 0 }.coerceIn(0, uvs.lastIndex)) + 1
                    val ub = (f.uvIndices.getOrElse(k) { 0 }.coerceIn(0, uvs.lastIndex)) + 1
                    val uc = (f.uvIndices.getOrElse(k + 1) { 0 }.coerceIn(0, uvs.lastIndex)) + 1
                    sb.append("f $a/$ua/$a $b/$ub/$b $c/$uc/$c\n")
                }
            }
        } else {
            val faceNormals = ArrayList<Vec3>(faces.size)
            for (f in faces) {
                val n = if (f.vertexIndices.size >= 3) {
                    val v0 = vertices[f.vertexIndices[0]]
                    val v1 = vertices[f.vertexIndices[1]]
                    val v2 = vertices[f.vertexIndices[2]]
                    (v1 - v0).cross(v2 - v0).normalized().let { if (it.lengthSquared() < 1e-6f) Vec3.UP else it }
                } else Vec3.UP
                faceNormals.add(n)
                sb.append(String.format(Locale.US, "vn %.5f %.5f %.5f\n", n.x, n.y, n.z))
            }
            for (fi in faces.indices) {
                val f = faces[fi]
                val idx = f.vertexIndices
                if (idx.size < 3) continue
                val vn = fi + 1
                for (k in 1 until idx.size - 1) {
                    val a = idx[0] + 1; val b = idx[k] + 1; val c = idx[k + 1] + 1
                    val ua = (f.uvIndices.getOrElse(0) { 0 }.coerceIn(0, uvs.lastIndex)) + 1
                    val ub = (f.uvIndices.getOrElse(k) { 0 }.coerceIn(0, uvs.lastIndex)) + 1
                    val uc = (f.uvIndices.getOrElse(k + 1) { 0 }.coerceIn(0, uvs.lastIndex)) + 1
                    sb.append("f $a/$ua/$vn $b/$ub/$vn $c/$uc/$vn\n")
                }
            }
        }
        return sb.toString()
    }

    companion object {
        fun fromObj(objText: String, name: String = "ImportedMesh"): ProceduralMesh3D {
            val verts = mutableListOf<Vec3>()
            val texCoords = mutableListOf<Vec2>()
            val faceList = mutableListOf<MeshFace>()
            var parsedName = name

            for (rawLine in objText.lines()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                val parts = line.split(Regex("\\s+"))
                when (parts[0]) {
                    "o", "g" -> if (parts.size >= 2) parsedName = parts[1]
                    "v" -> if (parts.size >= 4) {
                        verts.add(
                            Vec3(
                                parts[1].toFloatOrNull() ?: 0f,
                                parts[2].toFloatOrNull() ?: 0f,
                                parts[3].toFloatOrNull() ?: 0f,
                            ),
                        )
                    }
                    "vt" -> if (parts.size >= 3) {
                        texCoords.add(
                            Vec2(
                                parts[1].toFloatOrNull() ?: 0f,
                                parts[2].toFloatOrNull() ?: 0f,
                            ),
                        )
                    }
                    "f" -> if (parts.size >= 4) {
                        val vi = IntArray(parts.size - 1)
                        val ui = IntArray(parts.size - 1)
                        var valid = true
                        for (k in 1 until parts.size) {
                            val sub = parts[k].split("/")
                            val rawV = sub[0].toIntOrNull()
                            if (rawV == null) { valid = false; break }
                            val resolvedV = if (rawV > 0) rawV - 1 else verts.size + rawV
                            if (resolvedV !in verts.indices) { valid = false; break }
                            vi[k - 1] = resolvedV
                            val rawT = sub.getOrNull(1)?.toIntOrNull()
                            ui[k - 1] = when {
                                rawT == null || texCoords.isEmpty() -> 0
                                rawT > 0 -> (rawT - 1).coerceIn(0, texCoords.lastIndex)
                                else -> (texCoords.size + rawT).coerceIn(0, texCoords.lastIndex)
                            }
                        }
                        if (valid) faceList.add(MeshFace(vi, ui))
                    }
                }
            }
            if (texCoords.isEmpty()) {
                texCoords.addAll(listOf(Vec2(0f, 0f), Vec2(1f, 0f), Vec2(1f, 1f), Vec2(0f, 1f)))
            }
            val mesh = ProceduralMesh3D(parsedName, verts, texCoords, faceList)
            if (texCoords.size <= 4) mesh.generateBoxUVs()
            return mesh
        }

        fun createTemplate(template: ModelTemplate3D): ProceduralMesh3D = when (template) {
            ModelTemplate3D.CUBE -> createBox("Cube", 1f, 1f, 1f)
            ModelTemplate3D.SPHERE -> createSphere("Sphere", 0.55f, 14, 10)
            ModelTemplate3D.CYLINDER -> createCylinder("Cylinder", 0.48f, 0.48f, 1.2f, 14)
            ModelTemplate3D.CONE -> createCylinder("Cone", 0.55f, 0.02f, 1.25f, 14)
            ModelTemplate3D.TORUS -> createTorus("Torus", 0.45f, 0.16f, 16, 10)
            ModelTemplate3D.CAPSULE -> createCapsule("Capsule", 0.35f, 0.7f, 12)
            ModelTemplate3D.PYRAMID -> createCylinder("Pyramid", 0.65f, 0.01f, 1.1f, 4).rotateY(45f)
            ModelTemplate3D.SPORTS_CAR -> createSportsCar()
            ModelTemplate3D.RACING_WHEEL -> createRacingWheel()
            ModelTemplate3D.START_GANTRY -> createStartGantry()
            ModelTemplate3D.RAMP_JUMP -> createJumpRamp()
            ModelTemplate3D.ROAD_BARREL -> createTrackCone()
            ModelTemplate3D.CITY_BUILDING -> createCityBuilding()
            ModelTemplate3D.PINE_TREE -> createPineTree()
        }

        fun createBox(name: String, w: Float, h: Float, d: Float, cx: Float = 0f, cy: Float = 0f, cz: Float = 0f): ProceduralMesh3D {
            val hx = w * 0.5f; val hy = h * 0.5f; val hz = d * 0.5f
            val verts = mutableListOf(
                Vec3(cx - hx, cy - hy, cz + hz), Vec3(cx + hx, cy - hy, cz + hz),
                Vec3(cx + hx, cy + hy, cz + hz), Vec3(cx - hx, cy + hy, cz + hz),
                Vec3(cx - hx, cy - hy, cz - hz), Vec3(cx + hx, cy - hy, cz - hz),
                Vec3(cx + hx, cy + hy, cz - hz), Vec3(cx - hx, cy + hy, cz - hz),
            )
            val faces = mutableListOf(
                MeshFace(intArrayOf(0, 1, 2, 3)), // front +Z
                MeshFace(intArrayOf(5, 4, 7, 6)), // back -Z
                MeshFace(intArrayOf(4, 0, 3, 7)), // left -X
                MeshFace(intArrayOf(1, 5, 6, 2)), // right +X
                MeshFace(intArrayOf(3, 2, 6, 7)), // top +Y
                MeshFace(intArrayOf(4, 5, 1, 0)), // bottom -Y
            )
            return ProceduralMesh3D(name, verts, mutableListOf(), faces).generateBoxUVs()
        }

        fun createSphere(name: String, radius: Float, segsU: Int = 14, segsV: Int = 10): ProceduralMesh3D {
            val mesh = ProceduralMesh3D(name, mutableListOf(), mutableListOf(), mutableListOf())
            for (v in 0..segsV) {
                val phi = PI * v / segsV
                val y = (cos(phi) * radius).toFloat()
                val ringR = (sin(phi) * radius).toFloat()
                for (u in 0 until segsU) {
                    val theta = 2.0 * PI * u / segsU
                    mesh.vertices.add(Vec3((cos(theta) * ringR).toFloat(), y, (sin(theta) * ringR).toFloat()))
                }
            }
            for (v in 0 until segsV) {
                for (u in 0 until segsU) {
                    val nextU = (u + 1) % segsU
                    val a = v * segsU + u
                    val b = v * segsU + nextU
                    val c = (v + 1) * segsU + nextU
                    val d = (v + 1) * segsU + u
                    mesh.faces.add(MeshFace(intArrayOf(a, d, c, b)))
                }
            }
            return mesh.generateBoxUVs()
        }

        fun createCylinder(name: String, radiusBottom: Float, radiusTop: Float, height: Float, segs: Int = 14): ProceduralMesh3D {
            val mesh = ProceduralMesh3D(name, mutableListOf(), mutableListOf(), mutableListOf())
            val hy = height * 0.5f
            for (i in 0 until segs) {
                val a = 2.0 * PI * i / segs
                val c = cos(a).toFloat(); val s = sin(a).toFloat()
                mesh.vertices.add(Vec3(c * radiusBottom, -hy, s * radiusBottom))
                mesh.vertices.add(Vec3(c * radiusTop, hy, s * radiusTop))
            }
            val bottomCenter = mesh.vertices.size; mesh.vertices.add(Vec3(0f, -hy, 0f))
            val topCenter = mesh.vertices.size; mesh.vertices.add(Vec3(0f, hy, 0f))

            for (i in 0 until segs) {
                val next = (i + 1) % segs
                val b0 = i * 2; val t0 = i * 2 + 1
                val b1 = next * 2; val t1 = next * 2 + 1
                mesh.faces.add(MeshFace(intArrayOf(b0, b1, t1, t0)))
                mesh.faces.add(MeshFace(intArrayOf(bottomCenter, b1, b0)))
                mesh.faces.add(MeshFace(intArrayOf(topCenter, t0, t1)))
            }
            return mesh.generateBoxUVs()
        }

        fun createTorus(name: String, majorR: Float, minorR: Float, segsMajor: Int = 16, segsMinor: Int = 10): ProceduralMesh3D {
            val mesh = ProceduralMesh3D(name, mutableListOf(), mutableListOf(), mutableListOf())
            for (i in 0 until segsMajor) {
                val u = 2.0 * PI * i / segsMajor
                val cu = cos(u).toFloat(); val su = sin(u).toFloat()
                for (j in 0 until segsMinor) {
                    val v = 2.0 * PI * j / segsMinor
                    val r = majorR + minorR * cos(v).toFloat()
                    val y = minorR * sin(v).toFloat()
                    mesh.vertices.add(Vec3(r * cu, y, r * su))
                }
            }
            for (i in 0 until segsMajor) {
                val ni = (i + 1) % segsMajor
                for (j in 0 until segsMinor) {
                    val nj = (j + 1) % segsMinor
                    val a = i * segsMinor + j
                    val b = ni * segsMinor + j
                    val c = ni * segsMinor + nj
                    val d = i * segsMinor + nj
                    mesh.faces.add(MeshFace(intArrayOf(a, b, c, d)))
                }
            }
            return mesh.generateBoxUVs()
        }

        fun createCapsule(name: String, radius: Float, cylinderH: Float, segs: Int = 12): ProceduralMesh3D {
            val body = createCylinder(name, radius, radius, cylinderH, segs)
            val top = createSphere("top", radius, segs, 6).translate(0f, cylinderH * 0.5f, 0f)
            val bot = createSphere("bot", radius, segs, 6).translate(0f, -cylinderH * 0.5f, 0f)
            return body.merge(top).merge(bot).generateBoxUVs()
        }

        /** Aerodynamic GT Super-Sports Racing Car with sculpted nose, cockpit cabin, sidepods, rear wing & wheel arches! */
        fun createSportsCar(): ProceduralMesh3D {
            val car = ProceduralMesh3D("ApexGT_SportsCar", mutableListOf(), mutableListOf(), mutableListOf())
            // Lower chassis deck (forward is -Z so front nose is toward -Z)
            car.merge(createBox("chassis", 1.92f, 0.36f, 4.30f, 0f, 0.44f, 0f))
            // Sculpted tapered front hood / nose cone
            val nose = createBox("nose", 1.76f, 0.28f, 1.55f, 0f, 0.66f, -1.32f).taperY(0.84f)
            car.merge(nose)
            // Front aero splitter lip
            car.merge(createBox("splitter", 1.98f, 0.10f, 0.52f, 0f, 0.28f, -2.14f))
            // Side aero skirts
            car.merge(createBox("skirtL", 0.20f, 0.26f, 2.15f, -0.98f, 0.42f, 0.05f))
            car.merge(createBox("skirtR", 0.20f, 0.26f, 2.15f, 0.98f, 0.42f, 0.05f))
            // Sleek tapered cockpit canopy
            val cabin = createBox("cabin", 1.42f, 0.52f, 1.85f, 0f, 0.96f, 0.12f).taperY(0.72f)
            car.merge(cabin)
            // Rear engine deck & diffuser
            car.merge(createBox("rearDeck", 1.84f, 0.32f, 1.15f, 0f, 0.68f, 1.52f))
            car.merge(createBox("diffuser", 1.70f, 0.20f, 0.28f, 0f, 0.30f, 2.15f))
            // GT Rear Wing Spoiler & Struts
            car.merge(createBox("wingStrutL", 0.08f, 0.42f, 0.24f, -0.62f, 0.98f, 1.92f))
            car.merge(createBox("wingStrutR", 0.08f, 0.42f, 0.24f, 0.62f, 0.98f, 1.92f))
            car.merge(createBox("wingBlade", 1.98f, 0.08f, 0.40f, 0f, 1.22f, 1.96f))
            car.merge(createBox("wingPlateL", 0.05f, 0.28f, 0.46f, -0.99f, 1.22f, 1.96f))
            car.merge(createBox("wingPlateR", 0.05f, 0.28f, 0.46f, 0.99f, 1.22f, 1.96f))
            // Four sculpted tires integrated around wheel wells
            val wheelOffsets = listOf(
                Vec3(-0.96f, 0.36f, -1.30f), Vec3(0.96f, 0.36f, -1.30f),
                Vec3(-0.98f, 0.38f, 1.32f), Vec3(0.98f, 0.38f, 1.32f),
            )
            for (wp in wheelOffsets) {
                car.merge(createRacingWheel().scale(0.96f, 0.96f, 0.96f).translate(wp.x, wp.y, wp.z))
            }
            return car.snapToGround().generateBoxUVs(1.2f)
        }

        /** Detailed racing wheel rotated upright along X axle. */
        fun createRacingWheel(): ProceduralMesh3D {
            val tire = createCylinder("RacingWheel", 0.37f, 0.37f, 0.28f, 14)
            // Rotate 90 deg around Z so cylinder axis lies along X (axle)
            for (i in tire.vertices.indices) {
                val v = tire.vertices[i]
                tire.vertices[i] = Vec3(-v.y, v.x, v.z)
            }
            return tire.generateBoxUVs()
        }

        /** Start/Finish overhead racing gantry arch. */
        fun createStartGantry(): ProceduralMesh3D {
            val g = ProceduralMesh3D("RaceStartGantry", mutableListOf(), mutableListOf(), mutableListOf())
            g.merge(createBox("pillarL", 0.9f, 6.2f, 0.9f, -7.2f, 3.1f, 0f))
            g.merge(createBox("pillarR", 0.9f, 6.2f, 0.9f, 7.2f, 3.1f, 0f))
            g.merge(createBox("crossBeam", 15.8f, 1.65f, 1.15f, 0f, 5.75f, 0f))
            g.merge(createBox("lightPod", 6.5f, 0.45f, 0.35f, 0f, 4.78f, -0.58f))
            return g.snapToGround().generateBoxUVs(2f)
        }

        /** Stunt jump ramp for 3D racing & platformer tracks. */
        fun createJumpRamp(): ProceduralMesh3D {
            val verts = mutableListOf(
                Vec3(-2.4f, 0f, -3.0f), Vec3(2.4f, 0f, -3.0f),
                Vec3(2.4f, 0f, 3.0f), Vec3(-2.4f, 0f, 3.0f),
                Vec3(-2.4f, 1.6f, -3.0f), Vec3(2.4f, 1.6f, -3.0f),
            )
            val faces = mutableListOf(
                MeshFace(intArrayOf(0, 1, 2, 3)), // bottom
                MeshFace(intArrayOf(3, 2, 5, 4)), // sloped ramp surface
                MeshFace(intArrayOf(0, 4, 5, 1)), // back vertical wall
                MeshFace(intArrayOf(0, 3, 4)),    // left triangle
                MeshFace(intArrayOf(1, 5, 2)),    // right triangle
            )
            return ProceduralMesh3D("JumpRamp", verts, mutableListOf(), faces).generateBoxUVs(2f)
        }

        /** Traffic cone / track pylon. */
        fun createTrackCone(): ProceduralMesh3D {
            val base = createBox("base", 0.68f, 0.10f, 0.68f, 0f, 0.05f, 0f)
            val cone = createCylinder("cone", 0.24f, 0.05f, 0.85f, 10).translate(0f, 0.50f, 0f)
            return base.merge(cone).snapToGround().generateBoxUVs()
        }

        /** Multi-tier skyscraper building with setback crown & roof spire. */
        fun createCityBuilding(): ProceduralMesh3D {
            val b = ProceduralMesh3D("CityTower", mutableListOf(), mutableListOf(), mutableListOf())
            b.merge(createBox("base", 5.4f, 9.0f, 5.4f, 0f, 4.5f, 0f))
            b.merge(createBox("mid", 4.4f, 5.5f, 4.4f, 0f, 11.75f, 0f))
            b.merge(createBox("crown", 3.2f, 2.2f, 3.2f, 0f, 15.6f, 0f))
            b.merge(createBox("spire", 0.35f, 3.2f, 0.35f, 0f, 18.3f, 0f))
            return b.snapToGround().generateBoxUVs(3f)
        }

        /** Low-poly stylized evergreen pine tree (trunk + 3 layered foliage tiers). */
        fun createPineTree(): ProceduralMesh3D {
            val t = ProceduralMesh3D("PineTree", mutableListOf(), mutableListOf(), mutableListOf())
            t.merge(createCylinder("trunk", 0.30f, 0.22f, 1.7f, 8).translate(0f, 0.85f, 0f))
            t.merge(createCylinder("tier1", 1.85f, 0.20f, 2.2f, 9).translate(0f, 2.4f, 0f))
            t.merge(createCylinder("tier2", 1.45f, 0.15f, 2.0f, 9).translate(0f, 3.8f, 0f))
            t.merge(createCylinder("tier3", 1.00f, 0.05f, 1.8f, 9).translate(0f, 5.0f, 0f))
            return t.snapToGround().generateBoxUVs(2f)
        }
    }
}
