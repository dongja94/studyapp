package com.studynote.app.camera

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.segmentation.Segmentation
import com.google.mlkit.vision.segmentation.selfie.SelfieSegmenterOptions
import kotlinx.coroutines.tasks.await
import java.nio.ByteOrder

/**
 * 칠판 사진에서 사람(선생님/학생)을 지우고 칠판 내용만 남긴다.
 *
 * 1) 같은 구도로 여러 장을 연속 촬영한다 (선생님은 움직이고 칠판은 고정).
 * 2) ML Kit 사람 분할로 각 사진의 사람 영역 마스크를 만든다 (가장자리는 여유 있게 확장).
 * 3) 픽셀마다 "사람이 아닌" 사진들의 값만 모아 중앙값을 취한다 → 다른 장에서 가려지지 않았던 칠판이 채워진다.
 * 4) 모든 장에서 가려졌던 부분은 주변 색으로 부드럽게 메운다 (push-pull 보간).
 */
class PersonRemover {
    private val segmenter = Segmentation.getClient(
        SelfieSegmenterOptions.Builder()
            .setDetectorMode(SelfieSegmenterOptions.SINGLE_IMAGE_MODE)
            .build()
    )

    data class Result(val bitmap: Bitmap, val personFound: Boolean, val unrecoveredRatio: Float)

    suspend fun process(frames: List<Bitmap>): Result {
        require(frames.isNotEmpty())
        val w = frames[0].width
        val h = frames[0].height
        val n = w * h
        val pixels = frames.filter { it.width == w && it.height == h }.map { bmp ->
            IntArray(n).also { bmp.getPixels(it, 0, w, 0, 0, w, h) }
        }
        val masks = frames.filter { it.width == w && it.height == h }.map { personMask(it) }
        val personFound = masks.any { m -> m.any { it } }

        val out = IntArray(n)
        val valid = BooleanArray(n)
        val rs = IntArray(pixels.size); val gs = IntArray(pixels.size); val bs = IntArray(pixels.size)
        var holes = 0
        for (i in 0 until n) {
            var k = 0
            for (f in pixels.indices) {
                if (!masks[f][i]) {
                    val c = pixels[f][i]
                    rs[k] = (c shr 16) and 0xFF; gs[k] = (c shr 8) and 0xFF; bs[k] = c and 0xFF
                    k++
                }
            }
            if (k == 0) { holes++; continue }
            valid[i] = true
            out[i] = if (k == 1) {
                (0xFF shl 24) or (rs[0] shl 16) or (gs[0] shl 8) or bs[0]
            } else {
                (0xFF shl 24) or (median(rs, k) shl 16) or (median(gs, k) shl 8) or median(bs, k)
            }
        }
        if (holes > 0) pushPullFill(out, valid, w, h)
        val result = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        return Result(result, personFound, holes.toFloat() / n)
    }

    /** 사람 영역 = true. 경계는 확장(dilate)해서 머리카락/그림자 잔상을 줄인다 */
    private suspend fun personMask(bmp: Bitmap): BooleanArray {
        val w = bmp.width; val h = bmp.height
        val mask = segmenter.process(InputImage.fromBitmap(bmp, 0)).await()
        val mw = mask.width; val mh = mask.height
        val buf = mask.buffer.order(ByteOrder.nativeOrder()).asFloatBuffer()
        val small = BooleanArray(mw * mh) { buf.get(it) > 0.35f }
        val dil = dilate(small, mw, mh, radius = maxOf(2, mw / 60))
        // 마스크 해상도 → 원본 해상도
        val out = BooleanArray(w * h)
        for (y in 0 until h) {
            val my = (y.toLong() * mh / h).toInt().coerceIn(0, mh - 1)
            for (x in 0 until w) {
                val mx = (x.toLong() * mw / w).toInt().coerceIn(0, mw - 1)
                out[y * w + x] = dil[my * mw + mx]
            }
        }
        return out
    }

    fun close() = segmenter.close()

    companion object {
        private fun median(a: IntArray, k: Int): Int {
            // k 는 최대 8 정도로 작으므로 삽입 정렬
            for (i in 1 until k) {
                val v = a[i]; var j = i - 1
                while (j >= 0 && a[j] > v) { a[j + 1] = a[j]; j-- }
                a[j + 1] = v
            }
            return a[k / 2]
        }

        fun dilate(src: BooleanArray, w: Int, h: Int, radius: Int): BooleanArray {
            val tmp = BooleanArray(src.size)
            // 가로 방향: 앞뒤로 radius 안에 true 가 있는지
            for (y in 0 until h) {
                var lastSeen = -10_000
                for (x in 0 until w) {
                    if (src[y * w + x]) lastSeen = x
                    if (x - lastSeen <= radius) tmp[y * w + x] = true
                }
                lastSeen = 10_000_000
                for (x in w - 1 downTo 0) {
                    if (src[y * w + x]) lastSeen = x
                    if (lastSeen - x <= radius) tmp[y * w + x] = true
                }
            }
            val out = BooleanArray(src.size)
            for (x in 0 until w) {
                var lastSeen = -10_000
                for (y in 0 until h) {
                    if (tmp[y * w + x]) lastSeen = y
                    if (y - lastSeen <= radius) out[y * w + x] = true
                }
                lastSeen = 10_000_000
                for (y in h - 1 downTo 0) {
                    if (tmp[y * w + x]) lastSeen = y
                    if (lastSeen - y <= radius) out[y * w + x] = true
                }
            }
            return out
        }

        /**
         * 구멍(valid=false)을 주변 색으로 메우는 push-pull 보간.
         * 해상도를 절반씩 줄이며 유효 픽셀 평균을 만들고(push), 다시 키우며 구멍만 채운다(pull).
         */
        fun pushPullFill(px: IntArray, valid: BooleanArray, w: Int, h: Int) {
            if (w <= 1 && h <= 1) return
            val cw = (w + 1) / 2; val ch = (h + 1) / 2
            val cpx = IntArray(cw * ch)
            val cvalid = BooleanArray(cw * ch)
            for (cy in 0 until ch) for (cx in 0 until cw) {
                var r = 0; var g = 0; var b = 0; var cnt = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val x = cx * 2 + dx; val y = cy * 2 + dy
                    if (x < w && y < h && valid[y * w + x]) {
                        val c = px[y * w + x]
                        r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF; cnt++
                    }
                }
                if (cnt > 0) {
                    cpx[cy * cw + cx] = (0xFF shl 24) or ((r / cnt) shl 16) or ((g / cnt) shl 8) or (b / cnt)
                    cvalid[cy * cw + cx] = true
                }
            }
            if (cvalid.any { !it } && cvalid.any { it } && (cw > 1 || ch > 1)) pushPullFill(cpx, cvalid, cw, ch)
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x
                if (!valid[i]) {
                    px[i] = cpx[(y / 2).coerceAtMost(ch - 1) * cw + (x / 2).coerceAtMost(cw - 1)]
                    valid[i] = true
                }
            }
        }
    }
}
