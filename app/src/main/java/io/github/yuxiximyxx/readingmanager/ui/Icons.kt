package io.github.yuxiximyxx.readingmanager.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 底栏三个图标（自绘填充矢量，避免依赖 miuix-icons 的具体命名）：
 * 书架 = 打开的书、来源 = 四宫格、关于 = 人像。24dp 视口，
 * 单色填充，颜色由 Icon 的 tint 决定。
 */
private fun vectorIcon(name: String, draw: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(fill = SolidColor(Color.Black), pathFillType = androidx.compose.ui.graphics.PathFillType.EvenOdd) {
            draw()
        }
    }.build()

/** 书架：一本打开的书（外轮廓 + 书脊挖空）。 */
val IconShelf: ImageVector = vectorIcon("shelf") {
    // 外轮廓
    moveTo(12f, 5.6f)
    curveTo(10.2f, 4.2f, 7.6f, 3.4f, 4.2f, 3.8f)
    lineTo(4.2f, 17.6f)
    curveTo(7.6f, 17.2f, 10.2f, 18f, 12f, 19.4f)
    curveTo(13.8f, 18f, 16.4f, 17.2f, 19.8f, 17.6f)
    lineTo(19.8f, 3.8f)
    curveTo(16.4f, 3.4f, 13.8f, 4.2f, 12f, 5.6f)
    close()
    // 书脊（EvenOdd 挖空）
    moveTo(11.1f, 7.2f)
    lineTo(12.9f, 7.2f)
    lineTo(12.9f, 17.4f)
    lineTo(11.1f, 17.4f)
    close()
}

/** 来源：四宫格。 */
val IconSources: ImageVector = vectorIcon("sources") {
    moveTo(4f, 4f)
    lineTo(11f, 4f)
    lineTo(11f, 11f)
    lineTo(4f, 11f)
    close()
    moveTo(13f, 4f)
    lineTo(20f, 4f)
    lineTo(20f, 11f)
    lineTo(13f, 11f)
    close()
    moveTo(4f, 13f)
    lineTo(11f, 13f)
    lineTo(11f, 20f)
    lineTo(4f, 20f)
    close()
    moveTo(13f, 13f)
    lineTo(20f, 13f)
    lineTo(20f, 20f)
    lineTo(13f, 20f)
    close()
}

/** 刷新：圆弧（描边）+ 箭头（填充），给顶栏玻璃钮用。 */
val IconRefresh: ImageVector = ImageVector.Builder(
    name = "refresh",
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.2f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
    ) {
        // 圆心 (12,12)、半径 7.5：起点 40° → 终点 325°（顺时针 285°）
        moveTo(17.75f, 16.82f)
        arcTo(
            horizontalEllipseRadius = 7.5f,
            verticalEllipseRadius = 7.5f,
            theta = 0f,
            isMoreThanHalf = true,
            isPositiveArc = true,
            x1 = 18.14f,
            y1 = 7.70f,
        )
    }
    path(fill = SolidColor(Color.Black)) {
        // 箭头落在弧线终点（约 325° 方向）外侧
        moveTo(18.6f, 2.6f)
        lineTo(21.9f, 8.2f)
        lineTo(15.9f, 8.6f)
        close()
    }
}.build()

/** 关于：人像（头 + 肩）。 */
val IconAbout: ImageVector = vectorIcon("about") {
    moveTo(12f, 12.2f)
    curveTo(9.9f, 12.2f, 8.2f, 10.4f, 8.2f, 8.2f)
    curveTo(8.2f, 6f, 9.9f, 4.2f, 12f, 4.2f)
    curveTo(14.1f, 4.2f, 15.8f, 6f, 15.8f, 8.2f)
    curveTo(15.8f, 10.4f, 14.1f, 12.2f, 12f, 12.2f)
    close()
    moveTo(12f, 14.4f)
    curveTo(8.2f, 14.4f, 4.6f, 16.6f, 4.6f, 19.4f)
    lineTo(4.6f, 20f)
    lineTo(19.4f, 20f)
    lineTo(19.4f, 19.4f)
    curveTo(19.4f, 16.6f, 15.8f, 14.4f, 12f, 14.4f)
    close()
}
