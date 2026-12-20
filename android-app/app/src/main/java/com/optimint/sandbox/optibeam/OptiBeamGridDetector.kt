package com.optimint.sandbox.optibeam

import com.optimint.sandbox.ui.toUiSentenceCase
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

data class QuadPoint(val x: Float, val y: Float)

data class OptiBeamGridQuad(
    val tl: QuadPoint,
    val tr: QuadPoint,
    val br: QuadPoint,
    val bl: QuadPoint
)

data class OptiBeamFrameDecodeOutcome(
    val frameBytes: ByteArray?,
    val rgbwGainLabel: String,
    val contrastOk: Boolean,
    val calibrationStatus: String,
    val detectedQuad: OptiBeamGridQuad? = null
)

/**
 * Rotation-, tilt-, scale-, and position-invariant detector for the 8x8 OptiBeam RGB lattice.
 * Pure JVM/Kotlin (no Android framework dependencies) so every geometric transform is unit-testable.
 */
object OptiBeamGridDetector {

    fun detectAndDecodeFromRgbRaster(
        rgb: IntArray,
        width: Int,
        height: Int
    ): OptiBeamFrameDecodeOutcome {
        if (width < 24 || height < 24 || rgb.size < width * height) {
            return OptiBeamFrameDecodeOutcome(
                frameBytes = null,
                rgbwGainLabel = "Uncalibrated".toUiSentenceCase(),
                contrastOk = false,
                calibrationStatus = "Camera frame too small".toUiSentenceCase()
            )
        }

        val candidates = buildCandidateQuads(rgb, width, height)
        var bestGainLabel = "Low contrast".toUiSentenceCase()
        var anyContrastOk = false

        for (quad in candidates) {
            val sampled = sampleQuadTo8x8Rgb(rgb, width, height, quad)
            val attempt = tryDecodeAllOrientations(sampled)
            if (attempt.contrastOk) {
                anyContrastOk = true
                bestGainLabel = attempt.rgbwGainLabel
            }
            if (attempt.frameBytes != null) {
                return attempt.copy(detectedQuad = quad)
            }
        }

        return OptiBeamFrameDecodeOutcome(
            frameBytes = null,
            rgbwGainLabel = bestGainLabel,
            contrastOk = anyContrastOk,
            calibrationStatus = if (anyContrastOk) {
                "Rgbw calibrated — aligning 8x8 optibeam lattice".toUiSentenceCase()
            } else {
                "Point camera at 8x8 optibeam lattice (cover entire code)".toUiSentenceCase()
            }
        )
    }

    private fun buildCandidateQuads(
        rgb: IntArray,
        width: Int,
        height: Int
    ): List<OptiBeamGridQuad> {
        val quads = ArrayList<OptiBeamGridQuad>(10)

        // 1. Locate saturated lattice cluster -> raycast to the enclosing dark square border so white/black
        // corner cells like [0][0]/White & [0][1]/Black are included at every diagonal rotation angle.
        val clusterPoints = findLargestSaturatedCluster(rgb, width, height)
        if (clusterPoints.size >= 24) {
            val rayBoundaryPoints = raycastToDarkFramePoints(rgb, width, height, clusterPoints)
            val oobbList = listOfNotNull(
                computeMinimumAreaOrientedBox(clusterPoints, width, height),
                if (rayBoundaryPoints.size >= 24) computeMinimumAreaOrientedBox(rayBoundaryPoints, width, height) else null
            )
            for (oobb in oobbList) {
                // Dark-border snapped perspective quad inside the white quiet zone
                refineQuadToDarkBorder(rgb, width, height, oobb)?.let { refined ->
                    quads.add(refined)
                    quads.add(insetQuad(refined, 0.025f))
                }
                // Also try dark-border snap starting from slightly expanded box when outer edge cells are dark/white
                refineQuadToDarkBorder(rgb, width, height, expandQuad(oobb, 0.08f))?.let { refined ->
                    quads.add(refined)
                    quads.add(insetQuad(refined, 0.025f))
                }
                // Check if bottom RGBW strip slightly merged into the cluster; split square top vs full
                val topLen = dist(oobb.tl, oobb.tr)
                val sideLen = dist(oobb.tl, oobb.bl)
                if (sideLen > topLen * 1.08f) {
                    val ratio = (topLen / sideLen).coerceIn(0.68f, 0.94f)
                    val trimBot = OptiBeamGridQuad(
                        tl = oobb.tl,
                        tr = oobb.tr,
                        br = lerp(oobb.tr, oobb.br, ratio),
                        bl = lerp(oobb.tl, oobb.bl, ratio)
                    )
                    refineQuadToDarkBorder(rgb, width, height, trimBot)?.let {
                        quads.add(it)
                        quads.add(insetQuad(it, 0.025f))
                    }
                    quads.add(trimBot)
                    val trimTop = OptiBeamGridQuad(
                        tl = lerp(oobb.tl, oobb.bl, 1f - ratio),
                        tr = lerp(oobb.tr, oobb.br, 1f - ratio),
                        br = oobb.br,
                        bl = oobb.bl
                    )
                    refineQuadToDarkBorder(rgb, width, height, trimTop)?.let {
                        quads.add(it)
                        quads.add(insetQuad(it, 0.025f))
                    }
                    quads.add(trimTop)
                    // Also test extending topLen outward to match sideLen when a column had B/W cells
                    val extCol = (sideLen / topLen).coerceIn(1.05f, 1.65f)
                    val extRight = OptiBeamGridQuad(
                        tl = oobb.tl,
                        tr = lerp(oobb.tl, oobb.tr, extCol),
                        br = lerp(oobb.bl, oobb.br, extCol),
                        bl = oobb.bl
                    )
                    refineQuadToDarkBorder(rgb, width, height, extRight)?.let { quads.add(it) }
                    quads.add(extRight)
                    val extLeft = OptiBeamGridQuad(
                        tl = lerp(oobb.tr, oobb.tl, extCol),
                        tr = oobb.tr,
                        br = oobb.br,
                        bl = lerp(oobb.br, oobb.bl, extCol)
                    )
                    refineQuadToDarkBorder(rgb, width, height, extLeft)?.let { quads.add(it) }
                    quads.add(extLeft)
                } else if (topLen > sideLen * 1.08f) {
                    val ratio = (sideLen / topLen).coerceIn(0.68f, 0.94f)
                    val trimRight = OptiBeamGridQuad(
                        tl = oobb.tl,
                        tr = lerp(oobb.tl, oobb.tr, ratio),
                        br = lerp(oobb.bl, oobb.br, ratio),
                        bl = oobb.bl
                    )
                    refineQuadToDarkBorder(rgb, width, height, trimRight)?.let {
                        quads.add(it)
                        quads.add(insetQuad(it, 0.025f))
                    }
                    quads.add(trimRight)
                    val trimLeft = OptiBeamGridQuad(
                        tl = lerp(oobb.tl, oobb.tr, 1f - ratio),
                        tr = oobb.tr,
                        br = oobb.br,
                        bl = lerp(oobb.bl, oobb.br, 1f - ratio)
                    )
                    refineQuadToDarkBorder(rgb, width, height, trimLeft)?.let {
                        quads.add(it)
                        quads.add(insetQuad(it, 0.025f))
                    }
                    quads.add(trimLeft)
                    // Also test extending sideLen downward or upward to match topLen when rows 5-7/0-2 had B/W cells
                    val extRow = (topLen / sideLen).coerceIn(1.05f, 1.65f)
                    val extDown = OptiBeamGridQuad(
                        tl = oobb.tl,
                        tr = oobb.tr,
                        br = lerp(oobb.tr, oobb.br, extRow),
                        bl = lerp(oobb.tl, oobb.bl, extRow)
                    )
                    refineQuadToDarkBorder(rgb, width, height, extDown)?.let { quads.add(it) }
                    quads.add(extDown)
                    val extUp = OptiBeamGridQuad(
                        tl = lerp(oobb.bl, oobb.tl, extRow),
                        tr = lerp(oobb.br, oobb.tr, extRow),
                        br = oobb.br,
                        bl = oobb.bl
                    )
                    refineQuadToDarkBorder(rgb, width, height, extUp)?.let { quads.add(it) }
                    quads.add(extUp)
                }
                quads.add(oobb)
                quads.add(insetQuad(oobb, 0.025f))
                quads.add(expandQuad(oobb, 0.05f))
            }
        }

        // 2. Centered fallback crops (when filling scanner frame or dark/glare edges)
        val minDim = min(width, height).toFloat()
        val cx = width * 0.5f
        val cy = height * 0.5f
        for (frac in floatArrayOf(0.58f, 0.68f, 0.45f, 0.80f)) {
            val half = (minDim * frac) * 0.5f
            quads.add(
                OptiBeamGridQuad(
                    tl = QuadPoint(cx - half, cy - half),
                    tr = QuadPoint(cx + half, cy - half),
                    br = QuadPoint(cx + half, cy + half),
                    bl = QuadPoint(cx - half, cy + half)
                )
            )
        }
        return quads
    }

    private fun findLargestSaturatedCluster(
        rgb: IntArray,
        width: Int,
        height: Int
    ): IntArray {
        val step = if (max(width, height) > 260) 2 else 1
        val gw = (width + step - 1) / step
        val gh = (height + step - 1) / step
        val satMask = BooleanArray(gw * gh)

        for (gy in 0 until gh) {
            val py = min(height - 1, gy * step)
            val rowOff = py * width
            for (gx in 0 until gw) {
                val px = min(width - 1, gx * step)
                val c = rgb[rowOff + px]
                val r = (c ushr 16) and 0xFF
                val g = (c ushr 8) and 0xFF
                val b = c and 0xFF
                val mx = max(r, max(g, b))
                val mn = min(r, min(g, b))
                if ((mx - mn) >= 38 && mx >= 65) {
                    satMask[gy * gw + gx] = true
                }
            }
        }

        // 1-cell morphological dilation bridges black/white interior tiles of the 8x8 grid
        val bridged = BooleanArray(gw * gh)
        val radius = max(1, min(gw, gh) / 36)
        for (gy in 0 until gh) {
            for (gx in 0 until gw) {
                if (!satMask[gy * gw + gx]) continue
                val y0 = max(0, gy - radius)
                val y1 = min(gh - 1, gy + radius)
                val x0 = max(0, gx - radius)
                val x1 = min(gw - 1, gx + radius)
                for (yy in y0..y1) {
                    val off = yy * gw
                    for (xx in x0..x1) {
                        bridged[off + xx] = true
                    }
                }
            }
        }

        // BFS for largest connected component
        val visited = BooleanArray(gw * gh)
        val queue = IntArray(gw * gh)
        var bestComponent = IntArray(0)

        for (i in bridged.indices) {
            if (!bridged[i] || visited[i]) continue
            var head = 0
            var tail = 0
            queue[tail++] = i
            visited[i] = true
            while (head < tail) {
                val cur = queue[head++]
                val cx = cur % gw
                val cy = cur / gw
                if (cx > 0 && bridged[cur - 1] && !visited[cur - 1]) {
                    visited[cur - 1] = true
                    queue[tail++] = cur - 1
                }
                if (cx + 1 < gw && bridged[cur + 1] && !visited[cur + 1]) {
                    visited[cur + 1] = true
                    queue[tail++] = cur + 1
                }
                if (cy > 0 && bridged[cur - gw] && !visited[cur - gw]) {
                    visited[cur - gw] = true
                    queue[tail++] = cur - gw
                }
                if (cy + 1 < gh && bridged[cur + gw] && !visited[cur + gw]) {
                    visited[cur + gw] = true
                    queue[tail++] = cur + gw
                }
            }
            if (tail > bestComponent.size) {
                val satPts = ArrayList<Int>(tail)
                for (k in 0 until tail) {
                    val idx = queue[k]
                    if (satMask[idx]) {
                        val gx = idx % gw
                        val gy = idx / gw
                        satPts.add((min(height - 1, gy * step) shl 16) or min(width - 1, gx * step))
                    }
                }
                if (satPts.size >= 16) {
                    bestComponent = satPts.toIntArray()
                }
            }
        }
        return bestComponent
    }

    /**
     * Casts 72 radial rays from the saturation core centroid out to the enclosing dark square border
     * followed by the bright white quiet zone, restoring white/black edge cells (like [0][0]) at any angle.
     */
    private fun raycastToDarkFramePoints(
        rgb: IntArray,
        width: Int,
        height: Int,
        clusterPoints: IntArray
    ): IntArray {
        var sumX = 0L
        var sumY = 0L
        var minLum = 255
        var maxLum = 0
        for (p in clusterPoints) {
            val x = p and 0xFFFF
            val y = (p ushr 16) and 0xFFFF
            sumX += x
            sumY += y
            val c = rgb[y * width + x]
            val l = (3 * rOf(c) + 6 * gOf(c) + bOf(c)) / 10
            if (l < minLum) minLum = l
            if (l > maxLum) maxLum = l
        }
        val cx = sumX.toFloat() / clusterPoints.size
        val cy = sumY.toFloat() / clusterPoints.size

        // Estimate average radius from cluster spread
        var sumR = 0.0
        for (p in clusterPoints) {
            val x = (p and 0xFFFF).toFloat()
            val y = ((p ushr 16) and 0xFFFF).toFloat()
            sumR += hypot((x - cx).toDouble(), (y - cy).toDouble())
        }
        val avgR = (sumR / clusterPoints.size).toFloat().coerceAtLeast(10f)
        val minSearch = avgR * 0.72f
        val maxSearch = avgR * 1.95f

        val darkCut = minLum + ((255 - minLum) * 0.35f).toInt()
        val whiteCut = maxOf(155, maxLum - 60)

        val hits = ArrayList<Int>(72)
        for (deg in 0 until 360 step 5) {
            val rad = Math.toRadians(deg.toDouble())
            val dx = cos(rad).toFloat()
            val dy = sin(rad).toFloat()
            var d = minSearch
            var hitPoint = -1
            while (d <= maxSearch) {
                val px = cx + dx * d
                val py = cy + dy * d
                val xi = px.roundToInt()
                val yi = py.roundToInt()
                if (xi !in 2 until (width - 2) || yi !in 2 until (height - 2)) break
                val c = rgb[yi * width + xi]
                val lHere = (3 * rOf(c) + 6 * gOf(c) + bOf(c)) / 10
                if (lHere <= darkCut) {
                    val ox = (px + dx * 2.5f).roundToInt().coerceIn(0, width - 1)
                    val oy = (py + dy * 2.5f).roundToInt().coerceIn(0, height - 1)
                    val fx = (px + dx * 4.5f).roundToInt().coerceIn(0, width - 1)
                    val fy = (py + dy * 4.5f).roundToInt().coerceIn(0, height - 1)
                    val oc = rgb[oy * width + ox]
                    val fc = rgb[fy * width + fx]
                    val lOut = (3 * rOf(oc) + 6 * gOf(oc) + bOf(oc)) / 10
                    val lFar = (3 * rOf(fc) + 6 * gOf(fc) + bOf(fc)) / 10
                    val satOut = maxOf(rOf(oc), gOf(oc), bOf(oc)) - minOf(rOf(oc), gOf(oc), bOf(oc))
                    if (lOut >= whiteCut && lFar >= whiteCut && satOut <= 75) {
                        val inX = (px - dx * 1.2f).roundToInt().coerceIn(0, width - 1)
                        val inY = (py - dy * 1.2f).roundToInt().coerceIn(0, height - 1)
                        hitPoint = (inY shl 16) or inX
                        break
                    }
                }
                d += 0.9f
            }
            if (hitPoint != -1) {
                hits.add(hitPoint)
            }
        }
        return hits.toIntArray()
    }

    private fun computeMinimumAreaOrientedBox(
        packedPoints: IntArray,
        width: Int,
        height: Int
    ): OptiBeamGridQuad? {
        if (packedPoints.size < 16) return null
        val n = packedPoints.size
        // Sort/filter outliers by checking min area across 0..85 deg step 5 deg
        var bestArea = Float.MAX_VALUE
        var bestAngleRad = 0.0
        var bestUMin = 0f
        var bestUMax = 0f
        var bestVMin = 0f
        var bestVMax = 0f

        for (deg in 0 until 90 step 2) {
            val rad = Math.toRadians(deg.toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            var uMin = Float.MAX_VALUE
            var uMax = -Float.MAX_VALUE
            var vMin = Float.MAX_VALUE
            var vMax = -Float.MAX_VALUE
            for (k in 0 until n) {
                val p = packedPoints[k]
                val x = (p and 0xFFFF).toFloat()
                val y = ((p ushr 16) and 0xFFFF).toFloat()
                val u = x * cosA + y * sinA
                val v = -x * sinA + y * cosA
                if (u < uMin) uMin = u
                if (u > uMax) uMax = u
                if (v < vMin) vMin = v
                if (v > vMax) vMax = v
            }
            val spanU = uMax - uMin
            val spanV = vMax - vMin
            val area = spanU * spanV
            if (area > 16f && area < bestArea) {
                bestArea = area
                bestAngleRad = rad
                bestUMin = uMin
                bestUMax = uMax
                bestVMin = vMin
                bestVMax = vMax
            }
        }
        if (bestArea == Float.MAX_VALUE) return null

        val cosA = cos(bestAngleRad).toFloat()
        val sinA = sin(bestAngleRad).toFloat()
        fun toXY(u: Float, v: Float) = QuadPoint(
            x = (u * cosA - v * sinA).coerceIn(0f, (width - 1).toFloat()),
            y = (u * sinA + v * cosA).coerceIn(0f, (height - 1).toFloat())
        )
        return OptiBeamGridQuad(
            tl = toXY(bestUMin, bestVMin),
            tr = toXY(bestUMax, bestVMin),
            br = toXY(bestUMax, bestVMax),
            bl = toXY(bestUMin, bestVMax)
        )
    }

    /**
     * Searches outward/inward from the oriented box edges along two sub-segments per side
     * to snap tightly onto the dark square border (#0F172A) framing the 8x8 grid inside the white quiet zone.
     */
    private fun refineQuadToDarkBorder(
        rgb: IntArray,
        width: Int,
        height: Int,
        approx: OptiBeamGridQuad
    ): OptiBeamGridQuad? {
        fun lumAt(x: Float, y: Float): Int {
            val xi = x.roundToInt().coerceIn(0, width - 1)
            val yi = y.roundToInt().coerceIn(0, height - 1)
            val c = rgb[yi * width + xi]
            val r = (c ushr 16) and 0xFF
            val g = (c ushr 8) and 0xFF
            val b = c and 0xFF
            return (3 * r + 6 * g + b) / 10
        }

        // Compute adaptive local white and dark brightness inside/around the approximate quad
        var minLum = 255
        var maxLum = 0
        for (sy in 0..8) {
            val v = sy / 8f
            val left = lerp(approx.tl, approx.bl, v)
            val right = lerp(approx.tr, approx.br, v)
            for (sx in 0..8) {
                val pt = lerp(left, right, sx / 8f)
                val l = lumAt(pt.x, pt.y)
                if (l < minLum) minLum = l
                if (l > maxLum) maxLum = l
            }
        }
        val darkCutoff = minLum + ((maxLum - minLum) * 0.42f).toInt()
        val brightCutoff = minLum + ((maxLum - minLum) * 0.58f).toInt()
        if (maxLum - minLum < 30) return null

        // Helper: along an inward->outward scan line starting inside cell edge and moving outward
        // past the edge into the white quiet zone, return exact dark-border inner boundary t.
        fun scanEdgeTransition(innerStart: QuadPoint, edgePoint: QuadPoint): QuadPoint? {
            val dx = edgePoint.x - innerStart.x
            val dy = edgePoint.y - innerStart.y
            val len = hypot(dx.toDouble(), dy.toDouble()).toFloat()
            if (len < 4f) return null
            val nx = dx / len
            val ny = dy / len
            var bestDist = -1f
            var distPx = len * 0.72f
            val maxDistPx = len * 1.44f
            while (distPx <= maxDistPx) {
                val px = innerStart.x + nx * distPx
                val py = innerStart.y + ny * distPx
                if (px >= 1f && py >= 1f && px < width - 2 && py < height - 2) {
                    val lHere = lumAt(px, py)
                    val ox1 = (px + nx * 2.0f).roundToInt().coerceIn(0, width - 1)
                    val oy1 = (py + ny * 2.0f).roundToInt().coerceIn(0, height - 1)
                    val ox2 = (px + nx * 3.5f).roundToInt().coerceIn(0, width - 1)
                    val oy2 = (py + ny * 3.5f).roundToInt().coerceIn(0, height - 1)
                    val oc1 = rgb[oy1 * width + ox1]
                    val oc2 = rgb[oy2 * width + ox2]
                    val lOut = (3 * rOf(oc1) + 6 * gOf(oc1) + bOf(oc1)) / 10
                    val lOutFar = (3 * rOf(oc2) + 6 * gOf(oc2) + bOf(oc2)) / 10
                    val satOut = maxOf(rOf(oc1), gOf(oc1), bOf(oc1)) - minOf(rOf(oc1), gOf(oc1), bOf(oc1))
                    if (lHere <= darkCutoff && lOut >= brightCutoff && lOutFar >= brightCutoff && satOut <= 75) {
                        bestDist = distPx - 1.2f
                        break
                    }
                }
                distPx += 0.8f
            }
            if (bestDist < 0f) return null
            return QuadPoint(innerStart.x + nx * bestDist, innerStart.y + ny * bestDist)
        }

        fun fitSidePoints(pA: QuadPoint, pB: QuadPoint, oppA: QuadPoint, oppB: QuadPoint): Pair<QuadPoint, QuadPoint>? {
            val pts = ArrayList<QuadPoint>(5)
            for (f in floatArrayOf(0.22f, 0.36f, 0.50f, 0.64f, 0.78f)) {
                val edgePt = lerp(pA, pB, f)
                val innerPt = lerp(oppA, oppB, f)
                val midInner = lerp(innerPt, edgePt, 0.5f)
                scanEdgeTransition(midInner, edgePt)?.let { pts.add(it) }
            }
            if (pts.size < 2) return null
            val firstAvg = avgPoint(pts.take(pts.size / 2))
            val secondAvg = avgPoint(pts.drop(pts.size / 2))
            // Extend line through firstAvg and secondAvg back out to approximate corner spans
            return extrapolateLine(firstAvg, secondAvg, pA, pB)
        }

        val center = QuadPoint(
            (approx.tl.x + approx.tr.x + approx.br.x + approx.bl.x) * 0.25f,
            (approx.tl.y + approx.tr.y + approx.br.y + approx.bl.y) * 0.25f
        )
        val topLine = fitSidePoints(approx.tl, approx.tr, approx.bl, approx.br) ?: (approx.tl to approx.tr)
        val botLine = fitSidePoints(approx.bl, approx.br, approx.tl, approx.tr) ?: (approx.bl to approx.br)
        val leftLine = fitSidePoints(approx.tl, approx.bl, approx.tr, approx.br) ?: (approx.tl to approx.bl)
        val rightLine = fitSidePoints(approx.tr, approx.br, approx.tl, approx.bl) ?: (approx.tr to approx.br)

        val tl = intersectLines(topLine.first, topLine.second, leftLine.first, leftLine.second) ?: return null
        val tr = intersectLines(topLine.first, topLine.second, rightLine.first, rightLine.second) ?: return null
        val br = intersectLines(botLine.first, botLine.second, rightLine.first, rightLine.second) ?: return null
        val bl = intersectLines(botLine.first, botLine.second, leftLine.first, leftLine.second) ?: return null

        // Reject degenerate or wildly distorted intersections
        if (dist(tl, center) < 8f || dist(tr, center) < 8f || dist(br, center) < 8f || dist(bl, center) < 8f) {
            return null
        }
        return OptiBeamGridQuad(
            tl = clampPt(tl, width, height),
            tr = clampPt(tr, width, height),
            br = clampPt(br, width, height),
            bl = clampPt(bl, width, height)
        )
    }

    private fun sampleQuadTo8x8Rgb(
        rgb: IntArray,
        width: Int,
        height: Int,
        quad: OptiBeamGridQuad
    ): Array<IntArray> {
        val n = OptiBeamCodec.GRID_SIZE
        val grid = Array(n) { IntArray(n) }
        val stepU = 1f / n.toFloat()
        val stepV = 1f / n.toFloat()
        val offsets = floatArrayOf(-0.15f, 0f, 0.15f)

        for (r in 0 until n) {
            for (c in 0 until n) {
                var sumR = 0
                var sumG = 0
                var sumB = 0
                var count = 0
                for (dv in offsets) {
                    val v = (r + 0.5f + dv) * stepV
                    val left = lerp(quad.tl, quad.bl, v)
                    val right = lerp(quad.tr, quad.br, v)
                    for (du in offsets) {
                        val u = (c + 0.5f + du) * stepU
                        val pt = lerp(left, right, u)
                        val px = pt.x.roundToInt().coerceIn(0, width - 1)
                        val py = pt.y.roundToInt().coerceIn(0, height - 1)
                        val color = rgb[py * width + px]
                        sumR += (color ushr 16) and 0xFF
                        sumG += (color ushr 8) and 0xFF
                        sumB += color and 0xFF
                        count++
                    }
                }
                val avgR = (sumR / count).coerceIn(0, 255)
                val avgG = (sumG / count).coerceIn(0, 255)
                val avgB = (sumB / count).coerceIn(0, 255)
                grid[r][c] = (avgR shl 16) or (avgG shl 8) or avgB
            }
        }
        return grid
    }

    private fun tryDecodeAllOrientations(baseGrid: Array<IntArray>): OptiBeamFrameDecodeOutcome {
        val last = OptiBeamCodec.GRID_SIZE - 1
        // Score all 4 90-degree rotations by Row-0 Dark+RGBW calibration and [0][last]=C, [last][0]=M, [last][last]=Y corners
        data class RotCandidate(val rot: Int, val score: Int, val grid: Array<IntArray>)

        val scored = ArrayList<RotCandidate>(4)
        for (rot in 0 until 4) {
            val g = rotate8x8(baseGrid, rot)
            val s = scoreOrientation(g)
            scored.add(RotCandidate(rot, s, g))
        }
        scored.sortByDescending { it.score }

        var anyContrastOk = false
        var bestGainLabel = "Low contrast".toUiSentenceCase()

        // Try all 4 orientations ordered by calibration score (Row-0 check rejects noise in nanoseconds)
        for (candidate in scored) {
            val grid = candidate.grid
            val dark1 = grid[0][1]
            val dark2 = grid[0][6]
            val redCal = grid[0][2]
            val greenCal = grid[0][3]
            val blueCal = grid[0][4]
            val whiteCal = grid[0][5]
            val cyanCal = grid[0][last]
            val magCal = grid[last][0]
            val yelCal = grid[last][last]

            val darkR = (rOf(dark1) + rOf(dark2)) / 2
            val darkG = (gOf(dark1) + gOf(dark2)) / 2
            val darkB = (bOf(dark1) + bOf(dark2)) / 2

            val brightR = maxOf(rOf(redCal), rOf(whiteCal), rOf(magCal), rOf(yelCal))
            val brightG = maxOf(gOf(greenCal), gOf(whiteCal), gOf(cyanCal), gOf(yelCal))
            val brightB = maxOf(bOf(blueCal), bOf(whiteCal), bOf(cyanCal), bOf(magCal))

            val spanR = (brightR - darkR).coerceAtLeast(1)
            val spanG = (brightG - darkG).coerceAtLeast(1)
            val spanB = (brightB - darkB).coerceAtLeast(1)
            val gainLabel = "R:${"%.2f".format(255.0 / spanR)}x G:${"%.2f".format(255.0 / spanG)}x B:${"%.2f".format(255.0 / spanB)}x"
            val contrastOk = (brightR - darkR >= 24) && (brightG - darkG >= 24) && (brightB - darkB >= 24)
            if (!contrastOk) continue

            anyContrastOk = true
            bestGainLabel = gainLabel.toUiSentenceCase()

            // Verify Row-0 RGB calibration cells truly reflect R, G, B dominance so random noise won't pass
            val row0Sane = rOf(redCal) > gOf(redCal) && rOf(redCal) > bOf(redCal) &&
                gOf(greenCal) > rOf(greenCal) && gOf(greenCal) > bOf(greenCal) &&
                bOf(blueCal) > rOf(blueCal) && bOf(blueCal) > gOf(blueCal)
            if (!row0Sane) continue

            for (bias in floatArrayOf(0.50f, 0.42f, 0.58f)) {
                val threshR = (darkR + spanR * bias).roundToInt()
                val threshG = (darkG + spanG * bias).roundToInt()
                val threshB = (darkB + spanB * bias).roundToInt()
                val decoded = OptiBeamCodec.decode8x8RgbToFrameBytes(grid, threshR, threshG, threshB)
                if (decoded != null) {
                    val idx = decoded[0].toInt() and 0xFF
                    val total = decoded[1].toInt() and 0xFF
                    if (total in 1..255 && idx < total) {
                        return OptiBeamFrameDecodeOutcome(
                            frameBytes = decoded,
                            rgbwGainLabel = bestGainLabel,
                            contrastOk = true,
                            calibrationStatus = "Rgbw calibrated — crc-16 matched".toUiSentenceCase()
                        )
                    }
                }
            }
        }

        return OptiBeamFrameDecodeOutcome(
            frameBytes = null,
            rgbwGainLabel = bestGainLabel,
            contrastOk = anyContrastOk,
            calibrationStatus = "Scanning 8x8 optibeam lattice".toUiSentenceCase()
        )
    }

    private fun scoreOrientation(grid: Array<IntArray>): Int {
        val last = OptiBeamCodec.GRID_SIZE - 1
        var score = 0
        // Row-0: [0][1]=Dark, [0][2]=Red, [0][3]=Green, [0][4]=Blue, [0][5]=White, [0][6]=Dark, [0][last]=Cyan
        score += rOf(grid[0][2]) - max(gOf(grid[0][2]), bOf(grid[0][2]))
        score += gOf(grid[0][3]) - max(rOf(grid[0][3]), bOf(grid[0][3]))
        score += bOf(grid[0][4]) - max(rOf(grid[0][4]), gOf(grid[0][4]))
        val whiteMin = min(rOf(grid[0][5]), min(gOf(grid[0][5]), bOf(grid[0][5])))
        val darkMax = max(max(rOf(grid[0][1]), gOf(grid[0][1])), bOf(grid[0][1])) +
            max(max(rOf(grid[0][6]), gOf(grid[0][6])), bOf(grid[0][6]))
        score += whiteMin * 2 - darkMax
        // Corner anchors: [0][last]=Cyan, [last][0]=Magenta, [last][last]=Yellow
        score += (gOf(grid[0][last]) + bOf(grid[0][last])) / 2 - rOf(grid[0][last])
        score += (rOf(grid[last][0]) + bOf(grid[last][0])) / 2 - gOf(grid[last][0])
        score += (rOf(grid[last][last]) + gOf(grid[last][last])) / 2 - bOf(grid[last][last])
        return score
    }

    private fun rotate8x8(src: Array<IntArray>, timesClockwise: Int): Array<IntArray> {
        val n = src.size
        val last = n - 1
        if (timesClockwise % 4 == 0) return src
        val out = Array(n) { IntArray(n) }
        for (r in 0 until n) {
            for (c in 0 until n) {
                when (timesClockwise % 4) {
                    1 -> out[c][last - r] = src[r][c]
                    2 -> out[last - r][last - c] = src[r][c]
                    3 -> out[last - c][r] = src[r][c]
                }
            }
        }
        return out
    }

    private fun rOf(rgb: Int): Int = (rgb ushr 16) and 0xFF
    private fun gOf(rgb: Int): Int = (rgb ushr 8) and 0xFF
    private fun bOf(rgb: Int): Int = rgb and 0xFF

    private fun lerp(a: QuadPoint, b: QuadPoint, t: Float): QuadPoint =
        QuadPoint(a.x + (b.x - a.x) * t, a.y + (b.y - a.y) * t)

    private fun dist(a: QuadPoint, b: QuadPoint): Float =
        hypot((b.x - a.x).toDouble(), (b.y - a.y).toDouble()).toFloat()

    private fun insetQuad(q: OptiBeamGridQuad, f: Float): OptiBeamGridQuad {
        val c = QuadPoint(
            (q.tl.x + q.tr.x + q.br.x + q.bl.x) * 0.25f,
            (q.tl.y + q.tr.y + q.br.y + q.bl.y) * 0.25f
        )
        return OptiBeamGridQuad(
            tl = lerp(q.tl, c, f),
            tr = lerp(q.tr, c, f),
            br = lerp(q.br, c, f),
            bl = lerp(q.bl, c, f)
        )
    }

    private fun expandQuad(q: OptiBeamGridQuad, f: Float): OptiBeamGridQuad = insetQuad(q, -f)

    private fun avgPoint(pts: List<QuadPoint>): QuadPoint =
        QuadPoint(pts.map { it.x }.average().toFloat(), pts.map { it.y }.average().toFloat())

    private fun clampPt(p: QuadPoint, width: Int, height: Int): QuadPoint =
        QuadPoint(p.x.coerceIn(0f, (width - 1).toFloat()), p.y.coerceIn(0f, (height - 1).toFloat()))

    private fun extrapolateLine(p1: QuadPoint, p2: QuadPoint, spanA: QuadPoint, spanB: QuadPoint): Pair<QuadPoint, QuadPoint> {
        val dx = p2.x - p1.x
        val dy = p2.y - p1.y
        val lenSq = dx * dx + dy * dy
        if (lenSq < 1e-3f) return spanA to spanB
        val tA = ((spanA.x - p1.x) * dx + (spanA.y - p1.y) * dy) / lenSq
        val tB = ((spanB.x - p1.x) * dx + (spanB.y - p1.y) * dy) / lenSq
        return QuadPoint(p1.x + dx * tA, p1.y + dy * tA) to QuadPoint(p1.x + dx * tB, p1.y + dy * tB)
    }

    private fun intersectLines(p1: QuadPoint, p2: QuadPoint, p3: QuadPoint, p4: QuadPoint): QuadPoint? {
        val a1 = p2.y - p1.y
        val b1 = p1.x - p2.x
        val c1 = a1 * p1.x + b1 * p1.y

        val a2 = p4.y - p3.y
        val b2 = p3.x - p4.x
        val c2 = a2 * p3.x + b2 * p3.y

        val det = a1 * b2 - a2 * b1
        if (abs(det) < 1e-3f) return null
        return QuadPoint((b2 * c1 - b1 * c2) / det, (a1 * c2 - a2 * c1) / det)
    }
}
