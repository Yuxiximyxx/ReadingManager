package io.github.yuxiximyxx.readingmanager.ui

import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.EaseOut
import androidx.compose.animation.core.spring
import androidx.compose.foundation.MutatorMutex
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.zIndex
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.blur
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sign

/**
 * 悬浮底栏（规范 §3 定版配方）：栏体 = 磨砂玻璃基底，药丸 = 深色调
 * 液态玻璃（Kyant backdrop 2.0.1，只上 lens 不叠 blur/colorControls
 * 到药丸上）；透镜常驻满格 24/24 + 色散，按压再 +10/+14；高光
 * α0.85 常驻；内阴影 8dp×(0.5+0.5p)、α(0.5+0.5p)；投影
 * α0.25+0.75p；深色调膜深色主题黑 α0.30 / 浅色主题 #17171C α0.45，
 * 按压时膜 ×(1−0.3p) 再叠黑 α0.03p。拖动形变走 DampedDragAnimation
 * 弹簧组（value ζ1.0/k1000、velocity ζ0.5/k300、press ζ1.0/k1000、
 * scaleX ζ0.6/k250、scaleY ζ0.7/k250、pressedScale 78/56），
 * layerBlock 按速度方向性拉伸封顶 ±0.2；胶囊橡皮筋平移 4dp +
 * 按压绽放上限 +5%。可见行画在药丸之上，字形不进透镜。
 */

val DOCK_HEIGHT = 68.dp
val DOCK_BOTTOM_GAP = 16.dp
private val DOCK_INNER_PADDING = 6.dp
private val DOCK_MAX_WIDTH = 380.dp

/** 有底栏页面的内容底部留白：导航 inset + 68 + 16 + 28 = inset + 112dp。 */
fun dockBottomPadding(navBottom: Dp): Dp = navBottom + 112.dp

/**
 * 底部留白随底栏双态变（规范 §3）：悬浮态同上（inset + 112dp）；
 * 非悬浮态是标准 MIUIX 底栏（NavigationBar 条目高 64dp、组件自带
 * 导航 inset 垫高），内容留白 = inset + 64 + 12（栏上呼吸）。
 */
fun dockBottomPadding(navBottom: Dp, floating: Boolean): Dp =
    if (floating) navBottom + 112.dp else navBottom + 64.dp + 12.dp

private fun dockTargetWidth(tabCount: Int, screenWidth: Dp): Dp {
    val cap = minOf(screenWidth - 32.dp, DOCK_MAX_WIDTH)
    val ideal = when (tabCount) {
        2 -> 224.dp
        3 -> 288.dp
        4 -> 320.dp
        else -> cap
    }
    return minOf(ideal, cap)
}

data class DockTab(val icon: ImageVector, val label: String)

/**
 * 药丸动画引擎（规范 §3 弹簧组）：press 涨按压进度与绽放，
 * updateValue 追拖动目标并喂速度追踪（速度驱动 layerBlock 拉伸），
 * release 等数值落稳且按压涨过 0.75 后才回落——快速点按也有一记
 * 完整的按压脉冲，不会被抬手掐掉。
 */
private class DampedDragAnimation(
    private val scope: CoroutineScope,
    initialValue: Float,
    val valueRange: ClosedRange<Float>,
    private val initialScale: Float,
    private val pressedScale: Float,
) {
    private val valueSpec = spring(1f, 1000f, 0.001f)
    private val velocitySpec = spring(0.5f, 300f, 0.01f)
    private val pressSpec = spring(1f, 1000f, 0.001f)
    private val scaleXSpec = spring(0.6f, 250f, 0.001f)
    private val scaleYSpec = spring(0.7f, 250f, 0.001f)

    private val valueAnim = Animatable(initialValue, 0.001f)
    private val velocityAnim = Animatable(0f, 5f)
    private val pressAnim = Animatable(0f, 0.001f)
    private val scaleXAnim = Animatable(initialScale, 0.001f)
    private val scaleYAnim = Animatable(initialScale, 0.001f)
    private val mutex = MutatorMutex()
    private val tracker = VelocityTracker()

    val value: Float get() = valueAnim.value
    val targetValue: Float get() = valueAnim.targetValue
    val pressProgress: Float get() = pressAnim.value
    val scaleX: Float get() = scaleXAnim.value
    val scaleY: Float get() = scaleYAnim.value
    val velocity: Float get() = velocityAnim.value

    fun press() {
        tracker.resetTracking()
        scope.launch {
            launch { pressAnim.animateTo(1f, pressSpec) }
            launch { scaleXAnim.animateTo(pressedScale, scaleXSpec) }
            launch { scaleYAnim.animateTo(pressedScale, scaleYSpec) }
        }
    }

    fun release() {
        scope.launch {
            // 两个等待都限时（v0.1.2 竞态加固）：旧版等待中读的是活的
            // targetValue，后续手势把目标改写后等待条件可能永不满足，
            // press/缩放就停在绽放态回不来——药丸偶发被拉成长椭圆、
            // 停在两格之间的主嫌疑。捕获进入时的目标、超时直接放行。
            val target = valueAnim.targetValue
            if (valueAnim.value != target) {
                val threshold = (valueRange.endInclusive - valueRange.start) * 0.025f
                withTimeoutOrNull(600) {
                    snapshotFlow { valueAnim.value }
                        .filter { abs(it - target) < threshold }
                        .first()
                }
            }
            if (pressAnim.value < 0.75f) {
                withTimeoutOrNull(600) {
                    snapshotFlow { pressAnim.value }.filter { it >= 0.75f }.first()
                }
            }
            launch { pressAnim.animateTo(0f, pressSpec) }
            launch { scaleXAnim.animateTo(initialScale, scaleXSpec) }
            launch { scaleYAnim.animateTo(initialScale, scaleYSpec) }
            // 落稳校正：并发手势改过道时数值可能停在非目标位，
            // 补一记对齐——药丸最终位置只认目标格位这一个真相源
            if (abs(valueAnim.value - valueAnim.targetValue) > 0.001f) {
                valueAnim.animateTo(valueAnim.targetValue, valueSpec)
            }
        }
    }

    fun updateValue(v: Float) {
        val target = v.coerceIn(valueRange)
        scope.launch {
            launch {
                valueAnim.animateTo(target, valueSpec) {
                    tracker.addPosition(
                        SystemClock.uptimeMillis(),
                        Offset(valueAnim.value, 0f),
                    )
                    val tv = tracker.calculateVelocity().x /
                        (valueRange.endInclusive - valueRange.start)
                    scope.launch { velocityAnim.animateTo(tv, velocitySpec) }
                }
            }
        }
    }

    fun animateToValue(v: Float) {
        scope.launch {
            mutex.mutate {
                press()
                val target = v.coerceIn(valueRange)
                launch { valueAnim.animateTo(target, valueSpec) }
                if (velocityAnim.value != 0f) {
                    launch { velocityAnim.animateTo(0f, velocitySpec) }
                }
                release()
            }
        }
    }
}

@Composable
fun FloatingGlassBar(
    backdrop: LayerBackdrop,
    tabs: List<DockTab>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    floating: Boolean = true,
    glass: Boolean = true,
) {
    val shape = RoundedCornerShape(percent = 50)
    // 贴底形态：通栏满宽、只圆上角，坐在导航区之上不再留悬浮间隙
    val barShape = if (floating) shape else RoundedCornerShape(
        topStart = 20.dp, topEnd = 20.dp, bottomStart = 0.dp, bottomEnd = 0.dp,
    )
    val scheme = MiuixTheme.colorScheme
    val darkBar = scheme.surfaceContainer.luminance() < 0.5f
    val barTint = if (darkBar) Color(0xFF121212).copy(alpha = 0.48f)
    else Color(0xFFFAFAFA).copy(alpha = 0.48f)
    val pillColor = if (darkBar) Color.Black.copy(alpha = 0.30f)
    else Color(0xFF17171C).copy(alpha = 0.45f)
    val idleContent = if (darkBar) Color(0xFFF2F2F7) else Color(0xFF3A3A3C)
    val selectedContent = if (darkBar) scheme.primary else Color(0xFFF5F5F7)
    val rimTop = if (darkBar) Color.White.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.9f)
    val rimBottom = if (darkBar) Color.White.copy(alpha = 0.10f) else Color.Black.copy(alpha = 0.10f)
    val rimBrush = Brush.verticalGradient(
        0f to rimTop, 0.35f to rimTop.copy(alpha = 0f),
        0.65f to rimBottom.copy(alpha = 0f), 1f to rimBottom,
    )
    val shadowColor = if (darkBar) Color.Black.copy(alpha = 0.22f)
    else Color.Black.copy(alpha = 0.10f)

    val screenWidth = LocalConfiguration.current.screenWidthDp.dp
    val dockWidth = if (floating) dockTargetWidth(tabs.size, screenWidth) else screenWidth
    val slotWidth = (dockWidth - DOCK_INNER_PADDING * 2) / tabs.size
    val density = LocalDensity.current
    val slotWidthPx = with(density) { slotWidth.toPx() }
    val dockWidthPx = with(density) { dockWidth.toPx() }
    val selectedIdx = selectedIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))

    val scope = rememberCoroutineScope()
    var currentIndex by remember { mutableIntStateOf(selectedIdx) }
    val panelOffset = remember { Animatable(0f) }
    val anim = remember(scope, tabs.size) {
        DampedDragAnimation(
            scope = scope,
            initialValue = selectedIdx.toFloat(),
            valueRange = 0f..(tabs.size - 1).toFloat(),
            initialScale = 1f,
            pressedScale = 78f / 56f,
        )
    }
    val onSelectState = rememberUpdatedState(onSelect)
    // 已落稳页（父级状态）是手势被打断时的对齐真相源
    val settledIndex = rememberUpdatedState(selectedIdx)

    LaunchedEffect(selectedIdx) {
        currentIndex = selectedIdx
        if (anim.targetValue.roundToInt() != selectedIdx) anim.animateToValue(selectedIdx.toFloat())
    }

    val gesture = Modifier.pointerInput(anim, slotWidthPx) {
        awaitEachGesture {
            val down = awaitFirstDown(false, PointerEventPass.Initial)
            val downIndex = (down.position.x / slotWidthPx).toInt()
                .coerceIn(0, tabs.size - 1)
            if (downIndex != anim.targetValue.roundToInt()) {
                anim.updateValue(downIndex.toFloat())
            }
            anim.press()
            val pointerId = down.id
            var finished = false
            var dragged = false
            while (!finished) {
                val event = awaitPointerEvent()
                val change = event.changes.fastFirstOrNull { it.id == pointerId }
                when {
                    change == null -> {
                        // 手势流被打断：不信手势内的 currentIndex，
                        // 对齐回父级已落稳的页（单一真相源）
                        currentIndex = settledIndex.value
                        anim.animateToValue(settledIndex.value.toFloat())
                        scope.launch {
                            panelOffset.animateTo(0f, spring(1f, 300f, 0.5f))
                        }
                        finished = true
                    }
                    change.changedToUpIgnoreConsumed() -> {
                        // 点击与拖动分开算目标页：拖动的位置映射本来就对，
                        // 沿用动画值取整；纯点击不能用 anim.value 取整——
                        // 弹簧还没跑完时值正落在中间页附近，远端标签会被
                        // 算成中间页。点击的目标就是按下时命中的那一格。
                        val target = if (dragged) {
                            anim.value.roundToInt().coerceIn(0, tabs.size - 1)
                        } else {
                            downIndex
                        }
                        currentIndex = target
                        anim.animateToValue(target.toFloat())
                        scope.launch {
                            panelOffset.animateTo(0f, spring(1f, 300f, 0.5f))
                        }
                        onSelectState.value(target)
                        finished = true
                    }
                    change.position != change.previousPosition -> {
                        if ((change.position - down.position).getDistance() >
                            viewConfiguration.touchSlop
                        ) {
                            dragged = true
                        }
                        val delta = change.position.x - change.previousPosition.x
                        anim.updateValue(
                            downIndex + (change.position.x - down.position.x) / slotWidthPx,
                        )
                        scope.launch {
                            panelOffset.snapTo(
                                (panelOffset.value + delta)
                                    .coerceIn(-dockWidthPx, dockWidthPx),
                            )
                        }
                    }
                }
            }
        }
    }

    Box(
        modifier = modifier
            .zIndex(10f)
            .navigationBarsPadding()
            .padding(bottom = if (floating) DOCK_BOTTOM_GAP else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .width(dockWidth)
                .height(DOCK_HEIGHT)
                .graphicsLayer {
                    val fraction = (panelOffset.value / dockWidthPx).coerceIn(-1f, 1f)
                    translationX = with(density) {
                        4.dp.toPx() * fraction.sign * EaseOut.transform(abs(fraction))
                    }
                    val bloom = 1f + 0.05f * anim.pressProgress
                    scaleX = bloom
                    scaleY = bloom
                },
        ) {
            // 栏体：玻璃开 = 磨砂玻璃基底（弱折射 + 模糊），只作底；
            // 玻璃关 = 实色面（§4.1 底栏开关），靠阴影 + 描边离地
            if (glass) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(
                            elevation = 10.dp,
                            shape = barShape,
                            clip = false,
                            ambientColor = shadowColor,
                            spotColor = shadowColor,
                        )
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { barShape },
                            effects = {
                                blur(8.dp.toPx())
                                lens(
                                    refractionHeight = min(24.dp.toPx(), size.minDimension / 2f),
                                    refractionAmount = min(24.dp.toPx(), size.minDimension),
                                    chromaticAberration = true,
                                )
                            },
                            highlight = { Highlight(alpha = 0.85f) },
                            shadow = { null },
                            onDrawSurface = { drawRect(barTint) },
                        )
                        .clip(barShape)
                        .border(1.5.dp, rimBrush, barShape),
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .shadow(
                            elevation = 10.dp,
                            shape = barShape,
                            clip = false,
                            ambientColor = shadowColor,
                            spotColor = shadowColor,
                        )
                        .background(
                            if (darkBar) Color(0xFF1C1C1E) else Color(0xFFFAFAFA),
                            barShape,
                        )
                        .border(1.5.dp, rimBrush, barShape),
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(DOCK_INNER_PADDING),
            ) {
                // 药丸：玻璃开 = 统一配方，只采样页面 backdrop、只上 lens；
                // 玻璃关 = 同一动画引擎驱动的实色药丸（位移/绽放/速度拉伸
                // 公式与 layerBlock 同式，只是换成实色填充 + 阴影离地）
                if (!glass) {
                    Box(
                        Modifier
                            .width(slotWidth)
                            .fillMaxHeight()
                            .graphicsLayer {
                                translationX = anim.value
                                    .coerceIn(0f, (tabs.size - 1).toFloat()) * slotWidthPx
                                scaleX = anim.scaleX
                                scaleY = anim.scaleY
                                val v = anim.velocity.coerceIn(-20f, 20f) / 10f
                                scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                            }
                            .shadow(
                                elevation = 6.dp,
                                shape = shape,
                                clip = false,
                                ambientColor = shadowColor,
                                spotColor = shadowColor,
                            )
                            .background(
                                if (darkBar) Color(0xFF3A3A3C) else Color(0xFF17171C),
                                shape,
                            )
                            .border(1.5.dp, rimBrush, shape),
                    )
                } else {
                Box(
                    Modifier
                        .width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            // 偏移硬钳在合法格位区间，弹簧/竞态再怎么冲
                            // 药丸也不许画出底栏两端之外
                            translationX = anim.value
                                .coerceIn(0f, (tabs.size - 1).toFloat()) * slotWidthPx
                        }
                        .drawBackdrop(
                            backdrop = backdrop,
                            shape = { shape },
                            effects = {
                                val p = anim.pressProgress
                                lens(
                                    refractionHeight = min(
                                        24.dp.toPx() + 10.dp.toPx() * p,
                                        size.minDimension / 2f,
                                    ),
                                    refractionAmount = min(
                                        24.dp.toPx() + 14.dp.toPx() * p,
                                        size.minDimension,
                                    ),
                                    chromaticAberration = true,
                                )
                            },
                            highlight = { Highlight(alpha = 0.85f) },
                            shadow = {
                                Shadow(alpha = 0.25f + 0.75f * anim.pressProgress)
                            },
                            innerShadow = {
                                val p = anim.pressProgress
                                InnerShadow(
                                    radius = 8.dp * (0.5f + 0.5f * p),
                                    alpha = 0.5f + 0.5f * p,
                                )
                            },
                            layerBlock = {
                                scaleX = anim.scaleX
                                scaleY = anim.scaleY
                                // 速度先钳幅再进拉伸公式，防竞态下的尖峰值
                                val v = anim.velocity.coerceIn(-20f, 20f) / 10f
                                scaleX /= 1f - (v * 0.75f).coerceIn(-0.2f, 0.2f)
                                scaleY *= 1f - (v * 0.25f).coerceIn(-0.2f, 0.2f)
                            },
                            onDrawSurface = {
                                val p = anim.pressProgress
                                drawRect(pillColor, alpha = 1f - 0.3f * p)
                                drawRect(Color.Black.copy(alpha = 0.03f * p))
                            },
                        ),
                )
                }
                // 可见行：画在药丸之上，字形不进透镜
                Row(Modifier.fillMaxSize()) {
                    tabs.forEachIndexed { index, tab ->
                        val progress = (1f - abs(index.toFloat() - anim.value))
                            .coerceIn(0f, 1f)
                        val contentColor = lerp(idleContent, selectedContent, progress)
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clip(shape)
                                .semantics(mergeDescendants = true) {
                                    role = Role.Tab
                                    selected = index == selectedIdx
                                    onClick {
                                        currentIndex = index
                                        anim.animateToValue(index.toFloat())
                                        onSelectState.value(index)
                                        true
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    imageVector = tab.icon,
                                    contentDescription = tab.label,
                                    tint = contentColor,
                                    modifier = Modifier
                                        .size(22.dp)
                                        .graphicsLayer {
                                            val s = 1f + 0.2f * progress * anim.pressProgress
                                            scaleX = s
                                            scaleY = s
                                        },
                                )
                                Text(
                                    text = tab.label,
                                    fontSize = 11.sp,
                                    lineHeight = 13.sp,
                                    color = contentColor,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }
                }
                // 手势层：盖满内层条，点按与拖动统一在这里进出
                Box(Modifier.fillMaxSize().then(gesture))
            }
        }
    }
}
