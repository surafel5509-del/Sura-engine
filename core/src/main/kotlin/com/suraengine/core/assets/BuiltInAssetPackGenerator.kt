package com.suraengine.core.assets

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class AssetPackGroup(val label: String) {
    CHARACTERS("Characters"),
    TERRAIN("Terrain & Tiles"),
    PROPS("Props & Items"),
    ENVIRONMENTS("Environments"),
    VFX("VFX & Particles"),
    MATERIALS_3D("3D Materials"),
    MODELS_3D("3D Models"),
    AUDIO("Audio SFX"),
}

data class BuiltInAssetEntry(
    val id: String,
    val title: String,
    val group: AssetPackGroup,
    val relativePath: String,
    val description: String,
    val defaultWidthWorld: Float = 1f,
    val defaultHeightWorld: Float = 1f,
    val pixelArt: Boolean = true,
    val tiledX: Boolean = false,
    val sheetCols: Int = 1,
    val sheetRows: Int = 1,
    val inStarterPack: Boolean = false,
)

/**
 * Built-in procedural studio asset library for SURA ENGINE.
 * Generates crisp real PNG textures/sprite sheets, Wavefront OBJ 3D meshes,
 * and synthesized 16-bit PCM WAV game sound effects directly into projects with zero external bloat.
 */
object BuiltInAssetPackGenerator {

    val catalog: List<BuiltInAssetEntry> = listOf(
        // Characters & Sprites
        BuiltInAssetEntry("hero", "Hero Adventurer", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/hero.png", "Pixel-art hero with flowing red cape & tunic", 1.15f, 1.35f, true, false, 1, 1, true),
        BuiltInAssetEntry("hero_sheet", "Hero 4-Frame Sheet", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/hero_sheet.png", "4-frame animated hero sheet (Idle/Run/Jump)", 1.15f, 1.35f, true, false, 4, 1, true),
        BuiltInAssetEntry("slime_enemy", "Emerald Slime", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/slime_enemy.png", "Bouncy pixel-art slime enemy", 1.0f, 0.85f, true, false, 1, 1, true),
        BuiltInAssetEntry("knight_guard", "Silver Knight", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/knight_guard.png", "Armored medieval knight companion/boss", 1.2f, 1.4f, true),
        BuiltInAssetEntry("bat_enemy", "Cavern Bat", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/bat_enemy.png", "Flying dark-purple cave bat", 1.1f, 0.8f, true),
        BuiltInAssetEntry("spaceship", "Starfighter", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/spaceship.png", "Top-down sci-fi player starfighter", 1.2f, 1.3f, true),
        BuiltInAssetEntry("racer_car", "Turbo Racer", AssetPackGroup.CHARACTERS, "Assets/Textures/Characters/racer_car.png", "Top-down crimson racing car", 0.9f, 1.5f, true),

        // Terrain & Tiles
        BuiltInAssetEntry("terrain", "Grass Terrain Block", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/terrain.png", "Lush grass-topped rich dirt tile (seamless horizontal)", 2.0f, 2.0f, true, true, 1, 1, true),
        BuiltInAssetEntry("platform_float", "Floating Grass Island", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/platform_float.png", "Rounded floating grass & earth platform", 3.4f, 1.05f, true, false, 1, 1, true),
        BuiltInAssetEntry("stone_brick", "Dungeon Stone Brick", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/stone_brick.png", "Carved castle stone brick block", 1.5f, 1.5f, true, true, 1, 1, true),
        BuiltInAssetEntry("sand_block", "Desert Sandstone", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/sand_block.png", "Layered warm sandstone terrain tile", 1.5f, 1.5f, true, true),
        BuiltInAssetEntry("ice_block", "Frost Ice Block", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/ice_block.png", "Crystalline blue glacier ice tile", 1.5f, 1.5f, true, true),
        BuiltInAssetEntry("lava_tile", "Molten Lava Tile", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/lava_tile.png", "Glowing volcanic magma hazard tile", 1.5f, 1.5f, true, true),
        BuiltInAssetEntry("wood_planks", "Timber Bridge Planks", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/wood_planks.png", "Warm timber platform planks", 2.0f, 0.7f, true, true),
        BuiltInAssetEntry("tileset_platformer", "Platformer Tileset 4x4", AssetPackGroup.TERRAIN, "Assets/Textures/Terrain/tileset_platformer.png", "16-tile multi-biome TileMap atlas", 4.0f, 4.0f, true, false, 4, 4, true),

        // Props & Collectibles
        BuiltInAssetEntry("coin", "Gold Coin", AssetPackGroup.PROPS, "Assets/Textures/Props/coin.png", "Gleaming golden collectible coin", 0.68f, 0.68f, true, false, 1, 1, true),
        BuiltInAssetEntry("coin_sheet", "Spinning Coin Sheet", AssetPackGroup.PROPS, "Assets/Textures/Props/coin_sheet.png", "4-frame spinning gold coin sprite sheet", 0.68f, 0.68f, true, false, 4, 1, true),
        BuiltInAssetEntry("crate", "Wooden Crate", AssetPackGroup.PROPS, "Assets/Textures/Props/crate.png", "X-braced pushable wooden physics crate", 1.15f, 1.15f, true, false, 1, 1, true),
        BuiltInAssetEntry("barrel", "Iron Barrel", AssetPackGroup.PROPS, "Assets/Textures/Props/barrel.png", "Iron-banded wooden tavern barrel", 1.0f, 1.2f, true),
        BuiltInAssetEntry("chest", "Treasure Chest", AssetPackGroup.PROPS, "Assets/Textures/Props/chest.png", "Gold-trimmed dungeon treasure chest", 1.25f, 0.95f, true, false, 1, 1, true),
        BuiltInAssetEntry("gem_cyan", "Crystal Gem", AssetPackGroup.PROPS, "Assets/Textures/Props/gem_cyan.png", "Faceted cyan crystal collectible", 0.7f, 0.75f, true, false, 1, 1, true),
        BuiltInAssetEntry("heart", "Health Heart", AssetPackGroup.PROPS, "Assets/Textures/Props/heart.png", "Ruby health pickup heart", 0.65f, 0.65f, true),
        BuiltInAssetEntry("key_gold", "Golden Key", AssetPackGroup.PROPS, "Assets/Textures/Props/key_gold.png", "Ornate golden door key", 0.75f, 0.55f, true),
        BuiltInAssetEntry("potion_red", "Health Potion", AssetPackGroup.PROPS, "Assets/Textures/Props/potion_red.png", "Glowing crimson elixir flask", 0.65f, 0.8f, true),
        BuiltInAssetEntry("spikes", "Hazard Spikes", AssetPackGroup.PROPS, "Assets/Textures/Props/spikes.png", "Metallic floor trap spikes", 1.4f, 0.55f, true),
        BuiltInAssetEntry("portal", "Magic Portal", AssetPackGroup.PROPS, "Assets/Textures/Props/portal.png", "Swirling cyan level exit gate", 1.4f, 2.0f, true),

        // Environments & Parallax Backgrounds
        BuiltInAssetEntry("tree_oak", "Oak Tree", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/tree_oak.png", "Lush multi-shaded pixel-art oak tree", 3.1f, 3.6f, true, false, 1, 1, true),
        BuiltInAssetEntry("pine_tree", "Alpine Pine", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/pine_tree.png", "Evergreen mountain pine tree", 2.2f, 3.3f, true),
        BuiltInAssetEntry("bush", "Foliage Bush", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/bush.png", "Bright green ground bush", 1.6f, 1.0f, true, false, 1, 1, true),
        BuiltInAssetEntry("cloud", "Fluffy Cloud", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/cloud.png", "Layered bright pixel-art sky cloud", 2.6f, 1.1f, true, false, 1, 1, true),
        BuiltInAssetEntry("bg_sky_mountains", "Alpine Sky Mountains", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/bg_sky_mountains.png", "Vibrant blue sky, misty mountain peaks & green hills", 18f, 10f, false, false, 1, 1, true),
        BuiltInAssetEntry("bg_sunset_valley", "Golden Sunset Valley", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/bg_sunset_valley.png", "Warm sunset gradient over purple mountain ridges", 18f, 10f, false),
        BuiltInAssetEntry("bg_night_stars", "Starlit Night Sky", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/bg_night_stars.png", "Deep indigo starfield with crescent moon & hills", 18f, 10f, false),
        BuiltInAssetEntry("bg_cyber_grid", "Synthwave Cyber Grid", AssetPackGroup.ENVIRONMENTS, "Assets/Textures/Environment/bg_cyber_grid.png", "Neon horizon grid for arcade & sci-fi games", 18f, 10f, false),

        // VFX & Particles
        BuiltInAssetEntry("particle_glow", "Soft Glow Orb", AssetPackGroup.VFX, "Assets/Textures/VFX/particle_glow.png", "Radial luminous glow particle sprite", 0.5f, 0.5f, false, false, 1, 1, true),
        BuiltInAssetEntry("particle_star", "Sparkle Star", AssetPackGroup.VFX, "Assets/Textures/VFX/particle_star.png", "Crisp 4-point golden sparkle sprite", 0.5f, 0.5f, true, false, 1, 1, true),
        BuiltInAssetEntry("particle_smoke", "Smoke Puff", AssetPackGroup.VFX, "Assets/Textures/VFX/particle_smoke.png", "Soft dust/explosion puff particle", 0.6f, 0.6f, false),

        // 3D Material Textures
        BuiltInAssetEntry("mat_checker", "UV Grid Checker", AssetPackGroup.MATERIALS_3D, "Assets/Textures/Materials3D/mat_checker.png", "Precision prototype grid material for 3D levels", 2f, 2f, false, true, 1, 1, true),
        BuiltInAssetEntry("mat_metal_grid", "Brushed Metal Panel", AssetPackGroup.MATERIALS_3D, "Assets/Textures/Materials3D/mat_metal_grid.png", "Industrial bolted steel plate texture for 3D meshes", 2f, 2f, false, true, 1, 1, true),
        BuiltInAssetEntry("mat_brick_3d", "Architectural Brick", AssetPackGroup.MATERIALS_3D, "Assets/Textures/Materials3D/mat_brick_3d.png", "Seamless 3D stone & brick wall texture", 2f, 2f, false, true),

        // 3D Models (.obj)
        BuiltInAssetEntry("cube_beveled", "Beveled Block 3D", AssetPackGroup.MODELS_3D, "Assets/Models/cube_beveled.obj", "Clean UV-mapped 3D block mesh", 1f, 1f, false, false, 1, 1, true),
        BuiltInAssetEntry("pyramid", "Pyramid 3D", AssetPackGroup.MODELS_3D, "Assets/Models/pyramid.obj", "Four-sided UV-mapped 3D pyramid", 1.2f, 1.2f, false),
        BuiltInAssetEntry("pillar", "Temple Pillar 3D", AssetPackGroup.MODELS_3D, "Assets/Models/pillar.obj", "Octagonal 3D architectural column with cap", 1f, 2.5f, false, false, 1, 1, true),
        BuiltInAssetEntry("lowpoly_tree", "Low-Poly Pine 3D", AssetPackGroup.MODELS_3D, "Assets/Models/lowpoly_tree.obj", "Stylized low-poly 3D evergreen tree", 1.5f, 2.5f, false),
        BuiltInAssetEntry("starfighter_3d", "Starfighter 3D", AssetPackGroup.MODELS_3D, "Assets/Models/starfighter_3d.obj", "Low-poly 3D sci-fi spacecraft hull", 1.8f, 1f, false),

        // Synthesized WAV Game Audio SFX
        BuiltInAssetEntry("sfx_jump", "Jump SFX", AssetPackGroup.AUDIO, "Assets/Audio/jump.wav", "Crisp upward pitch-sweep platformer jump", 1f, 1f, false, false, 1, 1, true),
        BuiltInAssetEntry("sfx_coin", "Coin Pickup SFX", AssetPackGroup.AUDIO, "Assets/Audio/coin.wav", "Bright harmonic double-chime pickup sound", 1f, 1f, false, false, 1, 1, true),
        BuiltInAssetEntry("sfx_hit", "Impact Hit SFX", AssetPackGroup.AUDIO, "Assets/Audio/hit.wav", "Punchy retro impact thud sound", 1f, 1f, false, false, 1, 1, true),
        BuiltInAssetEntry("sfx_laser", "Laser Zap SFX", AssetPackGroup.AUDIO, "Assets/Audio/laser.wav", "Sci-fi descending frequency laser blast", 1f, 1f, false),
        BuiltInAssetEntry("sfx_powerup", "Power-Up Fanfare", AssetPackGroup.AUDIO, "Assets/Audio/powerup.wav", "Ascending major-triad power-up chime", 1f, 1f, false),
        BuiltInAssetEntry("sfx_explosion", "Explosion Boom", AssetPackGroup.AUDIO, "Assets/Audio/explosion.wav", "Low-passed noise explosion effect", 1f, 1f, false),
    )

    fun installStarterPack(projectRoot: Path): Int {
        var count = 0
        for (entry in catalog) {
            if (entry.inStarterPack) {
                if (installAsset(projectRoot, entry.id) != null) count++
            }
        }
        return count
    }

    fun installAllAssets(projectRoot: Path): Int {
        var count = 0
        for (entry in catalog) {
            if (installAsset(projectRoot, entry.id) != null) count++
        }
        return count
    }

    fun installAsset(projectRoot: Path, entryId: String, overwrite: Boolean = false): Path? {
        val entry = catalog.firstOrNull { it.id == entryId } ?: return null
        val target = projectRoot.resolve(entry.relativePath)
        if (!overwrite && Files.exists(target)) return target
        Files.createDirectories(target.parent)
        val bytes = generateBytes(entry.id) ?: return null
        Files.write(target, bytes)
        return target
    }

    fun generateBytes(entryId: String): ByteArray? = when (entryId) {
        // Characters
        "hero" -> drawHero(0).toPngBytes()
        "hero_sheet" -> drawHeroSheet().toPngBytes()
        "slime_enemy" -> drawSlime().toPngBytes()
        "knight_guard" -> drawKnight().toPngBytes()
        "bat_enemy" -> drawBat().toPngBytes()
        "spaceship" -> drawSpaceship().toPngBytes()
        "racer_car" -> drawRacerCar().toPngBytes()

        // Terrain
        "terrain" -> drawTerrainGrass().toPngBytes()
        "platform_float" -> drawFloatingPlatform().toPngBytes()
        "stone_brick" -> drawStoneBrick().toPngBytes()
        "sand_block" -> drawSandBlock().toPngBytes()
        "ice_block" -> drawIceBlock().toPngBytes()
        "lava_tile" -> drawLavaTile().toPngBytes()
        "wood_planks" -> drawWoodPlanks().toPngBytes()
        "tileset_platformer" -> drawPlatformerTileset().toPngBytes()

        // Props
        "coin" -> drawCoin(0).toPngBytes()
        "coin_sheet" -> drawCoinSheet().toPngBytes()
        "crate" -> drawCrate().toPngBytes()
        "barrel" -> drawBarrel().toPngBytes()
        "chest" -> drawChest().toPngBytes()
        "gem_cyan" -> drawGem().toPngBytes()
        "heart" -> drawHeart().toPngBytes()
        "key_gold" -> drawKey().toPngBytes()
        "potion_red" -> drawPotion().toPngBytes()
        "spikes" -> drawSpikes().toPngBytes()
        "portal" -> drawPortal().toPngBytes()

        // Environments
        "tree_oak" -> drawOakTree().toPngBytes()
        "pine_tree" -> drawPineTree().toPngBytes()
        "bush" -> drawBush().toPngBytes()
        "cloud" -> drawCloud().toPngBytes()
        "bg_sky_mountains" -> drawSkyMountainsBg().toPngBytes()
        "bg_sunset_valley" -> drawSunsetValleyBg().toPngBytes()
        "bg_night_stars" -> drawNightStarsBg().toPngBytes()
        "bg_cyber_grid" -> drawCyberGridBg().toPngBytes()

        // VFX
        "particle_glow" -> drawParticleGlow().toPngBytes()
        "particle_star" -> drawParticleStar().toPngBytes()
        "particle_smoke" -> drawParticleSmoke().toPngBytes()

        // 3D Material Textures
        "mat_checker" -> drawChecker3D().toPngBytes()
        "mat_metal_grid" -> drawMetalPanel3D().toPngBytes()
        "mat_brick_3d" -> drawBrick3D().toPngBytes()

        // 3D Models (.obj)
        "cube_beveled" -> buildCubeObj(1f, 1f, 1f).toByteArray(StandardCharsets.UTF_8)
        "pyramid" -> buildPyramidObj().toByteArray(StandardCharsets.UTF_8)
        "pillar" -> buildPillarObj().toByteArray(StandardCharsets.UTF_8)
        "lowpoly_tree" -> buildLowPolyTreeObj().toByteArray(StandardCharsets.UTF_8)
        "starfighter_3d" -> buildStarfighterObj().toByteArray(StandardCharsets.UTF_8)

        // WAV SFX
        "sfx_jump" -> synthJumpWav()
        "sfx_coin" -> synthCoinWav()
        "sfx_hit" -> synthHitWav()
        "sfx_laser" -> synthLaserWav()
        "sfx_powerup" -> synthPowerupWav()
        "sfx_explosion" -> synthExplosionWav()
        else -> null
    }

    // =========================================================================
    // Pure Kotlin RGBA Pixel Canvas + Standard PNG Encoder
    // =========================================================================

    private class PixelCanvas(val width: Int, val height: Int) {
        val pixels = IntArray(width * height) // 0xAARRGGBB

        fun set(x: Int, y: Int, argb: Int) {
            if (x in 0 until width && y in 0 until height) {
                pixels[y * width + x] = argb
            }
        }

        fun blend(x: Int, y: Int, argb: Int) {
            if (x !in 0 until width || y !in 0 until height) return
            val sa = (argb ushr 24) and 0xFF
            if (sa == 0) return
            if (sa == 255) {
                pixels[y * width + x] = argb
                return
            }
            val dst = pixels[y * width + x]
            val da = (dst ushr 24) and 0xFF
            val inv = 255 - sa
            val outA = sa + (da * inv) / 255
            if (outA == 0) return
            val sr = (argb ushr 16) and 0xFF
            val sg = (argb ushr 8) and 0xFF
            val sb = argb and 0xFF
            val dr = (dst ushr 16) and 0xFF
            val dg = (dst ushr 8) and 0xFF
            val db = dst and 0xFF
            val r = (sr * sa + dr * da * inv / 255) / outA
            val g = (sg * sa + dg * da * inv / 255) / outA
            val b = (sb * sa + db * da * inv / 255) / outA
            pixels[y * width + x] = (outA shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
        }

        fun rect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
            for (py in y until y + h) {
                for (px in x until x + w) blend(px, py, argb)
            }
        }

        fun outlineRect(x: Int, y: Int, w: Int, h: Int, argb: Int) {
            for (px in x until x + w) {
                blend(px, y, argb)
                blend(px, y + h - 1, argb)
            }
            for (py in y until y + h) {
                blend(x, py, argb)
                blend(x + w - 1, py, argb)
            }
        }

        fun circle(cx: Float, cy: Float, r: Float, argb: Int) {
            val r2 = r * r
            val minX = (cx - r - 1).toInt()
            val maxX = (cx + r + 1).toInt()
            val minY = (cy - r - 1).toInt()
            val maxY = (cy + r + 1).toInt()
            for (py in minY..maxY) {
                for (px in minX..maxX) {
                    val dx = px + 0.5f - cx
                    val dy = py + 0.5f - cy
                    if (dx * dx + dy * dy <= r2) blend(px, py, argb)
                }
            }
        }

        fun ellipse(cx: Float, cy: Float, rx: Float, ry: Float, argb: Int) {
            val minX = (cx - rx - 1).toInt()
            val maxX = (cx + rx + 1).toInt()
            val minY = (cy - ry - 1).toInt()
            val maxY = (cy + ry + 1).toInt()
            for (py in minY..maxY) {
                for (px in minX..maxX) {
                    val nx = (px + 0.5f - cx) / rx
                    val ny = (py + 0.5f - cy) / ry
                    if (nx * nx + ny * ny <= 1f) blend(px, py, argb)
                }
            }
        }

        fun line(x0: Int, y0: Int, x1: Int, y1: Int, thickness: Int, argb: Int) {
            val steps = max(abs(x1 - x0), abs(y1 - y0)).coerceAtLeast(1)
            val r = thickness / 2
            for (i in 0..steps) {
                val t = i.toFloat() / steps
                val px = (x0 + (x1 - x0) * t).toInt()
                val py = (y0 + (y1 - y0) * t).toInt()
                rect(px - r, py - r, thickness, thickness, argb)
            }
        }

        fun blit(src: PixelCanvas, dstX: Int, dstY: Int) {
            for (sy in 0 until src.height) {
                for (sx in 0 until src.width) {
                    val c = src.pixels[sy * src.width + sx]
                    if ((c ushr 24) and 0xFF > 0) blend(dstX + sx, dstY + sy, c)
                }
            }
        }

        fun addDarkOutline(outlineColor: Int = 0xFF1A1418.toInt()) {
            val copy = pixels.copyOf()
            val dirs = intArrayOf(-1, 0, 1, 0, 0, -1, 0, 1)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    val a = (copy[y * width + x] ushr 24) and 0xFF
                    if (a > 0) continue
                    var touches = false
                    for (d in 0 until 4) {
                        val nx = x + dirs[d * 2]
                        val ny = y + dirs[d * 2 + 1]
                        if (nx in 0 until width && ny in 0 until height) {
                            if (((copy[ny * width + nx] ushr 24) and 0xFF) > 128) {
                                touches = true
                                break
                            }
                        }
                    }
                    if (touches) pixels[y * width + x] = outlineColor
                }
            }
        }

        fun toPngBytes(): ByteArray {
            val raw = ByteArrayOutputStream(height * (width * 4 + 1))
            for (y in 0 until height) {
                raw.write(0) // filter type 0 (None)
                val rowOff = y * width
                for (x in 0 until width) {
                    val c = pixels[rowOff + x]
                    raw.write((c ushr 16) and 0xFF) // R
                    raw.write((c ushr 8) and 0xFF)  // G
                    raw.write(c and 0xFF)           // B
                    raw.write((c ushr 24) and 0xFF) // A
                }
            }
            val rawBytes = raw.toByteArray()
            val deflater = Deflater(Deflater.DEFAULT_COMPRESSION)
            deflater.setInput(rawBytes)
            deflater.finish()
            val compressed = ByteArrayOutputStream()
            val buf = ByteArray(4096)
            while (!deflater.finished()) {
                val n = deflater.deflate(buf)
                if (n > 0) compressed.write(buf, 0, n)
            }
            deflater.end()

            val out = ByteArrayOutputStream()
            val dos = DataOutputStream(out)
            dos.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))

            val ihdr = ByteArrayOutputStream()
            DataOutputStream(ihdr).apply {
                writeInt(width)
                writeInt(height)
                writeByte(8) // bit depth
                writeByte(6) // color type RGBA
                writeByte(0)
                writeByte(0)
                writeByte(0)
            }
            writeChunk(dos, "IHDR", ihdr.toByteArray())
            writeChunk(dos, "IDAT", compressed.toByteArray())
            writeChunk(dos, "IEND", ByteArray(0))
            dos.flush()
            return out.toByteArray()
        }

        private fun writeChunk(dos: DataOutputStream, type: String, data: ByteArray) {
            val typeBytes = type.toByteArray(StandardCharsets.US_ASCII)
            dos.writeInt(data.size)
            dos.write(typeBytes)
            dos.write(data)
            val crc = CRC32()
            crc.update(typeBytes)
            crc.update(data)
            dos.writeInt(crc.value.toInt())
        }
    }

    private fun rgb(r: Int, g: Int, b: Int, a: Int = 255): Int =
        (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        val a1 = (c1 ushr 24) and 0xFF; val a2 = (c2 ushr 24) and 0xFF
        val r1 = (c1 ushr 16) and 0xFF; val r2 = (c2 ushr 16) and 0xFF
        val g1 = (c1 ushr 8) and 0xFF; val g2 = (c2 ushr 8) and 0xFF
        val b1 = c1 and 0xFF; val b2 = c2 and 0xFF
        return rgb(
            (r1 + (r2 - r1) * k).toInt(),
            (g1 + (g2 - g1) * k).toInt(),
            (b1 + (b2 - b1) * k).toInt(),
            (a1 + (a2 - a1) * k).toInt(),
        )
    }

    private fun hash2(x: Int, y: Int, seed: Int = 0): Float {
        var h = x * 374761393 + y * 668265263 + seed * 1442695041
        h = (h xor (h ushr 13)) * 1274126177
        return ((h xor (h ushr 16)) and 0x7FFFFFFF) / 2147483647f
    }

    // =========================================================================
    // Character & Sprite Art Generators
    // =========================================================================

    private fun drawHero(frame: Int): PixelCanvas {
        val c = PixelCanvas(32, 32)
        val bobY = if (frame == 1 || frame == 2) -1 else if (frame == 3) -2 else 0
        val legOffset = when (frame) {
            1 -> 2
            2 -> -2
            3 -> 1
            else -> 0
        }
        val capeSway = when (frame) {
            1 -> -2
            2 -> 0
            3 -> -3
            else -> -1
        }

        // Flowing Crimson Cape behind hero
        val capeRed = 0xFFD92B2B.toInt()
        val capeDark = 0xFF9E1A1F.toInt()
        val capeHi = 0xFFF25244.toInt()
        for (i in 0..9) {
            val cx = 10 - i + capeSway / 2
            val cy = 15 + i + bobY
            val w = 5 + i / 2
            c.rect(cx.coerceAtLeast(1), cy, w, 2, if (i % 3 == 0) capeDark else capeRed)
        }
        c.rect(6, 16 + bobY, 5, 2, capeHi)

        // Boots & Legs
        val pants = 0xFF2F3E6E.toInt()
        val boot = 0xFF5A3722.toInt()
        val bootHi = 0xFF7D4E32.toInt()
        // Back leg
        c.rect(13 - legOffset, 23 + bobY, 3, 5, pants)
        c.rect(12 - legOffset, 27 + bobY, 4, 3, boot)
        // Front leg
        c.rect(17 + legOffset, 23 + bobY, 3, 5, pants)
        c.rect(17 + legOffset, 27 + bobY, 4, 3, boot)
        c.rect(18 + legOffset, 27 + bobY, 2, 1, bootHi)

        // Armored Tunic & Golden Belt
        c.rect(12, 15 + bobY, 9, 8, 0xFF3A5C99.toInt())
        c.rect(13, 16 + bobY, 7, 5, 0xFF4D77BD.toInt())
        c.rect(12, 21 + bobY, 9, 2, 0xFF5C3A21.toInt()) // leather belt
        c.rect(15, 21 + bobY, 3, 2, 0xFFF2C94C.toInt()) // gold buckle
        // Red collar clasp
        c.rect(12, 15 + bobY, 9, 2, capeRed)
        c.rect(15, 15 + bobY, 3, 2, 0xFFF7D154.toInt())

        // Arms & Gloves
        c.rect(20, 16 + bobY, 3, 6, 0xFF3A5C99.toInt())
        c.rect(20, 21 + bobY, 3, 2, 0xFF6B3E26.toInt())
        c.rect(10, 16 + bobY, 3, 5, 0xFF3A5C99.toInt())

        // Head & Skin
        val skin = 0xFFF5C6A5.toInt()
        val skinShade = 0xFFD9A07E.toInt()
        c.rect(12, 7 + bobY, 9, 8, skin)
        c.rect(12, 13 + bobY, 9, 2, skinShade)
        // Expressive eyes
        c.rect(15, 10 + bobY, 2, 2, 0xFF1F2430.toInt())
        c.rect(19, 10 + bobY, 2, 2, 0xFF1F2430.toInt())
        c.set(15, 10 + bobY, 0xFFFFFFFF.toInt())
        c.set(19, 10 + bobY, 0xFFFFFFFF.toInt())

        // Spiky Adventurer Brown Hair
        val hair = 0xFF5E341D.toInt()
        val hairDark = 0xFF3D2012.toInt()
        val hairHi = 0xFF874E2E.toInt()
        c.rect(11, 5 + bobY, 11, 4, hair)
        c.rect(10, 7 + bobY, 3, 5, hairDark)
        c.rect(13, 3 + bobY, 3, 3, hair)
        c.rect(17, 3 + bobY, 3, 3, hair)
        c.rect(20, 5 + bobY, 3, 3, hair)
        c.rect(14, 5 + bobY, 5, 1, hairHi)

        c.addDarkOutline(0xFF1B141A.toInt())
        return c
    }

    private fun drawHeroSheet(): PixelCanvas {
        val sheet = PixelCanvas(128, 32)
        for (f in 0 until 4) {
            sheet.blit(drawHero(f), f * 32, 0)
        }
        return sheet
    }

    private fun drawSlime(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.ellipse(16f, 20f, 12f, 8.5f, 0xFF28965A.toInt())
        c.ellipse(16f, 18.5f, 10.5f, 7f, 0xFF3CC46E.toInt())
        c.ellipse(13f, 15f, 4.5f, 2.5f, 0xFF8FF0A4.toInt())
        // Eyes
        c.rect(11, 18, 3, 4, 0xFF14211A.toInt())
        c.rect(19, 18, 3, 4, 0xFF14211A.toInt())
        c.set(12, 19, 0xFFFFFFFF.toInt())
        c.set(20, 19, 0xFFFFFFFF.toInt())
        c.addDarkOutline(0xFF123020.toInt())
        return c
    }

    private fun drawKnight(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.rect(10, 5, 12, 10, 0xFF9AA7B8.toInt())
        c.rect(12, 3, 8, 3, 0xFFD93838.toInt()) // plume
        c.rect(12, 9, 9, 2, 0xFF1E242E.toInt()) // visor
        c.rect(10, 15, 12, 10, 0xFF7B8899.toInt())
        c.rect(12, 16, 8, 7, 0xFFBCC7D6.toInt())
        c.rect(11, 25, 4, 5, 0xFF566070.toInt())
        c.rect(17, 25, 4, 5, 0xFF566070.toInt())
        // Sword
        c.rect(23, 10, 2, 12, 0xFFE3ECF5.toInt())
        c.rect(21, 21, 6, 2, 0xFFE5B84B.toInt())
        c.addDarkOutline()
        return c
    }

    private fun drawBat(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.ellipse(16f, 16f, 5.5f, 5f, 0xFF5A3B7A.toInt())
        c.ellipse(7f, 15f, 6f, 4f, 0xFF422861.toInt())
        c.ellipse(25f, 15f, 6f, 4f, 0xFF422861.toInt())
        c.rect(13, 9, 2, 4, 0xFF5A3B7A.toInt())
        c.rect(17, 9, 2, 4, 0xFF5A3B7A.toInt())
        c.rect(13, 15, 2, 2, 0xFFFF5A5A.toInt())
        c.rect(17, 15, 2, 2, 0xFFFF5A5A.toInt())
        c.addDarkOutline()
        return c
    }

    private fun drawSpaceship(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        for (y in 4..26) {
            val w = ((y - 4) * 0.48f).toInt().coerceIn(1, 11)
            c.rect(16 - w, y, w * 2, 1, if (y < 14) 0xFFD9E4F0.toInt() else 0xFF7E95B3.toInt())
        }
        c.rect(13, 11, 6, 7, 0xFF3CC4FF.toInt()) // cockpit
        c.rect(14, 12, 3, 3, 0xFFAEEBFF.toInt())
        c.rect(5, 22, 4, 5, 0xFFD94A38.toInt())
        c.rect(23, 22, 4, 5, 0xFFD94A38.toInt())
        c.rect(13, 26, 6, 3, 0xFFFF9F2E.toInt()) // thruster
        c.addDarkOutline()
        return c
    }

    private fun drawRacerCar(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.rect(9, 4, 14, 24, 0xFFD93636.toInt())
        c.rect(11, 6, 10, 20, 0xFFF04A4A.toInt())
        c.rect(14, 4, 4, 24, 0xFFF2F5F8.toInt()) // racing stripe
        c.rect(11, 11, 10, 7, 0xFF283A52.toInt()) // windshield
        c.rect(7, 7, 2, 6, 0xFF1F2229.toInt())
        c.rect(23, 7, 2, 6, 0xFF1F2229.toInt())
        c.rect(7, 20, 2, 6, 0xFF1F2229.toInt())
        c.rect(23, 20, 2, 6, 0xFF1F2229.toInt())
        c.addDarkOutline()
        return c
    }

    // =========================================================================
    // Terrain & Platform Generators
    // =========================================================================

    private fun drawTerrainGrass(): PixelCanvas {
        val c = PixelCanvas(64, 64)
        val dirtBase = 0xFF6B3E26.toInt()
        val dirtMid = 0xFF824D2E.toInt()
        val dirtDark = 0xFF4F2B19.toInt()
        val dirtLight = 0xFF9C623B.toInt()

        // Rich pebbled dirt body
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                val gx = x / 4
                val gy = y / 4
                val n = hash2(gx, gy, 7)
                val col = when {
                    n < 0.22f -> dirtDark
                    n < 0.55f -> dirtBase
                    n < 0.85f -> dirtMid
                    else -> dirtLight
                }
                c.set(x, y, col)
            }
        }
        // Rounded soil pebbles for pixel-art texture depth
        val pebbles = listOf(
            Triple(10, 28, 4), Triple(26, 36, 5), Triple(46, 30, 4),
            Triple(16, 48, 5), Triple(38, 50, 4), Triple(54, 46, 4),
            Triple(8, 56, 3), Triple(30, 24, 3), Triple(52, 22, 3),
        )
        for ((px, py, pr) in pebbles) {
            c.circle(px.toFloat(), py.toFloat(), pr.toFloat(), dirtDark)
            c.circle(px - 0.5f, py - 0.5f, (pr - 1).toFloat(), dirtLight)
        }

        // Lush overhanging grass cap with scalloped underside
        val grassTop = 0xFF6CD938.toInt()
        val grassMid = 0xFF47B32C.toInt()
        val grassDark = 0xFF2E7D20.toInt()
        val grassHi = 0xFF9DF25C.toInt()
        for (x in 0 until 64) {
            val wave = (sin(x * 0.35) * 3.0 + cos(x * 0.8) * 1.5).toInt()
            val grassDepth = (14 + wave).coerceIn(10, 19)
            for (y in 0 until grassDepth) {
                val col = when {
                    y < 3 -> grassHi
                    y < 7 -> grassTop
                    y < grassDepth - 2 -> grassMid
                    else -> grassDark
                }
                c.set(x, y, col)
            }
            // Shadow directly beneath grass lip
            c.blend(x, grassDepth, 0x8824120A.toInt())
            c.blend(x, grassDepth + 1, 0x4424120A.toInt())
        }
        // Grass tufts along very top
        for (x in 2 until 62 step 7) {
            c.rect(x, 0, 2, 2, grassHi)
            c.rect(x + 2, 1, 2, 2, grassTop)
        }
        return c
    }

    private fun drawFloatingPlatform(): PixelCanvas {
        val c = PixelCanvas(96, 32)
        // Rounded earth island underside
        for (x in 4 until 92) {
            val edgeDist = min(x - 4, 91 - x).toFloat()
            val edgeCurve = min(1f, edgeDist / 12f)
            val bottom = (16 + edgeCurve * 12f + sin(x * 0.25) * 2.0).toInt().coerceAtMost(30)
            for (y in 10..bottom) {
                val n = hash2(x / 4, y / 4, 19)
                val col = when {
                    y >= bottom - 2 -> 0xFF452414.toInt()
                    n < 0.3f -> 0xFF5C341E.toInt()
                    n < 0.75f -> 0xFF7D492A.toInt()
                    else -> 0xFF965B37.toInt()
                }
                c.set(x, y, col)
            }
        }
        // Bright grass top layer
        for (x in 2 until 94) {
            val lip = (11 + sin(x * 0.3) * 2.5).toInt()
            val top = if (x < 6 || x > 89) 4 else 2
            for (y in top..lip) {
                val col = when {
                    y <= top + 2 -> 0xFF9DF25C.toInt()
                    y <= top + 5 -> 0xFF62CF36.toInt()
                    y < lip - 1 -> 0xFF3FA329.toInt()
                    else -> 0xFF2A6E1C.toInt()
                }
                c.set(x, y, col)
            }
        }
        // Cute grass blades sticking up
        for (bx in listOf(14, 34, 62, 78)) {
            c.rect(bx, 0, 2, 3, 0xFF8BE84F.toInt())
            c.rect(bx + 3, 1, 2, 2, 0xFF58C732.toInt())
        }
        c.addDarkOutline(0xFF1F2B17.toInt())
        return c
    }

    private fun drawStoneBrick(): PixelCanvas {
        val c = PixelCanvas(64, 64)
        c.rect(0, 0, 64, 64, 0xFF474E59.toInt())
        for (row in 0 until 4) {
            val y = row * 16
            val offset = if (row % 2 == 0) 0 else 16
            for (col in -1 until 3) {
                val x = col * 32 + offset
                val shade = if ((row + col) % 2 == 0) 0xFF6B7482.toInt() else 0xFF5F6875.toInt()
                c.rect(x + 2, y + 2, 28, 12, shade)
                c.rect(x + 2, y + 2, 28, 2, 0xFF8892A3.toInt())
                c.rect(x + 2, y + 12, 28, 2, 0xFF4D5561.toInt())
            }
        }
        return c
    }

    private fun drawSandBlock(): PixelCanvas {
        val c = PixelCanvas(64, 64)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                val n = hash2(x / 3, y / 3, 41)
                val base = if (y < 12) 0xFFF2D07E.toInt() else 0xFFD9B05B.toInt()
                c.set(x, y, if (n > 0.7f) 0xFFE6BE67.toInt() else if (n < 0.2f) 0xFFB88D42.toInt() else base)
            }
        }
        return c
    }

    private fun drawIceBlock(): PixelCanvas {
        val c = PixelCanvas(64, 64)
        for (y in 0 until 64) {
            val col = lerpColor(0xFFA8ECFF.toInt(), 0xFF4B9ED6.toInt(), y / 63f)
            c.rect(0, y, 64, 1, col)
        }
        c.line(8, 16, 26, 4, 4, 0xAAFFFFFF.toInt())
        c.line(24, 52, 54, 18, 5, 0x66FFFFFF.toInt())
        c.outlineRect(0, 0, 64, 64, 0xFF3A7CA8.toInt())
        return c
    }

    private fun drawLavaTile(): PixelCanvas {
        val c = PixelCanvas(64, 64)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                val v = sin(x * 0.22 + sin(y * 0.18)) * 0.5 + 0.5
                val col = when {
                    v > 0.78 -> 0xFFFFEE58.toInt()
                    v > 0.45 -> 0xFFFF7A1A.toInt()
                    else -> 0xFFC92A18.toInt()
                }
                c.set(x, y, col)
            }
        }
        return c
    }

    private fun drawWoodPlanks(): PixelCanvas {
        val c = PixelCanvas(64, 64)
        for (row in 0 until 4) {
            val y = row * 16
            c.rect(0, y, 64, 15, if (row % 2 == 0) 0xFF9C6639.toInt() else 0xFF8C582F.toInt())
            c.rect(0, y + 15, 64, 1, 0xFF4A2B14.toInt())
            c.rect(0, y + 1, 64, 2, 0xFFB57B48.toInt())
            c.rect(8, y + 6, 3, 3, 0xFF3E3A38.toInt())
            c.rect(52, y + 6, 3, 3, 0xFF3E3A38.toInt())
        }
        return c
    }

    private fun drawPlatformerTileset(): PixelCanvas {
        val sheet = PixelCanvas(256, 256)
        val tiles = listOf(
            drawTerrainGrass(), drawStoneBrick(), drawWoodPlanks(), drawSandBlock(),
            drawIceBlock(), drawLavaTile(), drawCrate().scaleTo64(), drawTerrainGrass(),
        )
        for (i in 0 until 16) {
            val tile = tiles[i % tiles.size]
            val col = i % 4
            val row = i / 4
            sheet.blit(tile, col * 64, row * 64)
        }
        return sheet
    }

    private fun PixelCanvas.scaleTo64(): PixelCanvas {
        val out = PixelCanvas(64, 64)
        for (y in 0 until 64) {
            for (x in 0 until 64) {
                val sx = (x * width) / 64
                val sy = (y * height) / 64
                out.set(x, y, pixels[sy * width + sx])
            }
        }
        return out
    }

    // =========================================================================
    // Props & Collectibles Generators
    // =========================================================================

    private fun drawCoin(frame: Int): PixelCanvas {
        val c = PixelCanvas(32, 32)
        val rx = when (frame % 4) {
            0 -> 10.5f
            1 -> 7.5f
            2 -> 3.5f
            else -> 7.5f
        }
        c.ellipse(16f, 16f, rx, 11.5f, 0xFFD98F14.toInt())
        c.ellipse(16f, 16f, (rx - 1.5f).coerceAtLeast(1.5f), 9.5f, 0xFFFFCA28.toInt())
        if (rx > 5f) {
            c.ellipse(15.5f, 15.5f, (rx - 3.5f).coerceAtLeast(1f), 7f, 0xFFFFE57F.toInt())
            c.rect(15, 11, 2, 10, 0xFFD98F14.toInt())
            c.rect(13, 10, 2, 3, 0xFFFFFFFF.toInt())
        }
        c.addDarkOutline(0xFF543006.toInt())
        return c
    }

    private fun drawCoinSheet(): PixelCanvas {
        val sheet = PixelCanvas(128, 32)
        for (f in 0 until 4) sheet.blit(drawCoin(f), f * 32, 0)
        return sheet
    }

    private fun drawCrate(): PixelCanvas {
        val c = PixelCanvas(48, 48)
        val frameDark = 0xFF5E3619.toInt()
        val woodMid = 0xFFA66A38.toInt()
        val woodLight = 0xFFC7864C.toInt()
        val woodDeep = 0xFF7D4B24.toInt()

        c.rect(2, 2, 44, 44, woodMid)
        // Plank seams
        for (y in listOf(12, 24, 36)) c.rect(6, y, 36, 2, woodDeep)
        // Diagonal X braces
        c.line(8, 8, 40, 40, 5, woodLight)
        c.line(40, 8, 8, 40, 5, woodLight)
        c.line(8, 8, 40, 40, 2, woodMid)
        c.line(40, 8, 8, 40, 2, woodMid)
        // Outer wooden frame border
        c.rect(2, 2, 44, 6, woodLight)
        c.rect(2, 40, 44, 6, woodDeep)
        c.rect(2, 2, 6, 44, woodLight)
        c.rect(40, 2, 6, 44, woodDeep)
        c.outlineRect(2, 2, 44, 44, frameDark)
        c.outlineRect(8, 8, 32, 32, frameDark)
        // Corner nails
        for ((nx, ny) in listOf(4 to 4, 42 to 4, 4 to 42, 42 to 42)) {
            c.rect(nx, ny, 2, 2, 0xFF33261E.toInt())
        }
        c.addDarkOutline(0xFF2B1609.toInt())
        return c
    }

    private fun drawBarrel(): PixelCanvas {
        val c = PixelCanvas(48, 48)
        c.ellipse(24f, 24f, 16f, 20f, 0xFF8C5327.toInt())
        c.ellipse(24f, 24f, 12f, 19f, 0xFFA86937.toInt())
        c.rect(9, 13, 30, 4, 0xFF454C57.toInt())
        c.rect(9, 31, 30, 4, 0xFF454C57.toInt())
        c.addDarkOutline()
        return c
    }

    private fun drawChest(): PixelCanvas {
        val c = PixelCanvas(48, 36)
        c.rect(4, 12, 40, 20, 0xFF8C4E23.toInt())
        c.rect(4, 6, 40, 8, 0xFFA8622E.toInt())
        c.rect(4, 12, 40, 3, 0xFFE8B93C.toInt())
        c.rect(20, 11, 8, 7, 0xFFFFD54F.toInt())
        c.rect(22, 13, 4, 3, 0xFF33220E.toInt())
        c.outlineRect(4, 6, 40, 26, 0xFFD9A736.toInt())
        c.addDarkOutline()
        return c
    }

    private fun drawGem(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        for (y in 4..27) {
            val half = if (y < 14) ((y - 4) * 1.1f).toInt() else ((27 - y) * 0.85f).toInt()
            if (half > 0) {
                c.rect(16 - half, y, half * 2, 1, if (y < 14) 0xFF5CE1FF.toInt() else 0xFF199FD9.toInt())
            }
        }
        c.rect(12, 8, 4, 5, 0xFFC7F6FF.toInt())
        c.addDarkOutline(0xFF0C3B59.toInt())
        return c
    }

    private fun drawHeart(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.circle(11f, 12f, 6.5f, 0xFFE53935.toInt())
        c.circle(21f, 12f, 6.5f, 0xFFE53935.toInt())
        for (y in 14..26) {
            val w = (26 - y)
            c.rect(16 - w, y, w * 2, 1, 0xFFE53935.toInt())
        }
        c.circle(10f, 10f, 2.2f, 0xFFFF9E9E.toInt())
        c.addDarkOutline(0xFF4A0E12.toInt())
        return c
    }

    private fun drawKey(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.circle(10f, 16f, 6f, 0xFFFFCA28.toInt())
        c.circle(10f, 16f, 2.5f, 0x00000000)
        c.rect(15, 14, 13, 4, 0xFFFFCA28.toInt())
        c.rect(22, 18, 2, 4, 0xFFD99A16.toInt())
        c.rect(26, 18, 2, 5, 0xFFD99A16.toInt())
        c.addDarkOutline(0xFF54350A.toInt())
        return c
    }

    private fun drawPotion(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.rect(13, 5, 6, 3, 0xFFA67B51.toInt())
        c.rect(14, 8, 4, 5, 0xFFB8DCE8.toInt())
        c.circle(16f, 20f, 8f, 0xFFD92638.toInt())
        c.circle(13f, 17f, 2.5f, 0xFFFF8593.toInt())
        c.addDarkOutline()
        return c
    }

    private fun drawSpikes(): PixelCanvas {
        val c = PixelCanvas(48, 24)
        for (s in 0 until 4) {
            val cx = 6 + s * 12
            for (y in 4..22) {
                val half = ((y - 4) * 0.32f).toInt()
                c.rect(cx - half, y, half * 2 + 1, 1, if (y < 10) 0xFFE0E8F2.toInt() else 0xFF7D8A99.toInt())
            }
        }
        c.addDarkOutline()
        return c
    }

    private fun drawPortal(): PixelCanvas {
        val c = PixelCanvas(48, 64)
        c.ellipse(24f, 34f, 19f, 26f, 0xFF475266.toInt())
        c.ellipse(24f, 34f, 14f, 21f, 0xFF28A8FF.toInt())
        c.ellipse(24f, 34f, 9f, 15f, 0xFF7CE8FF.toInt())
        c.ellipse(24f, 34f, 4f, 8f, 0xFFE6FCFF.toInt())
        c.addDarkOutline(0xFF192233.toInt())
        return c
    }

    // =========================================================================
    // Nature & Scenic Parallax Backgrounds
    // =========================================================================

    private fun drawOakTree(): PixelCanvas {
        val c = PixelCanvas(96, 112)
        // Textured trunk & roots
        c.rect(40, 56, 16, 48, 0xFF6B3E26.toInt())
        c.rect(44, 56, 6, 48, 0xFF875032.toInt())
        c.rect(34, 96, 28, 10, 0xFF5C341E.toInt())
        c.rect(36, 94, 24, 6, 0xFF754429.toInt())
        // Branches
        c.line(48, 66, 30, 50, 6, 0xFF6B3E26.toInt())
        c.line(48, 64, 66, 48, 6, 0xFF6B3E26.toInt())

        // Deep shadow canopy base
        c.circle(48f, 42f, 32f, 0xFF1F6E24.toInt())
        c.circle(28f, 48f, 22f, 0xFF1F6E24.toInt())
        c.circle(68f, 48f, 22f, 0xFF1F6E24.toInt())
        c.circle(48f, 24f, 22f, 0xFF2B8C2E.toInt())

        // Mid emerald foliage clusters
        c.circle(32f, 42f, 18f, 0xFF39AB32.toInt())
        c.circle(62f, 42f, 18f, 0xFF39AB32.toInt())
        c.circle(48f, 32f, 20f, 0xFF49BF3B.toInt())

        // Sunlit top leaf highlights
        c.circle(36f, 30f, 11f, 0xFF7BE349.toInt())
        c.circle(56f, 26f, 10f, 0xFF7BE349.toInt())
        c.circle(46f, 18f, 9f, 0xFFA2F562.toInt())
        c.circle(24f, 42f, 8f, 0xFF6CD943.toInt())
        c.circle(68f, 40f, 8f, 0xFF6CD943.toInt())

        c.addDarkOutline(0xFF172E15.toInt())
        return c
    }

    private fun drawPineTree(): PixelCanvas {
        val c = PixelCanvas(64, 96)
        c.rect(27, 72, 10, 20, 0xFF5E3721.toInt())
        for (tier in 0 until 3) {
            val baseY = 74 - tier * 20
            val maxW = 26 - tier * 5
            for (h in 0..24) {
                val w = (maxW * (24 - h) / 24f).toInt()
                c.rect(32 - w, baseY - h, w * 2, 1, if (h > 14) 0xFF3C9E5E.toInt() else 0xFF246B3E.toInt())
            }
        }
        c.addDarkOutline(0xFF12291A.toInt())
        return c
    }

    private fun drawBush(): PixelCanvas {
        val c = PixelCanvas(48, 32)
        c.circle(15f, 20f, 10f, 0xFF28822A.toInt())
        c.circle(33f, 20f, 10f, 0xFF28822A.toInt())
        c.circle(24f, 15f, 12f, 0xFF42B839.toInt())
        c.circle(20f, 12f, 6f, 0xFF84E854.toInt())
        c.addDarkOutline(0xFF173816.toInt())
        return c
    }

    private fun drawCloud(): PixelCanvas {
        val c = PixelCanvas(96, 40)
        // Soft blue underside shadow
        c.ellipse(48f, 26f, 38f, 10f, 0xFFD0E6FA.toInt())
        // Bright white fluffy puffs
        c.circle(26f, 22f, 12f, 0xFFF5FAFF.toInt())
        c.circle(44f, 16f, 15f, 0xFFFFFFFF.toInt())
        c.circle(62f, 19f, 13f, 0xFFF5FAFF.toInt())
        c.circle(74f, 24f, 9f, 0xFFEBF5FF.toInt())
        c.circle(16f, 25f, 8f, 0xFFEBF5FF.toInt())
        return c
    }

    private fun drawSkyMountainsBg(): PixelCanvas {
        val w = 512
        val h = 256
        val c = PixelCanvas(w, h)

        // 1. Vibrant sky gradient (matches crisp blue game sky in reference!)
        for (y in 0 until h) {
            val t = y.toFloat() / (h - 1)
            val sky = lerpColor(0xFF2980E8.toInt(), 0xFFA3DEFF.toInt(), t.pow(0.85f))
            c.rect(0, y, w, 1, sky)
        }

        // 2. Soft distant clouds
        val cloudPositions = listOf(Triple(76f, 44f, 1.0f), Triple(210f, 62f, 0.75f), Triple(390f, 48f, 1.1f))
        for ((cx, cy, s) in cloudPositions) {
            c.ellipse(cx, cy + 7 * s, 32 * s, 9 * s, 0xFFD9EEFF.toInt())
            c.circle(cx - 16 * s, cy + 2 * s, 11 * s, 0xFFF7FBFF.toInt())
            c.circle(cx, cy - 3 * s, 14 * s, 0xFFFFFFFF.toInt())
            c.circle(cx + 16 * s, cy + 1 * s, 12 * s, 0xFFF7FBFF.toInt())
        }

        // 3. Far alpine blue mountain peaks
        for (x in 0 until w) {
            val ridge = 148 - (
                abs(sin(x * 0.011 + 0.4)) * 58 +
                    abs(sin(x * 0.023 + 1.8)) * 26
                ).toInt()
            for (y in ridge until h) {
                val t = ((y - ridge).toFloat() / 90f).coerceIn(0f, 1f)
                val col = lerpColor(0xFF5D9AE0.toInt(), 0xFF3E72B8.toInt(), t)
                c.set(x, y, col)
            }
        }

        // 4. Mid blue-slate mountain layer
        for (x in 0 until w) {
            val ridge = 174 - (
                abs(sin(x * 0.014 + 2.1)) * 44 +
                    sin(x * 0.031) * 14
                ).toInt()
            for (y in ridge until h) {
                val t = ((y - ridge).toFloat() / 70f).coerceIn(0f, 1f)
                val col = lerpColor(0xFF4B84C7.toInt(), 0xFF315D99.toInt(), t)
                c.set(x, y, col)
            }
        }

        // 5. Rolling verdant foothills in foreground
        for (x in 0 until w) {
            val hill = 208 - (sin(x * 0.018) * 18 + cos(x * 0.037) * 8).toInt()
            for (y in hill until h) {
                val t = ((y - hill).toFloat() / 55f).coerceIn(0f, 1f)
                val col = lerpColor(0xFF4CA854.toInt(), 0xFF2F7842.toInt(), t)
                c.set(x, y, col)
            }
        }
        return c
    }

    private fun drawSunsetValleyBg(): PixelCanvas {
        val w = 512; val h = 256
        val c = PixelCanvas(w, h)
        for (y in 0 until h) {
            val t = y.toFloat() / (h - 1)
            val col = if (t < 0.5f) {
                lerpColor(0xFF3D2759.toInt(), 0xFFE66C4C.toInt(), t * 2f)
            } else {
                lerpColor(0xFFE66C4C.toInt(), 0xFFFFCC66.toInt(), (t - 0.5f) * 2f)
            }
            c.rect(0, y, w, 1, col)
        }
        c.circle(256f, 140f, 34f, 0xFFFFF0A6.toInt())
        for (x in 0 until w) {
            val ridge = 175 - (abs(sin(x * 0.015)) * 48 + sin(x * 0.04) * 12).toInt()
            for (y in ridge until h) c.set(x, y, 0xFF382047.toInt())
        }
        return c
    }

    private fun drawNightStarsBg(): PixelCanvas {
        val w = 512; val h = 256
        val c = PixelCanvas(w, h)
        for (y in 0 until h) {
            c.rect(0, y, w, 1, lerpColor(0xFF0C1226.toInt(), 0xFF1F325C.toInt(), y / 255f))
        }
        for (i in 0 until 90) {
            val sx = (hash2(i, 1, 9) * w).toInt()
            val sy = (hash2(i, 2, 9) * 160).toInt()
            c.rect(sx, sy, if (i % 5 == 0) 2 else 1, if (i % 5 == 0) 2 else 1, 0xFFF2F6FF.toInt())
        }
        c.circle(395f, 52f, 20f, 0xFFF5F2D0.toInt())
        c.circle(404f, 47f, 18f, 0xFF101936.toInt())
        for (x in 0 until w) {
            val hill = 195 - (sin(x * 0.02) * 24 + cos(x * 0.01) * 14).toInt()
            for (y in hill until h) c.set(x, y, 0xFF141E38.toInt())
        }
        return c
    }

    private fun drawCyberGridBg(): PixelCanvas {
        val w = 512; val h = 256
        val c = PixelCanvas(w, h)
        for (y in 0 until h) {
            val col = if (y < 140) lerpColor(0xFF110A26.toInt(), 0xFF3E1866.toInt(), y / 140f)
            else lerpColor(0xFF1A0F33.toInt(), 0xFF0A0817.toInt(), (y - 140) / 116f)
            c.rect(0, y, w, 1, col)
        }
        c.rect(0, 140, w, 2, 0xFFFF38B8.toInt())
        var gy = 148
        var step = 6
        while (gy < h) {
            c.rect(0, gy, w, 1, 0x9938E8FF.toInt())
            gy += step
            step += 4
        }
        for (i in -8..8) {
            c.line(256 + i * 16, 140, 256 + i * 64, 255, 1, 0x8838E8FF.toInt())
        }
        return c
    }

    // =========================================================================
    // VFX & 3D Material Textures
    // =========================================================================

    private fun drawParticleGlow(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                val dx = (x - 15.5f) / 15.5f
                val dy = (y - 15.5f) / 15.5f
                val d = sqrt(dx * dx + dy * dy)
                val a = ((1f - d).coerceIn(0f, 1f).pow(2.2f) * 255f).toInt()
                c.set(x, y, rgb(255, 255, 255, a))
            }
        }
        return c
    }

    private fun drawParticleStar(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        for (y in 0 until 32) {
            for (x in 0 until 32) {
                val dx = abs(x - 15.5f)
                val dy = abs(y - 15.5f)
                val v = exp(-(dx * dy * 0.25 + (dx + dy) * 0.16)).toFloat()
                val a = (v.coerceIn(0f, 1f) * 255f).toInt()
                c.set(x, y, rgb(255, 245, 190, a))
            }
        }
        return c
    }

    private fun drawParticleSmoke(): PixelCanvas {
        val c = PixelCanvas(32, 32)
        c.circle(16f, 16f, 11f, 0x88D8E0E8.toInt())
        c.circle(12f, 14f, 7f, 0x88EBF0F5.toInt())
        c.circle(20f, 17f, 6f, 0x77CFD8E3.toInt())
        return c
    }

    private fun drawChecker3D(): PixelCanvas {
        val c = PixelCanvas(128, 128)
        for (y in 0 until 128) {
            for (x in 0 until 128) {
                val light = ((x / 32) + (y / 32)) % 2 == 0
                val border = x % 32 == 0 || y % 32 == 0
                val col = when {
                    border -> 0xFF282E38.toInt()
                    light -> 0xFF566275.toInt()
                    else -> 0xFF3E4757.toInt()
                }
                c.set(x, y, col)
            }
        }
        return c
    }

    private fun drawMetalPanel3D(): PixelCanvas {
        val c = PixelCanvas(128, 128)
        for (y in 0 until 128) {
            for (x in 0 until 128) {
                val streak = ((hash2(x / 8, y, 55) - 0.5f) * 18f).toInt()
                val base = (118 + streak).coerceIn(85, 148)
                c.set(x, y, rgb(base, base + 6, base + 14))
            }
        }
        c.outlineRect(2, 2, 124, 124, 0xFF3B4352.toInt())
        c.outlineRect(4, 4, 120, 120, 0xFFA6B4C7.toInt())
        for ((bx, by) in listOf(12 to 12, 112 to 12, 12 to 112, 112 to 112)) {
            c.circle(bx.toFloat(), by.toFloat(), 4f, 0xFF475161.toInt())
            c.circle(bx - 1f, by - 1f, 2f, 0xFFC5D0DE.toInt())
        }
        return c
    }

    private fun drawBrick3D(): PixelCanvas {
        val c = PixelCanvas(128, 128)
        c.rect(0, 0, 128, 128, 0xFF4A4440.toInt())
        for (row in 0 until 8) {
            val y = row * 16
            val off = if (row % 2 == 0) 0 else 16
            for (col in -1 until 5) {
                val x = col * 32 + off
                val tint = ((hash2(col, row, 88) - 0.5f) * 26).toInt()
                c.rect(x + 2, y + 2, 28, 12, rgb(146 + tint, 74 + tint / 2, 58 + tint / 2))
            }
        }
        return c
    }

    // =========================================================================
    // Wavefront OBJ 3D Mesh Generators
    // =========================================================================

    private fun buildCubeObj(w: Float, h: Float, d: Float): String {
        val hw = w * 0.5f; val hh = h * 0.5f; val hd = d * 0.5f
        return """
            # SURA ENGINE Built-in 3D Block
            o SuraBlock
            v -$hw -$hh $hd
            v $hw -$hh $hd
            v $hw $hh $hd
            v -$hw $hh $hd
            v -$hw -$hh -$hd
            v $hw -$hh -$hd
            v $hw $hh -$hd
            v -$hw $hh -$hd
            vt 0 0
            vt 1 0
            vt 1 1
            vt 0 1
            vn 0 0 1
            vn 0 0 -1
            vn 0 1 0
            vn 0 -1 0
            vn 1 0 0
            vn -1 0 0
            f 1/1/1 2/2/1 3/3/1 4/4/1
            f 6/1/2 5/2/2 8/3/2 7/4/2
            f 4/1/3 3/2/3 7/3/3 8/4/3
            f 5/1/4 6/2/4 2/3/4 1/4/4
            f 2/1/5 6/2/5 7/3/5 3/4/5
            f 5/1/6 1/2/6 4/3/6 8/4/6
        """.trimIndent() + "\n"
    }

    private fun buildPyramidObj(): String = """
        # SURA ENGINE Built-in 3D Pyramid
        o SuraPyramid
        v -0.6 0.0 0.6
        v 0.6 0.0 0.6
        v 0.6 0.0 -0.6
        v -0.6 0.0 -0.6
        v 0.0 1.2 0.0
        vt 0 0
        vt 1 0
        vt 0.5 1
        f 1/1 2/2 5/3
        f 2/1 3/2 5/3
        f 3/1 4/2 5/3
        f 4/1 1/2 5/3
        f 4/1 3/2 2/3 1/1
    """.trimIndent() + "\n"

    private fun buildPillarObj(): String {
        val sb = StringBuilder("# SURA ENGINE Built-in Octagonal Pillar\no SuraPillar\n")
        val sides = 8
        for (y in listOf(0f, 2.2f)) {
            for (i in 0 until sides) {
                val a = (i.toDouble() / sides) * 2.0 * PI
                sb.append("v %.4f %.4f %.4f\n".format(cos(a) * 0.45, y.toDouble(), sin(a) * 0.45))
            }
        }
        sb.append("vt 0 0\nvt 1 0\nvt 1 1\nvt 0 1\n")
        for (i in 0 until sides) {
            val n = (i + 1) % sides
            val b1 = i + 1; val b2 = n + 1
            val t1 = sides + i + 1; val t2 = sides + n + 1
            sb.append("f $b1/1 $b2/2 $t2/3 $t1/4\n")
        }
        return sb.toString()
    }

    private fun buildLowPolyTreeObj(): String = """
        # SURA ENGINE Built-in Low-Poly Pine 3D
        o SuraLowPolyTree
        v -0.18 0.0 0.18
        v 0.18 0.0 0.18
        v 0.18 0.0 -0.18
        v -0.18 0.0 -0.18
        v -0.14 0.8 0.14
        v 0.14 0.8 0.14
        v 0.14 0.8 -0.14
        v -0.14 0.8 -0.14
        v -0.85 0.75 0.85
        v 0.85 0.75 0.85
        v 0.85 0.75 -0.85
        v -0.85 0.75 -0.85
        v 0.0 2.4 0.0
        vt 0 0
        vt 1 0
        vt 0.5 1
        f 1/1 2/2 6/3 5/1
        f 2/1 3/2 7/3 6/1
        f 3/1 4/2 8/3 7/1
        f 4/1 1/2 5/3 8/1
        f 9/1 10/2 13/3
        f 10/1 11/2 13/3
        f 11/1 12/2 13/3
        f 12/1 9/2 13/3
        f 12/1 11/2 10/3 9/1
    """.trimIndent() + "\n"

    private fun buildStarfighterObj(): String = """
        # SURA ENGINE Built-in Starfighter 3D
        o SuraStarfighter
        v 0.0 0.15 -1.1
        v -0.9 -0.05 0.7
        v 0.9 -0.05 0.7
        v 0.0 0.35 0.45
        v 0.0 -0.18 0.55
        vt 0.5 1
        vt 0 0
        vt 1 0
        f 1/1 2/2 4/3
        f 1/1 4/2 3/3
        f 2/1 3/2 4/3
        f 1/1 5/2 2/3
        f 1/1 3/2 5/3
        f 2/1 5/2 3/3
    """.trimIndent() + "\n"

    // =========================================================================
    // Pure Kotlin 16-bit PCM WAV Game Sound Effect Synthesizer
    // =========================================================================

    private fun encodePcm16Wav(samples: ShortArray, sampleRate: Int = 22050): ByteArray {
        val dataBytes = samples.size * 2
        val out = ByteArrayOutputStream(44 + dataBytes)
        fun writeStr(s: String) = out.write(s.toByteArray(StandardCharsets.US_ASCII))
        fun writeLeInt(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
            out.write((v ushr 16) and 0xFF); out.write((v ushr 24) and 0xFF)
        }
        fun writeLeShort(v: Int) {
            out.write(v and 0xFF); out.write((v ushr 8) and 0xFF)
        }
        writeStr("RIFF"); writeLeInt(36 + dataBytes); writeStr("WAVE")
        writeStr("fmt "); writeLeInt(16); writeLeShort(1); writeLeShort(1)
        writeLeInt(sampleRate); writeLeInt(sampleRate * 2); writeLeShort(2); writeLeShort(16)
        writeStr("data"); writeLeInt(dataBytes)
        for (s in samples) writeLeShort(s.toInt())
        return out.toByteArray()
    }

    private fun synthJumpWav(): ByteArray {
        val sr = 22050; val n = (sr * 0.22).toInt()
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val freq = 220.0 + t * 540.0
            phase += 2.0 * PI * freq / sr
            val env = (1.0 - t).pow(1.4)
            out[i] = (sin(phase) * env * 18000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return encodePcm16Wav(out, sr)
    }

    private fun synthCoinWav(): ByteArray {
        val sr = 22050; val n = (sr * 0.28).toInt()
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val freq = if (t < 0.28) 987.77 else 1318.51 // B5 -> E6
            phase += 2.0 * PI * freq / sr
            val env = (1.0 - t).pow(1.2)
            val sig = (sin(phase) * 0.7 + sin(phase * 2.0) * 0.3) * env
            out[i] = (sig * 19000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return encodePcm16Wav(out, sr)
    }

    private fun synthHitWav(): ByteArray {
        val sr = 22050; val n = (sr * 0.16).toInt()
        val out = ShortArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val noise = (hash2(i, 3, 11) * 2f - 1f).toDouble()
            val thud = sin(2.0 * PI * (140.0 - 90.0 * t) * (i.toDouble() / sr))
            val env = (1.0 - t).pow(2.2)
            out[i] = ((thud * 0.65 + noise * 0.35) * env * 22000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return encodePcm16Wav(out, sr)
    }

    private fun synthLaserWav(): ByteArray {
        val sr = 22050; val n = (sr * 0.20).toInt()
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val freq = 1400.0 * (1.0 - t * 0.82)
            phase += 2.0 * PI * freq / sr
            val env = (1.0 - t)
            out[i] = (sin(phase) * env * 17000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return encodePcm16Wav(out, sr)
    }

    private fun synthPowerupWav(): ByteArray {
        val sr = 22050; val n = (sr * 0.42).toInt()
        val notes = doubleArrayOf(523.25, 659.25, 783.99, 1046.5)
        val out = ShortArray(n)
        var phase = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val idx = (t * notes.size).toInt().coerceIn(0, notes.lastIndex)
            phase += 2.0 * PI * notes[idx] / sr
            val env = (1.0 - t).pow(0.9)
            out[i] = (sin(phase) * env * 18000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return encodePcm16Wav(out, sr)
    }

    private fun synthExplosionWav(): ByteArray {
        val sr = 22050; val n = (sr * 0.45).toInt()
        val out = ShortArray(n)
        var lp = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / n
            val noise = (hash2(i, 7, 33) * 2f - 1f).toDouble()
            lp = lp * 0.85 + noise * 0.15
            val env = (1.0 - t).pow(1.8)
            out[i] = (lp * env * 28000.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return encodePcm16Wav(out, sr)
    }
}
