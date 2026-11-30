package com.selfcheck.app

import kotlin.math.abs

/**
 * 평면 투영 변환(호모그래피): 비스듬히 찍힌 사각형(카메라에 비친 체스판 네 모서리) 안의 점을
 * 반듯한 좌표계(또는 그 반대)로 옮깁니다. 순수 수학이고 안드로이드·OpenCV API 를 쓰지 않아서
 * 시험하기 쉽습니다(JVM 에서 쓸 수 있는 OpenCV 로 같은 입력에 같은 답이 나오는지 대조했습니다).
 */
class Homography private constructor(private val h: DoubleArray) {
    /** (x,y) 를 이 변환으로 보낸 점 */
    fun apply(p: Pair<Double, Double>): Pair<Double, Double> {
        val (x, y) = p
        val w = h[6] * x + h[7] * y + h[8]
        return Pair((h[0] * x + h[1] * y + h[2]) / w, (h[3] * x + h[4] * y + h[5]) / w)
    }

    /** 거꾸로 가는 변환 (3x3 역행렬) */
    fun inverse(): Homography {
        val m = arrayOf(doubleArrayOf(h[0], h[1], h[2]), doubleArrayOf(h[3], h[4], h[5]), doubleArrayOf(h[6], h[7], h[8]))
        val inv = invert3x3(m)
        val scale = inv[2][2]
        return Homography(DoubleArray(9) { inv[it / 3][it % 3] / scale })
    }

    companion object {
        /** src 의 4점을 dst 의 4점으로 보내는 변환 (표준 4점 대응 DLT, 닫힌 해) */
        fun fromQuad(src: List<Pair<Double, Double>>, dst: List<Pair<Double, Double>>): Homography {
            require(src.size == 4 && dst.size == 4) { "모서리 4점씩 필요해요" }
            val a = Array(8) { DoubleArray(9) }
            for (i in 0 until 4) {
                val (x, y) = src[i]; val (u, v) = dst[i]
                a[2 * i] = doubleArrayOf(x, y, 1.0, 0.0, 0.0, 0.0, -x * u, -y * u, u)
                a[2 * i + 1] = doubleArrayOf(0.0, 0.0, 0.0, x, y, 1.0, -x * v, -y * v, v)
            }
            val sol = solveLinear(a) ?: throw IllegalArgumentException("네 점이 일직선에 가까워서 변환을 만들 수 없어요")
            return Homography(doubleArrayOf(sol[0], sol[1], sol[2], sol[3], sol[4], sol[5], sol[6], sol[7], 1.0))
        }
    }
}

/** a 는 n행 × (n+1)열(마지막 열이 우변)인 선형계. 가우스 소거(부분 피벗)로 풀고, 특이하면 null */
internal fun solveLinear(aIn: Array<DoubleArray>): DoubleArray? {
    val n = aIn.size
    val a = Array(n) { aIn[it].copyOf() }
    for (col in 0 until n) {
        var piv = col
        for (r in col + 1 until n) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
        if (abs(a[piv][col]) < 1e-10) return null
        val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
        val pv = a[col][col]
        for (c in col..n) a[col][c] /= pv
        for (r in 0 until n) {
            if (r == col) continue
            val f = a[r][col]
            if (f == 0.0) continue
            for (c in col..n) a[r][c] -= f * a[col][c]
        }
    }
    return DoubleArray(n) { a[it][n] }
}

internal fun invert3x3(m: Array<DoubleArray>): Array<DoubleArray> {
    val det = m[0][0] * (m[1][1] * m[2][2] - m[1][2] * m[2][1]) - m[0][1] * (m[1][0] * m[2][2] - m[1][2] * m[2][0]) + m[0][2] * (m[1][0] * m[2][1] - m[1][1] * m[2][0])
    require(abs(det) > 1e-10) { "역행렬을 구할 수 없어요 (세 점 이상이 한 줄에 있어요)" }
    val inv = Array(3) { DoubleArray(3) }
    inv[0][0] = (m[1][1] * m[2][2] - m[1][2] * m[2][1]) / det
    inv[0][1] = (m[0][2] * m[2][1] - m[0][1] * m[2][2]) / det
    inv[0][2] = (m[0][1] * m[1][2] - m[0][2] * m[1][1]) / det
    inv[1][0] = (m[1][2] * m[2][0] - m[1][0] * m[2][2]) / det
    inv[1][1] = (m[0][0] * m[2][2] - m[0][2] * m[2][0]) / det
    inv[1][2] = (m[0][2] * m[1][0] - m[0][0] * m[1][2]) / det
    inv[2][0] = (m[1][0] * m[2][1] - m[1][1] * m[2][0]) / det
    inv[2][1] = (m[0][1] * m[2][0] - m[0][0] * m[2][1]) / det
    inv[2][2] = (m[0][0] * m[1][1] - m[0][1] * m[1][0]) / det
    return inv
}
