package it.artlens.mobile.recognition

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.Core
import org.opencv.core.CvType
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * How good a photo is. It is only advice: a bad photo can still be enough for the edge.
 *
 * @property sharpness from 0 to 1, high is sharp. Null when the photo has no edges to judge, like a wall.
 * @property light from 0 to 255, brightness reached by the brightest 5% of the photo.
 */
data class PhotoQuality(val sharpness: Float?, val light: Int) {
    enum class Problem { TOO_DARK, BLURRED }

    /** In the dark the sharpness is only noise, so the light comes first. */
    val problem: Problem?
        get() = when {
            light < MIN_LIGHT -> Problem.TOO_DARK
            sharpness != null && sharpness < MIN_SHARPNESS -> Problem.BLURRED
            else -> null
        }

    companion object {
        /** PROVISIONAL, see README. Chosen with photos spoiled by a program and with 38 shots of one phone, indoors. */
        const val MIN_SHARPNESS = 0.50f
        const val MIN_LIGHT = 38
    }
}

/**
 * Sharpness: the photo is blurred again and we look at how much the edges change. A sharp photo changes a lot, a blurred
 * one very little. Unlike the usual variance of the Laplacian, it does not depend on the contrast of the subject.
 *
 * Light: not the average, or every good photo of a monument at night would be refused for its black sky.
 *
 * @param photo output of [decodeReduced].
 */
fun measureQuality(photo: Bitmap): PhotoQuality {
    val rgba = Mat()
    val gray = Mat()
    val small = Mat()
    val pixels = Mat()
    try {
        Utils.bitmapToMat(photo, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val longest = max(gray.cols(), gray.rows())
        // The result depends on the size, so it is always the same. Enlarging would look like blur.
        val target = min(longest, MEASURED_SIDE)
        val size = Size(scaledSide(gray.cols(), longest, target).toDouble(), scaledSide(gray.rows(), longest, target).toDouble())
        Imgproc.resize(gray, small, size, 0.0, 0.0, Imgproc.INTER_AREA)
        small.convertTo(pixels, CvType.CV_32F)
        // A shaken photo loses only the edges across the movement: the worst direction counts.
        val sharpness = Direction.entries.mapNotNull { sharpness(pixels, it) }.minOrNull()
        return PhotoQuality(sharpness, light(small))
    } finally {
        listOf(rgba, gray, small, pixels).forEach { it.release() }
    }
}

/** From a pixel to the one compared with it. */
private enum class Direction(val x: Int, val y: Int) { HORIZONTAL(1, 0), VERTICAL(0, 1), DOWN(1, 1), UP(1, -1) }

/** Part of the edges that disappears with another blur, along one direction. Null without edges. */
private fun sharpness(pixels: Mat, direction: Direction): Float? {
    val blurred = Mat()
    val edges = Mat()
    val blurredEdges = Mat()
    val lost = Mat()
    val line = line(direction)
    try {
        Imgproc.filter2D(pixels, blurred, -1, line)
        differences(pixels, edges, direction)
        differences(blurred, blurredEdges, direction)
        val total = Core.sumElems(edges).`val`[0]
        if (total < MIN_EDGE * edges.total()) return null
        Core.subtract(edges, blurredEdges, lost)
        Imgproc.threshold(lost, lost, 0.0, 0.0, Imgproc.THRESH_TOZERO)
        return (Core.sumElems(lost).`val`[0] / total).toFloat()
    } finally {
        listOf(blurred, edges, blurredEdges, lost, line).forEach { it.release() }
    }
}

/** Blur of about 9 pixels in every direction: a diagonal step is longer. */
private fun line(direction: Direction): Mat {
    val length = if (direction.x != 0 && direction.y != 0) 7 else 9
    val center = length / 2
    val line = Mat.zeros(length, length, CvType.CV_32F)
    for (step in -center..center) line.put(center + step * direction.y, center + step * direction.x, 1.0 / length)
    return line
}

/** Between each pixel and the next one. */
private fun differences(image: Mat, output: Mat, direction: Direction) {
    val columns = image.cols() - direction.x
    val rows = image.rows() - abs(direction.y)
    val y = max(0, -direction.y)
    val first = image.submat(y, y + rows, 0, columns)
    val second = image.submat(y + direction.y, y + direction.y + rows, direction.x, direction.x + columns)
    Core.absdiff(first, second, output)
    first.release()
    second.release()
}

private fun light(gray: Mat): Int {
    val values = ByteArray(gray.total().toInt())
    gray.get(0, 0, values)
    val counts = IntArray(256)
    values.forEach { counts[it.toInt() and 0xFF]++ }
    var brighter = 0
    for (level in 255 downTo 0) {
        brighter += counts[level]
        if (brighter >= values.size * BRIGHT_PART) return level
    }
    return 0
}

private const val MEASURED_SIDE = 512
private const val BRIGHT_PART = 0.05

/** Average difference between close pixels, in levels of gray. Under this there is only noise. */
private const val MIN_EDGE = 0.2
