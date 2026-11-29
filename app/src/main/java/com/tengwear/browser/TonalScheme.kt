/*
 * 移植自 Google 官方 material-color-utilities（Apache-2.0）经典实现：
 * CAM16 色彩外观模型 + HCT（色相/彩度/明度）+ TonalPalette/CorePalette + Material You 暗色方案。
 * 用于从种子色生成谷歌官方色阶主题。
 */
package com.tengwear.browser

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign
import kotlin.math.sqrt

private const val WHITE_POINT_D65_X = 95.047f
private const val WHITE_POINT_D65_Y = 100.0f
private const val WHITE_POINT_D65_Z = 108.883f

private fun linearized(rgb: Float): Float =
    if (rgb <= 0.04045f) rgb / 12.92f else Math.pow(((rgb + 0.055f) / 1.055f).toDouble(), 2.4).toFloat()

private fun delinearized(rgb: Float): Float =
    if (rgb <= 0.0031308f) rgb * 12.92f else (1.055f * Math.pow(rgb.toDouble(), 1.0 / 2.4).toFloat() - 0.055f)

private fun intFromRgb(r: Int, g: Int, b: Int): Int =
    (255 shl 24) or ((r and 0xff) shl 16) or ((g and 0xff) shl 8) or (b and 0xff)

private fun intFromXyzComponents(xIn: Float, yIn: Float, zIn: Float): Int {
    val x = xIn / 100f
    val y = yIn / 100f
    val z = zIn / 100f
    val rL = x * 3.2406f + y * -1.5372f + z * -0.4986f
    val gL = x * -0.9689f + y * 1.8758f + z * 0.0415f
    val bL = x * 0.0557f + y * -0.204f + z * 1.057f
    val r = delinearized(rL)
    val g = delinearized(gL)
    val b = delinearized(bL)
    return intFromRgb(
        max(min(255, (r * 255).roundToInt()), 0),
        max(min(255, (g * 255).roundToInt()), 0),
        max(min(255, (b * 255).roundToInt()), 0)
    )
}

internal fun lstarFromArgb(argb: Int): Float {
    val e = 216.0 / 24389.0
    val kappa = 24389.0 / 27.0
    val r = linearized(((argb shr 16) and 0xff) / 255f) * 100f
    val g = linearized(((argb shr 8) and 0xff) / 255f) * 100f
    val b = linearized((argb and 0xff) / 255f) * 100f
    val x = 0.41233894f * r + 0.35762064f * g + 0.18051042f * b
    val y = 0.2126f * r + 0.7152f * g + 0.0722f * b
    val z = 0.01932141f * r + 0.11916382f * g + 0.95034478f * b
    val yN = y / WHITE_POINT_D65_Y
    val fy = if (yN > e) Math.cbrt(yN.toDouble()) else (kappa * yN + 16.0) / 116.0
    return (116.0 * fy - 16.0).toFloat()
}

private fun yFromLstar(lstar: Float): Float =
    if (lstar > 8f) Math.pow(((lstar + 16.0) / 116.0), 3.0).toFloat() * 100f
    else lstar / (24389f / 27f) * 100f

private fun intFromLstar(lstar: Float): Int {
    val fy = (lstar + 16f) / 116f
    val kappa = 24389f / 27f
    val epsilon = 216f / 24389f
    val cubeExceed = fy * fy * fy > epsilon
    val y = if (lstar > 8f) fy * fy * fy else lstar / kappa
    val x = if (cubeExceed) fy * fy * fy else (116f * fy - 16f) / kappa
    val z = if (cubeExceed) fy * fy * fy else (116f * fy - 16f) / kappa
    return intFromXyzComponents(
        x * WHITE_POINT_D65_X, y * WHITE_POINT_D65_Y, z * WHITE_POINT_D65_Z
    )
}

private fun sanitizeDegrees(degrees: Float): Float =
    when {
        degrees < 0f -> (degrees % 360f) + 360f
        degrees >= 360f -> degrees % 360f
        else -> degrees
    }

/** CAM16 查看条件（默认 sRGB 环境）。 */
internal class ViewingConditions private constructor(
    val n: Float, val aw: Float, val nbb: Float, val ncb: Float,
    val c: Float, val nc: Float, val rgbD: FloatArray, val fl: Float,
    val flRoot: Float, val z: Float
) {
    companion object {
        private val XYZ_TO_CAM16RGB = arrayOf(
            floatArrayOf(0.401288f, 0.650173f, -0.051461f),
            floatArrayOf(-0.250268f, 1.204414f, 0.045854f),
            floatArrayOf(-0.002079f, 0.048952f, 0.953127f)
        )

        val DEFAULT: ViewingConditions = make(
            adaptingLuminance = (200.0 / Math.PI * yFromLstar(50f) / 100f).toFloat(),
            backgroundLstar = 50f,
            surround = 2f,
            discountingIlluminant = false
        )

        private fun make(
            adaptingLuminance: Float,
            backgroundLstar: Float,
            surround: Float,
            discountingIlluminant: Boolean
        ): ViewingConditions {
            val xyz = floatArrayOf(WHITE_POINT_D65_X, WHITE_POINT_D65_Y, WHITE_POINT_D65_Z)
            val rW = xyz[0] * XYZ_TO_CAM16RGB[0][0] + xyz[1] * XYZ_TO_CAM16RGB[0][1] + xyz[2] * XYZ_TO_CAM16RGB[0][2]
            val gW = xyz[0] * XYZ_TO_CAM16RGB[1][0] + xyz[1] * XYZ_TO_CAM16RGB[1][1] + xyz[2] * XYZ_TO_CAM16RGB[1][2]
            val bW = xyz[0] * XYZ_TO_CAM16RGB[2][0] + xyz[1] * XYZ_TO_CAM16RGB[2][1] + xyz[2] * XYZ_TO_CAM16RGB[2][2]
            val f = 0.8f + surround / 10f
            val c = if (f >= 0.9f) {
                0.59f + (f - 0.9f) * 10f * (0.69f - 0.59f)
            } else {
                0.525f + (f - 0.8f) * 10f * (0.59f - 0.525f)
            }
            var d = if (discountingIlluminant) 1f
            else f * (1f - (1f / 3.6f) * Math.exp(((-adaptingLuminance - 42f) / 92f).toDouble()).toFloat())
            d = if (d > 1f) 1f else if (d < 0f) 0f else d
            val nc = f
            val rgbD = floatArrayOf(
                d * (100f / rW) + 1f - d,
                d * (100f / gW) + 1f - d,
                d * (100f / bW) + 1f - d
            )
            val k = 1f / (5f * adaptingLuminance + 1f)
            val k4 = k * k * k * k
            val k4F = 1f - k4
            val fl = k4 * adaptingLuminance + 0.1f * k4F * k4F * Math.cbrt(5.0 * adaptingLuminance).toFloat()
            val n = yFromLstar(backgroundLstar) / WHITE_POINT_D65_Y
            val z = 1.48f + sqrt(n)
            val nbb = 0.725f / Math.pow(n.toDouble(), 0.2).toFloat()
            val ncb = nbb
            val rgbAFactors = floatArrayOf(
                Math.pow(fl * rgbD[0] * rW / 100.0, 0.42).toFloat(),
                Math.pow(fl * rgbD[1] * gW / 100.0, 0.42).toFloat(),
                Math.pow(fl * rgbD[2] * bW / 100.0, 0.42).toFloat()
            )
            val rgbA = floatArrayOf(
                400f * rgbAFactors[0] / (rgbAFactors[0] + 27.13f),
                400f * rgbAFactors[1] / (rgbAFactors[1] + 27.13f),
                400f * rgbAFactors[2] / (rgbAFactors[2] + 27.13f)
            )
            val aw = (2f * rgbA[0] + rgbA[1] + 0.05f * rgbA[2]) * nbb
            return ViewingConditions(n, aw, nbb, ncb, c, nc, rgbD, fl, Math.pow(fl.toDouble(), 0.25).toFloat(), z)
        }
    }
}

/** CAM16 色彩外观模型。 */
internal class Cam16 private constructor(
    val hue: Float, val chroma: Float, val j: Float, val q: Float,
    val m: Float, val s: Float, val jstar: Float, val astar: Float, val bstar: Float
) {
    companion object {
        private val XYZ_TO_CAM16RGB = arrayOf(
            floatArrayOf(0.401288f, 0.650173f, -0.051461f),
            floatArrayOf(-0.250268f, 1.204414f, 0.045854f),
            floatArrayOf(-0.002079f, 0.048952f, 0.953127f)
        )
        private val CAM16RGB_TO_XYZ = arrayOf(
            floatArrayOf(1.8620678f, -1.0112547f, 0.14918678f),
            floatArrayOf(0.38752654f, 0.62144744f, -0.00897398f),
            floatArrayOf(-0.01584150f, -0.03412294f, 1.0499644f)
        )

        fun fromInt(argb: Int): Cam16 = fromIntInViewingConditions(argb, ViewingConditions.DEFAULT)

        fun fromIntInViewingConditions(argb: Int, vc: ViewingConditions): Cam16 {
            val red = (argb shr 16) and 0xff
            val green = (argb shr 8) and 0xff
            val blue = argb and 0xff
            val redL = linearized(red / 255f) * 100f
            val greenL = linearized(green / 255f) * 100f
            val blueL = linearized(blue / 255f) * 100f
            val x = 0.41233895f * redL + 0.35762064f * greenL + 0.18051042f * blueL
            val y = 0.2126f * redL + 0.7152f * greenL + 0.0722f * blueL
            val z = 0.01932141f * redL + 0.11916382f * greenL + 0.95034478f * blueL

            val mtx = XYZ_TO_CAM16RGB
            val rT = x * mtx[0][0] + y * mtx[0][1] + z * mtx[0][2]
            val gT = x * mtx[1][0] + y * mtx[1][1] + z * mtx[1][2]
            val bT = x * mtx[2][0] + y * mtx[2][1] + z * mtx[2][2]

            val rD = vc.rgbD[0] * rT
            val gD = vc.rgbD[1] * gT
            val bD = vc.rgbD[2] * bT

            val rAF = Math.pow(vc.fl * abs(rD) / 100.0, 0.42).toFloat()
            val gAF = Math.pow(vc.fl * abs(gD) / 100.0, 0.42).toFloat()
            val bAF = Math.pow(vc.fl * abs(bD) / 100.0, 0.42).toFloat()
            val rA = sign(rD) * 400f * rAF / (rAF + 27.13f)
            val gA = sign(gD) * 400f * gAF / (gAF + 27.13f)
            val bA = sign(bD) * 400f * bAF / (bAF + 27.13f)

            val a = (11.0 * rA + -12.0 * gA + bA) / 11f
            val b = (rA + gA - 2.0 * bA) / 9f

            val u = (20f * rA + 20f * gA + 21f * bA) / 20f
            val p2 = (40f * rA + 20f * gA + bA) / 20f

            val atan2v = Math.atan2(b, a).toFloat()
            val atanDegrees = atan2v * 180f / Math.PI.toFloat()
            val hue = when {
                atanDegrees < 0f -> atanDegrees + 360f
                atanDegrees >= 360f -> atanDegrees - 360f
                else -> atanDegrees
            }
            val hueRadians = hue * Math.PI.toFloat() / 180f

            val ac = p2 * vc.nbb
            val j = 100f * Math.pow((ac / vc.aw).toDouble(), (vc.c * vc.z).toDouble()).toFloat()
            val q = 4f / vc.c * sqrt(j / 100f) * (vc.aw + 4f) * vc.flRoot

            val huePrime = if (hue < 20.14f) hue + 360f else hue
            val eHue = 0.25f * (Math.cos(Math.toRadians(huePrime.toDouble()) + 2.0).toFloat() + 3.8f)
            val p1 = 50000f / 13f * eHue * vc.nc * vc.ncb
            val t = p1 * Math.hypot(a, b).toFloat() / (u + 0.305f)
            val alpha = Math.pow(1.64 - Math.pow(0.29, vc.n.toDouble()), 0.73).toFloat() *
                Math.pow(t.toDouble(), 0.9).toFloat()
            val c = alpha * sqrt(j / 100f)
            val m = c * vc.flRoot
            val s = 50f * sqrt((alpha * vc.c) / (vc.aw + 4f))

            val jstar = (1f + 100f * 0.007f) * j / (1f + 0.007f * j)
            val mstar = 1f / 0.0228f * Math.log1p(0.0228 * m).toFloat()
            val astar = mstar * Math.cos(hueRadians.toDouble()).toFloat()
            val bstar = mstar * Math.sin(hueRadians.toDouble()).toFloat()
            return Cam16(hue, c, j, q, m, s, jstar, astar, bstar)
        }

        fun fromJch(j: Float, c: Float, h: Float): Cam16 =
            fromJchInViewingConditions(j, c, h, ViewingConditions.DEFAULT)

        private fun fromJchInViewingConditions(j: Float, c: Float, h: Float, vc: ViewingConditions): Cam16 {
            val q = 4f / vc.c * sqrt(j / 100f) * (vc.aw + 4f) * vc.flRoot
            val m = c * vc.flRoot
            val alpha = c / sqrt(j / 100f)
            val s = 50f * sqrt((alpha * vc.c) / (vc.aw + 4f))
            val hueRadians = h * Math.PI.toFloat() / 180f
            val jstar = (1f + 100f * 0.007f) * j / (1f + 0.007f * j)
            val mstar = 1f / 0.0228f * Math.log1p(0.0228 * m).toFloat()
            val astar = mstar * Math.cos(hueRadians.toDouble()).toFloat()
            val bstar = mstar * Math.sin(hueRadians.toDouble()).toFloat()
            return Cam16(h, c, j, q, m, s, jstar, astar, bstar)
        }
    }

    /** CAM16-UCS 色差。 */
    fun distance(other: Cam16): Float {
        val dJ = jstar - other.jstar
        val dA = astar - other.astar
        val dB = bstar - other.bstar
        val dEPrime = Math.sqrt((dJ * dJ + dA * dA + dB * dB).toDouble())
        return (1.41 * Math.pow(dEPrime, 0.63)).toFloat()
    }

    /** 转回 ARGB（默认查看条件）。 */
    fun toInt(): Int {
        val vc = ViewingConditions.DEFAULT
        val alpha = if (chroma == 0f || j == 0f) 0f else chroma / sqrt(j / 100f)
        val t = Math.pow(
            alpha / Math.pow(1.64 - Math.pow(0.29, vc.n.toDouble()), 0.73),
            1.0 / 0.9
        ).toFloat()
        val hRad = hue * Math.PI.toFloat() / 180f
        val eHue = 0.25f * (Math.cos(hRad + 2.0).toFloat() + 3.8f)
        val ac = vc.aw * Math.pow(j / 100.0, 1.0 / vc.c / vc.z).toFloat()
        val p1 = eHue * (50000f / 13f) * vc.nc * vc.ncb
        val p2 = ac / vc.nbb
        val hSin = Math.sin(hRad.toDouble()).toFloat()
        val hCos = Math.cos(hRad.toDouble()).toFloat()
        val gamma = 23f * (p2 + 0.305f) * t / (23f * p1 + 11f * t * hCos + 108f * t * hSin)
        val a = gamma * hCos
        val b = gamma * hSin
        val rA = (460f * p2 + 451f * a + 288f * b) / 1403f
        val gA = (460f * p2 - 891f * a - 261f * b) / 1403f
        val bA = (460f * p2 - 220f * a - 6300f * b) / 1403f
        val rCBase = max(0f, (27.13 * abs(rA) / (400.0 - abs(rA))).toFloat())
        val rC = sign(rA) * (100f / vc.fl) * Math.pow(rCBase.toDouble(), 1.0 / 0.42).toFloat()
        val gCBase = max(0f, (27.13 * abs(gA) / (400.0 - abs(gA))).toFloat())
        val gC = sign(gA) * (100f / vc.fl) * Math.pow(gCBase.toDouble(), 1.0 / 0.42).toFloat()
        val bCBase = max(0f, (27.13 * abs(bA) / (400.0 - abs(bA))).toFloat())
        val bC = sign(bA) * (100f / vc.fl) * Math.pow(bCBase.toDouble(), 1.0 / 0.42).toFloat()
        val rF = rC / vc.rgbD[0]
        val gF = gC / vc.rgbD[1]
        val bF = bC / vc.rgbD[2]
        val mtx = CAM16RGB_TO_XYZ
        val x = rF * mtx[0][0] + gF * mtx[0][1] + bF * mtx[0][2]
        val y = rF * mtx[1][0] + gF * mtx[1][1] + bF * mtx[1][2]
        val z = rF * mtx[2][0] + gF * mtx[2][1] + bF * mtx[2][2]
        return intFromXyzComponents(x, y, z)
    }
}

/** HCT：CAM16 色相/彩度 + Lab L* 明度，色域内二分求解。 */
internal class Hct private constructor(
    val hue: Float, val chroma: Float, val tone: Float, private val argb: Int
) {
    companion object {
        private const val CHROMA_SEARCH_ENDPOINT = 0.4f
        private const val DE_MAX = 1.0f
        private const val DL_MAX = 0.2f
        private const val DE_MAX_ERROR = 0.000000001f
        private const val LIGHTNESS_SEARCH_ENDPOINT = 0.01f

        fun fromInt(argb: Int): Hct {
            val cam = Cam16.fromInt(argb)
            return Hct(cam.hue, cam.chroma, lstarFromArgb(argb), argb)
        }

        fun from(hue: Float, chroma: Float, tone: Float): Hct {
            val argb = gamutMap(hue, chroma, tone)
            val cam = Cam16.fromInt(argb)
            return Hct(cam.hue, cam.chroma, lstarFromArgb(argb), argb)
        }

        private fun gamutMap(hueIn: Float, chroma: Float, tone: Float): Int {
            if (chroma < 1f || tone.roundToInt() <= 0 || tone.roundToInt() >= 100) {
                return intFromLstar(tone)
            }
            val hue = sanitizeDegrees(hueIn)
            var high = chroma
            var mid = chroma
            var low = 0f
            var isFirstLoop = true
            var answer: Cam16? = null
            while (abs(low - high) >= CHROMA_SEARCH_ENDPOINT) {
                val possibleAnswer = findCamByJ(hue, mid, tone)
                if (isFirstLoop) {
                    if (possibleAnswer != null) {
                        return possibleAnswer.toInt()
                    }
                    isFirstLoop = false
                    mid = low + (high - low) / 2f
                    continue
                }
                if (possibleAnswer == null) {
                    high = mid
                } else {
                    answer = possibleAnswer
                    low = mid
                }
                mid = low + (high - low) / 2f
            }
            return answer?.toInt() ?: intFromLstar(tone)
        }

        private fun findCamByJ(hue: Float, chroma: Float, tone: Float): Cam16? {
            var low = 0f
            var high = 100f
            var mid: Float
            var bestDL = 1000f
            var bestDE = 1000f
            var bestCam: Cam16? = null
            while (abs(low - high) > LIGHTNESS_SEARCH_ENDPOINT) {
                mid = low + (high - low) / 2f
                val camBeforeClip = Cam16.fromJch(mid, chroma, hue)
                val clipped = camBeforeClip.toInt()
                val clippedLstar = lstarFromArgb(clipped)
                val dL = abs(tone - clippedLstar)
                if (dL < DL_MAX) {
                    val camClipped = Cam16.fromInt(clipped)
                    val dE = camClipped.distance(Cam16.fromJch(camClipped.j, camClipped.chroma, hue))
                    if (dE <= DE_MAX && dE <= bestDE) {
                        bestDL = dL
                        bestDE = dE
                        bestCam = camClipped
                    }
                }
                if (bestDL == 0f && bestDE < DE_MAX_ERROR) break
                if (clippedLstar < tone) low = mid else high = mid
            }
            return bestCam
        }
    }

    fun toInt(): Int = argb
}

/** 色调色板：同一色相/彩度下按明度取色。 */
internal class TonalPalette private constructor(
    private val hue: Float, private val chroma: Float
) {
    private val cache = HashMap<Int, Int>()

    fun tone(tone: Int): Int =
        cache.getOrPut(tone) { Hct.from(hue, chroma, tone.toFloat()).toInt() }

    companion object {
        fun fromInt(argb: Int): TonalPalette {
            val hct = Hct.fromInt(argb)
            return TonalPalette(hct.hue, hct.chroma)
        }

        fun fromHueAndChroma(hue: Float, chroma: Float): TonalPalette =
            TonalPalette(hue, chroma)
    }
}

/** Material You 核心色板：6 组色调色板。 */
internal class CorePalette(argb: Int) {
    val a1: TonalPalette
    val a2: TonalPalette
    val a3: TonalPalette
    val n1: TonalPalette
    val n2: TonalPalette
    val errorPalette: TonalPalette

    init {
        val hct = Hct.fromInt(argb)
        val hue = hct.hue
        a1 = TonalPalette.fromHueAndChroma(hue, max(48f, hct.chroma))
        a2 = TonalPalette.fromHueAndChroma(hue, 16f)
        a3 = TonalPalette.fromHueAndChroma(hue + 60f, 24f)
        n1 = TonalPalette.fromHueAndChroma(hue, 4f)
        n2 = TonalPalette.fromHueAndChroma(hue, 8f)
        errorPalette = TonalPalette.fromHueAndChroma(25f, 84f)
    }
}

/** Material You 经典暗色方案：从种子色生成官方色阶的角色色。 */
internal object MaterialYouDark {
    fun colorRoles(argb: Int): Map<String, Int> {
        val core = CorePalette(argb)
        return mapOf(
            "primary" to core.a1.tone(80),
            "onPrimary" to core.a1.tone(20),
            "primaryContainer" to core.a1.tone(70),
            "onPrimaryContainer" to core.a1.tone(10),
            "secondary" to core.a2.tone(80),
            "onSecondary" to core.a2.tone(20),
            "secondaryContainer" to core.a2.tone(70),
            "onSecondaryContainer" to core.a2.tone(10),
            "tertiary" to core.a3.tone(80),
            "onTertiary" to core.a3.tone(20),
            "tertiaryContainer" to core.a3.tone(70),
            "onTertiaryContainer" to core.a3.tone(10),
            "error" to core.errorPalette.tone(80),
            "onErrorContainer" to core.errorPalette.tone(10),
            "outline" to core.n2.tone(60),
            "background" to core.n1.tone(10),
            "onBackground" to core.n1.tone(90),
            "surface" to core.n1.tone(10),
            "onSurface" to core.n1.tone(100),
            "surfaceVariant" to core.n2.tone(30),
            "onSurfaceVariant" to core.n2.tone(80),
            "inverseSurface" to core.n1.tone(90),
            "inverseOnSurface" to core.n1.tone(20)
        )
    }
}
