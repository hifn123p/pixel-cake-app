package com.hifn.pixelcake.core.ml

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 一张脸的 478 个关键点（批次 F，MediaPipe Face Landmarker / FaceMesh V2）。
 *
 * **坐标口径**：逐轴归一化（x 相对图宽、y 相对图高，0..1 为图内；模型外推时可略出界，
 * 不在此钳位 —— 区域算子按包围盒裁剪）。与 [FaceDetection] 的源图像素口径不同：
 * 关键点要跨预览（代理）/导出（全分辨率）/裁剪/旋转多套渲染帧，归一化是唯一
 * 不随分辨率漂移的表示；渲染时由算子按目标尺寸换算（同 [com.hifn.pixelcake.core.edit.NormalizedStroke] 口径）。
 *
 * [points] 长度恒 [POINT_COUNT]，下标即 MediaPipe 官方拓扑（468 脸网格 + 10 虹膜）。
 * 本文件只放**纯几何**（ROI、解码、区域、帧变换），零 Android 依赖，JVM 单测钉死；
 * 推理在 [LiteRtFaceLandmarkModel]，编排/缓存/降级在 [MlLandmarkProvider]。
 */
data class FaceLandmarks(
    val points: List<Pair<Float, Float>>,
    /** 存在概率 0..1（模型 presence logit 经 sigmoid；见 [FaceLandmarkDecode]）。 */
    val presence: Float
) {
    fun point(index: Int): Pair<Float, Float> = points[index]

    /** 脸宽（归一化 x 跨度，轮廓最外两点 234/454 的水平距；侧脸时偏小，调用方按需兜底）。 */
    val faceWidthNorm: Float
        get() = kotlin.math.abs(points[IDX_CHEEK_LEFT].first - points[IDX_CHEEK_RIGHT].first)

    companion object {
        const val POINT_COUNT = 478

        // —— 以下下标经官方拓扑 + 本地实测几何核对（批次 F：正脸样本上逐点验位置）——
        /** 鼻尖。 */
        const val IDX_NOSE_TIP = 1
        /** 鼻翼最外点（图左 / 图右）：瘦鼻的内收锚点。 */
        const val IDX_NOSE_WING_LEFT = 129
        const val IDX_NOSE_WING_RIGHT = 358
        /** 眼角：图左眼外/内、图右眼内/外。 */
        const val IDX_EYE_LEFT_OUTER = 33
        const val IDX_EYE_LEFT_INNER = 133
        const val IDX_EYE_RIGHT_INNER = 362
        const val IDX_EYE_RIGHT_OUTER = 263
        /** 虹膜中心（图左 / 图右）；其后各 4 个为虹膜边缘点。 */
        const val IDX_IRIS_LEFT_CENTER = 468
        const val IDX_IRIS_RIGHT_CENTER = 473
        /** 颧骨/脸轮廓最外点（图左 / 图右）。 */
        const val IDX_CHEEK_LEFT = 234
        const val IDX_CHEEK_RIGHT = 454
        /** 下巴尖 / 额头顶。 */
        const val IDX_CHIN = 152
        const val IDX_FOREHEAD = 10

        /** 下颌线轮廓点（图左耳下 → 下巴 → 图右耳下，沿脸轮廓）。 */
        val JAWLINE: IntArray = intArrayOf(
            58, 172, 136, 150, 149, 176, 148, 152, 377, 400, 378, 379, 365, 397, 288
        )

        /** 内唇轮廓（牙齿区外边界，闭合多边形）。 */
        val INNER_LIP: IntArray = intArrayOf(
            78, 191, 80, 81, 82, 13, 312, 311, 310, 415,
            308, 324, 318, 402, 317, 14, 87, 178, 88, 95
        )

        /** 外唇轮廓（闭合多边形）。 */
        val OUTER_LIP: IntArray = intArrayOf(
            61, 146, 91, 181, 84, 17, 314, 405, 321, 375,
            291, 409, 270, 269, 267, 0, 37, 39, 40, 185
        )
    }
}

/**
 * 关键点模型的裁剪 ROI（源图像素坐标，正方形，可越出图界 —— 越界部分由调用方补黑）。
 *
 * MediaPipe 官方管线：检测框放大 1.5 倍（每边 +25%）后取方裁剪喂 256×256。
 * 本地实测（批次 F）：整幅直喂正脸 presence logit ≈2.1，1.5× 裁剪后 ≈10.8，
 * 裁剪口径对置信与点位精度都是决定性的，不能省。
 */
data class LandmarkRoi(val cx: Float, val cy: Float, val side: Float) {
    val left: Float get() = cx - side * 0.5f
    val top: Float get() = cy - side * 0.5f

    companion object {
        /** 检测框 → ROI：边长 = max(宽,高) × [EXPANSION]，中心 = 框中心。 */
        fun fromFaceBox(xmin: Float, ymin: Float, xmax: Float, ymax: Float): LandmarkRoi {
            val side = max(xmax - xmin, ymax - ymin) * EXPANSION
            return LandmarkRoi((xmin + xmax) * 0.5f, (ymin + ymax) * 0.5f, side)
        }

        const val EXPANSION = 1.5f
    }
}

/**
 * 模型原始输出 → [FaceLandmarks] 的纯解码。
 *
 * 模型契约（批次 F 本地实测 + 模型内嵌 metadata）：
 * - 输入 `float32 [1,256,256,3]` RGB，归一化 mean=0/std=255（即 [0,1]）；
 * - 输出 landmarks `[1,1,1,1434]` = 478×(x,y,z)，x/y 为 **256 裁剪图内的像素坐标**
 *   （不是归一化；z 为相对深度，本批不用）；
 * - 输出 presence `[1,1,1,1]` 为 **logit**（正脸 1.5× 裁剪实测 ≈10.8，空白图 ≈-14），
 *   sigmoid 后才是概率；tongue_out `[1,1]` 本批忽略。
 */
object FaceLandmarkDecode {

    const val MODEL_SIDE = 256
    const val RAW_SIZE = FaceLandmarks.POINT_COUNT * 3

    /** presence 概率门槛：低于它视为这张裁剪里没有可信的脸，整脸丢弃（不猜点位）。 */
    const val MIN_PRESENCE = 0.5f

    fun sigmoid(logit: Float): Float =
        if (logit >= 0f) 1f / (1f + exp(-logit)) else exp(logit) / (1f + exp(logit))

    /**
     * 解码一张脸。任一条件不满足返回 `null`（调用方按「这张脸无关键点」降级，不抛异常）：
     * 原始数组长度不足、presence 低于 [MIN_PRESENCE]、ROI/源图尺寸非法、点位含 NaN。
     *
     * @param raw 1434 个 float（x,y,z 交错，x/y 为裁剪图素坐标）
     * @param roi 本次裁剪在源图中的位置（源图像素）
     * @param srcW 源图宽（归一化分母）
     * @param srcH 源图高
     */
    fun decode(
        raw: FloatArray,
        presenceLogit: Float,
        roi: LandmarkRoi,
        srcW: Int,
        srcH: Int
    ): FaceLandmarks? {
        if (raw.size < RAW_SIZE || srcW <= 0 || srcH <= 0 || roi.side <= 0f) return null
        val presence = sigmoid(presenceLogit)
        if (presence < MIN_PRESENCE) return null
        val scale = roi.side / MODEL_SIDE
        val points = ArrayList<Pair<Float, Float>>(FaceLandmarks.POINT_COUNT)
        for (i in 0 until FaceLandmarks.POINT_COUNT) {
            val x = raw[i * 3]
            val y = raw[i * 3 + 1]
            if (x.isNaN() || y.isNaN()) return null
            points.add(
                ((roi.left + x * scale) / srcW) to ((roi.top + y * scale) / srcH)
            )
        }
        return FaceLandmarks(points, presence)
    }
}

/**
 * 关键点的帧变换（纯函数）：检测帧归一化坐标 → 渲染帧归一化坐标。
 *
 * 预览渲染帧与检测帧同向同幅时恒等；导出有两类差异必须显式映射，
 * 否则关键点算子会落在错误位置（与液化锚点 Q5 映射同一类问题）：
 * - RAW 导出在**未旋转**帧渲染，检测在旋转后（预览）帧 ⇒ [rotatedToUnrotated]；
 * - 裁剪后渲染帧只是原帧的窗口 ⇒ [cropped]。
 */
object LandmarkFrame {

    /**
     * 旋转后帧 → 未旋转帧（逐轴归一化口径）。
     * q = 顺时针 90° 步数（与 EditRotation 同义）：q1 时旋转帧 (ru,rv) 对应
     * 未旋转 (u=rv, v=1-ru)，余类推。忽略 -1 像素项（误差 <1/边长，羽化区域内不可见）。
     */
    fun rotatedToUnrotated(face: FaceLandmarks, quarterTurns: Int): FaceLandmarks {
        val q = ((quarterTurns % 4) + 4) % 4
        if (q == 0) return face
        val mapped = face.points.map { (ru, rv) ->
            when (q) {
                1 -> rv to (1f - ru)
                2 -> (1f - ru) to (1f - rv)
                else -> (1f - rv) to ru
            }
        }
        return face.copy(points = mapped)
    }

    /**
     * 全幅帧 → 裁剪窗口帧。
     *
     * @param winX 裁剪窗口左上（全幅像素，EditCrop.renderWindow 口径）
     * @param winW 窗口宽高（像素）
     * @param fullW 全幅宽高（像素，与检测归一化同一帧）
     */
    fun cropped(
        face: FaceLandmarks,
        winX: Int, winY: Int, winW: Int, winH: Int,
        fullW: Int, fullH: Int
    ): FaceLandmarks {
        if (winW <= 0 || winH <= 0 || fullW <= 0 || fullH <= 0) return face
        if (winX == 0 && winY == 0 && winW == fullW && winH == fullH) return face
        val mapped = face.points.map { (u, v) ->
            ((u * fullW - winX) / winW) to ((v * fullH - winY) / winH)
        }
        return face.copy(points = mapped)
    }
}

/**
 * 由关键点推导的区域几何（归一化坐标；算子换算到渲染像素后使用）。
 *
 * 全部是「关键点 + 相对脸宽的比例」的确定性推导，单测钉死数值口径；
 * 比例取保守值（区域宁小勿大：眼下区溢到脸颊、牙齿区溢到唇外都比漏修难看）。
 */
object FaceRegions {

    /** 眼部椭圆区（中心 + 半轴，归一化）。 */
    data class Ellipse(val cx: Float, val cy: Float, val rx: Float, val ry: Float) {
        /** 归一化椭圆距离：<1 在区内（羽化权重由此导出）。 */
        fun distNorm(u: Float, v: Float): Float {
            if (rx <= 0f || ry <= 0f) return Float.MAX_VALUE
            val dx = (u - cx) / rx
            val dy = (v - cy) / ry
            return sqrt(dx * dx + dy * dy)
        }
    }

    /**
     * 单眼几何：眼角中点、眼宽（归一化 x 跨度）、虹膜中心与半径（归一化，取 x 向）。
     * [left] = 图左眼（33/133/468），否则图右眼（263/362/473）。
     */
    data class Eye(
        val centerU: Float,
        val centerV: Float,
        val widthNorm: Float,
        val irisU: Float,
        val irisV: Float,
        val irisRadiusNorm: Float
    )

    fun eye(face: FaceLandmarks, left: Boolean): Eye {
        val outer = face.point(
            if (left) FaceLandmarks.IDX_EYE_LEFT_OUTER else FaceLandmarks.IDX_EYE_RIGHT_OUTER
        )
        val inner = face.point(
            if (left) FaceLandmarks.IDX_EYE_LEFT_INNER else FaceLandmarks.IDX_EYE_RIGHT_INNER
        )
        val irisIdx = if (left) FaceLandmarks.IDX_IRIS_LEFT_CENTER
        else FaceLandmarks.IDX_IRIS_RIGHT_CENTER
        val iris = face.point(irisIdx)
        // 虹膜半径：中心到 4 个边缘点的平均距离（归一化各向异性下取 x/y 分量均值近似）
        var rSum = 0f
        for (k in 1..4) {
            val e = face.point(irisIdx + k)
            val dx = e.first - iris.first
            val dy = e.second - iris.second
            rSum += sqrt(dx * dx + dy * dy)
        }
        val width = kotlin.math.abs(inner.first - outer.first)
        return Eye(
            centerU = (outer.first + inner.first) * 0.5f,
            centerV = (outer.second + inner.second) * 0.5f,
            widthNorm = width,
            irisU = iris.first,
            irisV = iris.second,
            // 边缘点缺失/退化时按眼宽比例兜底（实测虹膜半径 ≈ 眼宽的 0.25）
            irisRadiusNorm = (rSum / 4f).takeIf { it > 0f } ?: (width * 0.25f)
        )
    }

    /**
     * 眼下区（黑眼圈/眼袋）：眼中心下移 [UNDER_EYE_DROP]×眼宽的椭圆，
     * 半轴 = (0.55, 0.34)×眼宽 —— 覆盖下眼睑到颧骨上沿，横向不越眼角太多。
     * 纵向比例在归一化坐标里与横向同单位（眼宽是 x 向量，y 向直接借用会随画幅比漂移，
     * 故调用方须传 [aspect] = 图高/图宽：y 向归一化量 = 物理量 / 图高
     * = (比例 × 眼宽归一化 × 图宽) / 图高 = 比例 × 眼宽归一化 / aspect）。
     */
    fun underEye(face: FaceLandmarks, left: Boolean, aspect: Float): Ellipse {
        val e = eye(face, left)
        val a = if (aspect > 0f) aspect else 1f
        return Ellipse(
            cx = e.centerU,
            cy = e.centerV + UNDER_EYE_DROP * e.widthNorm / a,
            rx = 0.55f * e.widthNorm,
            ry = 0.34f * e.widthNorm / a
        )
    }

    /** 眼下区中心相对眼中心的下移（×眼宽）。 */
    const val UNDER_EYE_DROP = 0.42f

    /** 虹膜区（眼神光）：虹膜中心、半径放大 [IRIS_EXPAND] 倍的圆（归一化椭圆表示）。 */
    fun iris(face: FaceLandmarks, left: Boolean, aspect: Float): Ellipse {
        val e = eye(face, left)
        val a = if (aspect > 0f) aspect else 1f
        val r = e.irisRadiusNorm * IRIS_EXPAND
        return Ellipse(cx = e.irisU, cy = e.irisV, rx = r, ry = r / a)
    }

    const val IRIS_EXPAND = 1.15f

    /** 内唇多边形（归一化点列，牙齿美白的作用域）。 */
    fun innerLipPolygon(face: FaceLandmarks): List<Pair<Float, Float>> =
        FaceLandmarks.INNER_LIP.map { face.point(it) }

    /** 外唇多边形（归一化点列，批次 H 唇色轻妆的作用域）。 */
    fun outerLipPolygon(face: FaceLandmarks): List<Pair<Float, Float>> =
        FaceLandmarks.OUTER_LIP.map { face.point(it) }

    /**
     * 颧区椭圆（批次 H 腮红）：中心在颧骨轮廓点与鼻翼之间、眼下，
     * 半轴按脸宽比例。宁小勿大：腮红溢到鼻梁/眼下都显脏。
     */
    fun cheek(face: FaceLandmarks, left: Boolean, aspect: Float): Ellipse {
        val a = if (aspect > 0f) aspect else 1f
        val cheekPt = face.point(
            if (left) FaceLandmarks.IDX_CHEEK_LEFT else FaceLandmarks.IDX_CHEEK_RIGHT
        )
        val noseWing = face.point(
            if (left) FaceLandmarks.IDX_NOSE_WING_LEFT
            else FaceLandmarks.IDX_NOSE_WING_RIGHT
        )
        val eye = eye(face, left)
        val faceW = face.faceWidthNorm.coerceAtLeast(1e-4f)
        return Ellipse(
            cx = cheekPt.first * 0.45f + noseWing.first * 0.55f,
            cy = eye.centerV + 0.30f * faceW / a,
            rx = 0.20f * faceW,
            ry = 0.13f * faceW / a
        )
    }

    /** 点在多边形内（射线法；边界附近由调用方羽化，不追求逐像素精确）。 */
    fun pointInPolygon(u: Float, v: Float, polygon: List<Pair<Float, Float>>): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val (xi, yi) = polygon[i]
            val (xj, yj) = polygon[j]
            if ((yi > v) != (yj > v)) {
                val xCross = xi + (v - yi) / (yj - yi) * (xj - xi)
                if (u < xCross) inside = !inside
            }
            j = i
        }
        return inside
    }

    /** 多边形包围盒 [minU, minV, maxU, maxV]。 */
    fun polygonBounds(polygon: List<Pair<Float, Float>>): FloatArray {
        var minU = Float.MAX_VALUE
        var minV = Float.MAX_VALUE
        var maxU = -Float.MAX_VALUE
        var maxV = -Float.MAX_VALUE
        for ((u, v) in polygon) {
            minU = min(minU, u); minV = min(minV, v)
            maxU = max(maxU, u); maxV = max(maxV, v)
        }
        return floatArrayOf(minU, minV, maxU, maxV)
    }
}
