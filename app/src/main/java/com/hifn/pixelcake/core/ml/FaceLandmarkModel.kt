package com.hifn.pixelcake.core.ml

/**
 * 人脸关键点模型的抽象（批次 F），与 [FaceDetector] / [SkinMaskModel] 同一纪律：
 * 接口隔离 LiteRT 原生库（JVM 单测注入 fake）、实现**不得向上抛异常**
 * （失败返回 `null`，调用方按「关键点不可用」降级并标注，不猜点位）。
 *
 * 输入是**已裁剪缩放**的 256×256 ARGB（裁剪口径见 [LandmarkRoi]，
 * 由 [MlLandmarkProvider] 完成）；输出是模型原始量，解码归 [FaceLandmarkDecode]。
 */
interface FaceLandmarkModel {

    /** 模型输入边长（256）。 */
    val side: Int

    /** 实际生效的加速器名（`GPU`/`CPU`），日志与模型中心展示用。 */
    val acceleratorName: String

    /** 一次推理的原始输出：1434 个交错坐标 + presence logit。 */
    class Raw(val landmarks: FloatArray, val presenceLogit: Float)

    /**
     * 对一张 256×256 脸部裁剪推理。
     *
     * @param argb 长度须为 `side * side` 的 ARGB_8888 像素（越界补黑由调用方保证）
     * @return 原始输出；**失败返回 `null`**（presence 低不是失败 —— 那是「裁剪里没脸」，
     *   由解码层按门槛丢弃，两者语义不同）
     */
    fun detect(argb: IntArray): Raw?

    fun close()
}
