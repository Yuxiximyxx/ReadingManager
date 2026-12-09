package io.github.yuxiximyxx.readingmanager.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.zIndex
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.drawBackdrop
import com.kyant.backdrop.effects.lens
import com.kyant.backdrop.highlight.Highlight
import com.kyant.backdrop.shadow.InnerShadow
import com.kyant.backdrop.shadow.Shadow
import dev.chrisbanes.haze.HazeProgressive
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.abs
import kotlin.math.min

/**
 * 顶栏渐进模糊（规范 §6.6）：单个 haze 层，一条 verticalGradient 在
 * 带内 1→0 走完，带高 = 状态栏 + 标题区、带外为零、无衰减尾，
 * blurRadius 24dp、表面色 tint 0.32。强度由滚动驱动：内容层挂
 * NestedScrollConnection 只累计子层实际消费的纵向滚动，静止在顶部
 * 时带子整层不挂载、头部全锐利；滚上去渐显，滚回顶部完全消失。
 * 顶栏内容（标题 + 玻璃钮）画在带之上、不进模糊源；采样源只有
 * 内容层（同时也是底栏/玻璃钮的 LayerBackdrop 记录层）。
 */
@Composable
fun RmTopChrome(
    backdrop: LayerBackdrop,
    modifier: Modifier = Modifier,
    topBar: @Composable () -> Unit,
    content: @Composable (contentModifier: Modifier) -> Unit,
) {
    val hazeState = rememberHazeState()
    val scheme = MiuixTheme.colorScheme
    val style = HazeStyle(
        backgroundColor = scheme.surface.copy(alpha = 0f),
        tints = listOf(HazeTint(scheme.surface.copy(alpha = 0.32f))),
        blurRadius = 24.dp,
    )
    val density = LocalDensity.current
    val statusBarPx = with(density) {
        WindowInsets.statusBars.asPaddingValues().calculateTopPadding().roundToPx()
    }
    var chromeHeightPx by remember {
        mutableIntStateOf(statusBarPx + with(density) { 72.dp.roundToPx() })
    }
    val fadePx = (chromeHeightPx - statusBarPx).coerceAtLeast(1)
    val scrollPx = remember { mutableFloatStateOf(0f) }
    val connection = remember {
        object : NestedScrollConnection {
            override fun onPostScroll(
                consumed: Offset,
                available: Offset,
                source: NestedScrollSource,
            ): Offset {
                scrollPx.floatValue = (scrollPx.floatValue - consumed.y).coerceAtLeast(0f)
                return Offset.Zero
            }
        }
    }
    val bandActive by remember { derivedStateOf { scrollPx.floatValue > 0.5f } }

    Box(modifier = modifier.fillMaxSize()) {
        content(
            Modifier
                .fillMaxSize()
                .nestedScroll(connection)
                .hazeSource(hazeState)
                .layerBackdrop(backdrop),
        )
        if (bandActive) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .fillMaxWidth()
                    .zIndex(2f)
                    .height(with(density) { chromeHeightPx.toDp() })
                    .graphicsLayer {
                        alpha = (scrollPx.floatValue / fadePx).coerceIn(0f, 1f)
                    }
                    .hazeEffect(state = hazeState, style = style) {
                        progressive = HazeProgressive.verticalGradient(
                            startIntensity = 1f,
                            endIntensity = 0f,
                        )
                    },
            )
        }
        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .zIndex(3f)
                .onSizeChanged { chromeHeightPx = it.height },
        ) {
            Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
            topBar()
        }
    }
}

/** 可滚内容顶部留白：状态栏 + 标题区（72dp），首屏不被顶栏挡、仍可滚入模糊下。 */
@Composable
fun topChromeClearance(): Dp =
    WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 72.dp

/** 顶栏标题行：大标题落在页面底色上（Bold），右侧放玻璃动作钮。 */
@Composable
fun RmTopBar(
    title: String,
    backdrop: LayerBackdrop,
    actions: @Composable () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(72.dp)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            fontSize = 28.sp,
            fontWeight = FontWeight.Bold,
            color = MiuixTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.weight(1f))
        actions()
    }
}

/**
 * 顶栏玻璃圆钮（规范 §6/§7）：48dp、图标 24dp。采样走页面
 * LayerBackdrop、只上 lens（配方与药丸同源：常驻满格 + 按压增幅、
 * 高光 0.85、内阴影/投影同式）；形变只作用于玻璃底板（layerBlock
 * 按拖动方向/速度拉伸），图标是独立静止层、不跟着形变。
 */
@Composable
fun GlassCircleButton(
    backdrop: LayerBackdrop,
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(percent = 50)
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.5f
    val membrane = if (dark) Color.Black.copy(alpha = 0.30f)
    else Color(0xFF17171C).copy(alpha = 0.45f)
    val scope = rememberCoroutineScope()
    val press = remember { Animatable(0f) }
    val offset = remember { Animatable(Offset.Zero, Offset.VectorConverter) }
    val viewConfig = LocalViewConfiguration.current
    val pressSpec = spring(1f, 1000f, 0.001f)
    val deformSpec = spring(0.5f, 300f, 0.1f)

    Box(
        modifier = modifier
            .size(48.dp)
            .semantics {
                role = Role.Button
                contentDescription = description
            }
            .pointerInput(onClick) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    scope.launch { press.animateTo(1f, pressSpec) }
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var moved = 0f
                    var up = false
                    var cancelled = false
                    while (!up && !cancelled) {
                        val event = awaitPointerEvent()
                        val change = event.changes.fastFirstOrNull { it.id == down.id }
                        when {
                            change == null -> cancelled = true
                            change.changedToUpIgnoreConsumed() -> up = true
                            change.position != change.previousPosition -> {
                                val delta = change.position - change.previousPosition
                                moved += delta.getDistance()
                                tracker.addPosition(change.uptimeMillis, change.position)
                                scope.launch {
                                    offset.snapTo(
                                        offset.value + delta,
                                    )
                                }
                            }
                        }
                    }
                    if (up && moved < viewConfig.touchSlop) onClick()
                    scope.launch { press.animateTo(0f, pressSpec) }
                    scope.launch { offset.animateTo(Offset.Zero, deformSpec) }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBackdrop(
                    backdrop = backdrop,
                    shape = { shape },
                    effects = {
                        val p = press.value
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
                    shadow = { Shadow(alpha = 0.25f + 0.75f * press.value) },
                    innerShadow = {
                        val p = press.value
                        InnerShadow(
                            radius = 8.dp * (0.5f + 0.5f * p),
                            alpha = 0.5f + 0.5f * p,
                        )
                    },
                    layerBlock = {
                        // 形变只喂玻璃底板：按拖动位移方向性拉伸，封顶 ±0.2
                        val vx = (offset.value.x / size.width).coerceIn(-1f, 1f)
                        val vy = (offset.value.y / size.height).coerceIn(-1f, 1f)
                        scaleX = 1f + 0.05f * press.value
                        scaleY = 1f + 0.05f * press.value
                        scaleX /= 1f - (vx * 0.2f).coerceIn(-0.2f, 0.2f)
                        scaleY *= 1f - (vy * 0.2f).coerceIn(-0.2f, 0.2f)
                    },
                    onDrawSurface = {
                        val p = press.value
                        drawRect(membrane, alpha = 1f - 0.3f * p)
                        drawRect(Color.Black.copy(alpha = 0.03f * p))
                    },
                ),
        )
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = Color(0xFFF5F5F7),
            modifier = Modifier.size(24.dp),
        )
    }
}
