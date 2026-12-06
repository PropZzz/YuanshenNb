package app.shixu.feature.capture

internal fun captureImageSize(width: Int, height: Int): Pair<Int, Int> {
    require(width > 0 && height > 0) { "图片尺寸无效" }
    val scale = minOf(1.0, 1280.0 / maxOf(width, height))
    return maxOf(1, (width * scale).toInt()) to maxOf(1, (height * scale).toInt())
}
