package io.github.yuxiximyxx.readingmanager.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * 底栏三个图标（自绘填充矢量，避免依赖 miuix-icons 的具体命名）：
 * 书架 = 打开的书、来源 = 四宫格、设置 = 滑杆。24dp 视口，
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

private fun strokeIcon(
    name: String,
    draw: PathBuilder.() -> Unit,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = 24.dp,
    defaultHeight = 24.dp,
    viewportWidth = 24f,
    viewportHeight = 24f,
).apply {
    path(
        fill = null,
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2.4f,
        strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
        strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
    ) { draw() }
}.build()

/** 对勾：主题选项选中标记（§4.1）。 */
val IconCheck: ImageVector = strokeIcon("check") {
    moveTo(5f, 12.8f)
    lineTo(10f, 17.5f)
    lineTo(19f, 6.8f)
}

/** 右箭头：导航行尾（§4.1）。 */
val IconChevronRight: ImageVector = strokeIcon("chevron_right") {
    moveTo(9.5f, 5.5f)
    lineTo(16.5f, 12f)
    lineTo(9.5f, 18.5f)
}

/** 返回：二级页顶栏钮。 */
val IconBack: ImageVector = strokeIcon("back") {
    moveTo(19.5f, 12f)
    lineTo(5f, 12f)
    moveTo(11f, 5.8f)
    lineTo(4.8f, 12f)
    lineTo(11f, 18.2f)
}

/** 设置：两条滑杆（横杆分段 + 圆环旋钮，EvenOdd 挖空内圈）。 */
val IconSettings: ImageVector = vectorIcon("settings") {
    // 上杆：y 6.1–7.9，旋钮在 x=15（外 r2.9 / 内 r1.5）
    moveTo(3f, 6.1f)
    lineTo(11.6f, 6.1f)
    lineTo(11.6f, 7.9f)
    lineTo(3f, 7.9f)
    close()
    moveTo(18.4f, 6.1f)
    lineTo(21f, 6.1f)
    lineTo(21f, 7.9f)
    lineTo(18.4f, 7.9f)
    close()
    moveTo(17.9f, 7f)
    arcTo(2.9f, 2.9f, 0f, false, true, 12.1f, 7f)
    arcTo(2.9f, 2.9f, 0f, false, true, 17.9f, 7f)
    close()
    moveTo(16.5f, 7f)
    arcTo(1.5f, 1.5f, 0f, false, true, 13.5f, 7f)
    arcTo(1.5f, 1.5f, 0f, false, true, 16.5f, 7f)
    close()
    // 下杆：y 15.1–16.9，旋钮在 x=9
    moveTo(3f, 15.1f)
    lineTo(5.6f, 15.1f)
    lineTo(5.6f, 16.9f)
    lineTo(3f, 16.9f)
    close()
    moveTo(12.4f, 15.1f)
    lineTo(21f, 15.1f)
    lineTo(21f, 16.9f)
    lineTo(12.4f, 16.9f)
    close()
    moveTo(11.9f, 16f)
    arcTo(2.9f, 2.9f, 0f, false, true, 6.1f, 16f)
    arcTo(2.9f, 2.9f, 0f, false, true, 11.9f, 16f)
    close()
    moveTo(10.5f, 16f)
    arcTo(1.5f, 1.5f, 0f, false, true, 7.5f, 16f)
    arcTo(1.5f, 1.5f, 0f, false, true, 10.5f, 16f)
    close()
}


