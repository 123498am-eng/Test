package com.selfcheck.app

import org.junit.Assert.assertEquals
import org.junit.BeforeClass
import org.junit.Test
import org.opencv.core.Mat
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Point
import org.opencv.imgproc.Imgproc

/**
 * Homography(직접 구현한 4점 투영 변환)를 실제 OpenCV(JVM 용, org.openpnp:opencv)의
 * `getPerspectiveTransform`/`perspectiveTransform` 과 같은 입력으로 돌려 대조합니다.
 */
class HomographyTest {
    companion object {
        @BeforeClass @JvmStatic fun load() { nu.pattern.OpenCV.loadLocally() }
    }

    private fun near(expected: Pair<Double, Double>, actual: Pair<Double, Double>, eps: Double = 1e-6) {
        assertEquals(expected.first, actual.first, eps); assertEquals(expected.second, actual.second, eps)
    }

    /** OpenCV 로 src→dst 투영 변환을 구하고, pts 각각을 변환한 좌표를 돌려줌 (우리 구현과 대조할 "정답") */
    private fun opencvTransform(src: List<Pair<Double, Double>>, dst: List<Pair<Double, Double>>, pts: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        val srcMat = MatOfPoint2f(*src.map { Point(it.first, it.second) }.toTypedArray())
        val dstMat = MatOfPoint2f(*dst.map { Point(it.first, it.second) }.toTypedArray())
        val m = Imgproc.getPerspectiveTransform(srcMat, dstMat)
        val ptsMat = MatOfPoint2f(*pts.map { Point(it.first, it.second) }.toTypedArray())
        val outMat = MatOfPoint2f()
        org.opencv.core.Core.perspectiveTransform(ptsMat, outMat, m)
        val out = outMat.toArray()
        srcMat.release(); dstMat.release(); m.release(); ptsMat.release(); outMat.release()
        return out.map { Pair(it.x, it.y) }
    }

    private val sampleGrid = (0..8).flatMap { gx -> (0..8).map { gy -> Pair(gx.toDouble(), gy.toDouble()) } } +
        listOf(Pair(2.3, 5.7), Pair(0.1, 7.9), Pair(7.9, 0.1), Pair(4.0, 4.0))

    @Test fun matchesOpenCvForAnAffineCase() {
        val src = listOf(Pair(0.0, 0.0), Pair(8.0, 0.0), Pair(8.0, 8.0), Pair(0.0, 8.0))
        val dst = listOf(Pair(10.0, 20.0), Pair(410.0, 20.0), Pair(410.0, 420.0), Pair(10.0, 420.0)) // 순수 확대+평행이동
        val h = Homography.fromQuad(src, dst)
        val expect = opencvTransform(src, dst, sampleGrid)
        for (i in sampleGrid.indices) near(expect[i], h.apply(sampleGrid[i]), 1e-6)
    }

    @Test fun matchesOpenCvForARealPerspectiveQuad() {
        // 카메라를 비스듬히 들고 찍은 듯한, 네 변 길이가 다 다른 사각형 (먼 쪽이 좁아 보이는 원근)
        val dst = listOf(Pair(0.0, 0.0), Pair(8.0, 0.0), Pair(8.0, 8.0), Pair(0.0, 8.0)) // 그리드 좌표
        val src = listOf(Pair(60.0, 760.0), Pair(900.0, 820.0), Pair(760.0, 120.0), Pair(140.0, 90.0)) // 사진 속 네 모서리(픽셀)
        val h = Homography.fromQuad(src, dst)
        val expect = opencvTransform(src, dst, sampleGrid.map { Pair(it.first / 8 * 900, it.second / 8 * 800) } + src)
        val pts = sampleGrid.map { Pair(it.first / 8 * 900, it.second / 8 * 800) } + src
        for (i in pts.indices) near(expect[i], h.apply(pts[i]), 1e-4)
        // 네 모서리는 정확히 그리드의 네 모서리로 가야 함
        for (i in 0..3) near(dst[i], h.apply(src[i]), 1e-6)
    }

    @Test fun inverseUndoesTheForwardTransform() {
        val src = listOf(Pair(60.0, 760.0), Pair(900.0, 820.0), Pair(760.0, 120.0), Pair(140.0, 90.0))
        val dst = listOf(Pair(0.0, 0.0), Pair(8.0, 0.0), Pair(8.0, 8.0), Pair(0.0, 8.0))
        val h = Homography.fromQuad(src, dst)
        val back = h.inverse()
        for (p in sampleGrid) near(p, back.apply(h.apply(p)), 1e-6)
        for (i in 0..3) near(src[i], back.apply(dst[i]), 1e-6)
    }

    @Test fun boardCalibrationSquareCentersMatchHandComputedValuesForAStraightShot() {
        // 똑바로 위에서 내려다본 정사각형 사진(원근 없음): a1=왼쪽 아래, a8=왼쪽 위 (이미지 y 는 아래로 갈수록 커짐)
        val cal = BoardCalibration.fromCorners(Pair(0.0, 700.0), Pair(700.0, 700.0), Pair(700.0, 0.0), Pair(0.0, 0.0))
        near(Pair(43.75, 656.25), cal.squareCenter(0, 0))    // a1 칸 중심
        near(Pair(656.25, 43.75), cal.squareCenter(7, 7))    // h8 칸 중심
        near(Pair(306.25, 393.75), cal.squareCenter(3, 3))   // d4 칸 중심 (file=3 → d, rank=3 → 4)
    }
}
