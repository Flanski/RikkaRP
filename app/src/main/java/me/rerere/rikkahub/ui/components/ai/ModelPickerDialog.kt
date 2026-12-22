package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelType
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.components.sharp.LocalSharpDialog
import me.rerere.rikkahub.ui.components.sharp.SharpDialogButton
import me.rerere.rikkahub.ui.components.sharp.SharpDialogPlacement
import me.rerere.rikkahub.ui.components.sharp.SharpDialogSpec
import me.rerere.rikkahub.ui.icons.AppIcons
import kotlin.math.roundToInt
import kotlin.uuid.Uuid

/**
 * 「选择模型」弹窗 —— 移植自 Litchi(Cyrene) ChatDetailPage.modelPickerSpec / ModelPickerContent。
 *
 * ## 结构（与 Litchi 一致）
 *
 * ```
 * 标题：选择模型：<当前模型>（当前）
 * ┌──────────────────────────────┐
 * │ 厂商 tab（可横向滚动）         │
 * ├──────────────────────────────┤
 * │ 模型列表（展示名 + modelId）    │  ← 选中项带 ✓
 * ├──────────────────────────────┤
 * │ 思考深度  <档位>               │
 * │ ─────●────── 滑杆             │
 * │ Off Auto Light Medium … Max   │  ← 可点击的档位标签
 * └──────────────────────────────┘
 * 底部按钮：取消 / 确定
 * ```
 *
 * 只有点「确定」才写入选择（取消 / 遮罩 / 返回都不改），与 Litchi 一致。
 *
 * ## 与 Litchi 的差异（都是为适配 RikkaRP 的既有类型/设计）
 *
 * | Litchi | 本实现 |
 * |---|---|
 * | `NotificationLayout.BottomExpanded` | `SharpDialogPlacement.Bottom`（同一个 2/3 底弹窗） |
 * | 蓝底白字 | 沿用 SharpDialog 当前底色（surfaceContainer）+ 主题文字色 |
 * | 4dp 圆角选中底 | 直角（SharpUI 铁律：全库零圆角） |
 * | tab 带账户余额 | 只用厂商名（RikkaRP 的余额是 composable，放不进 tab 标签） |
 * | 初始 tab = 0 | 预选「当前模型所在厂商」，免得打开还要自己找 |
 */

/**
 * 弹窗内的可变状态。
 *
 * 必须独立成一个类：弹窗的 content 与 buttons 是两个 lambda，
 * 按钮的 onClick 立即执行（不像 content 延迟到渲染），
 * 状态放在 @Composable 的 remember 里按钮读不到。
 */
@Stable
private class ModelPickerState(
    initialModelId: Uuid?,
    initialLevel: ReasoningLevel,
    initialTab: Int,
) {
    /** 选中（待确认）的模型 id */
    var selectedModelId by mutableStateOf(initialModelId)

    /** 当前选中的厂商 tab */
    var tabIndex by mutableIntStateOf(initialTab)

    /** 选中（待确认）的思考深度 */
    var level by mutableStateOf(initialLevel)
}

/**
 * 打开「选择模型」弹窗（以 SharpDialog 2/3 底弹窗呈现）。
 *
 * 由 [ModelListState.visible] 驱动：ModelSelectorButton 调 `state.open()` → 本组件进入组合
 * → SideEffect 里 `dialog.showOrUpdate(spec)` 把弹窗顶出来。
 *
 * 关闭有两条路：
 *  - 取消 / 确定 / 遮罩 / 返回键 → SharpDialog 调 `dismiss()` → spec.onDismiss → `state.close()`
 *  - `state.close()` 直接置 visible=false → 本组件离场
 * 两条都会把 visible 收回去，所以再次打开（`state.open()`）能触发重组。
 *
 * @param onConfirm 点「确定」时回调（模型, 思考深度）
 */
@Composable
fun ModelPickerSheet(
    state: ModelListState,
    reasoningLevel: ReasoningLevel,
    onConfirm: (Model, ReasoningLevel) -> Unit,
) {
    if (!state.visible) return

    val dialog = LocalSharpDialog.current
    val providers = state.filteredProviders

    // 标题带上当前生效的模型 —— 用户不必进弹窗后再找自己在用哪个（Litchi 原样）
    val currentModel = state.currentModel
    val currentName = currentModel?.let { it.displayName.ifBlank { it.modelId } }
    val title = if (currentName != null) "选择模型：$currentName（当前）" else "选择模型：未选择"

    // 初始 tab：当前模型所在厂商（Litchi 是 0，这里预选到当前模型那家）
    val initialTab = remember {
        providers.indexOfFirst { provider -> provider.models.any { it.id == state.modelId } }
            .coerceAtLeast(0)
    }
    val picker = remember { ModelPickerState(state.modelId, reasoningLevel, initialTab) }

    val spec = SharpDialogSpec(
        title = title,
        placement = SharpDialogPlacement.Bottom,
        onDismiss = { state.close() },
        content = { ModelPickerContent(picker, providers) },
        buttons = listOf(
            SharpDialogButton(
                text = "取消",
                primary = false,
                onClick = { state.close() },
            ),
            SharpDialogButton(
                text = "确定",
                primary = true,
                onClick = {
                    val picked = providers.asSequence()
                        .flatMap { it.models.asSequence() }
                        .firstOrNull { it.id == picker.selectedModelId }
                    if (picked != null) {
                        onConfirm(picked, picker.level)
                    }
                    state.close()
                },
            ),
        ),
    )

    // 首次 show、之后只更新内容（状态变化时内容要跟着刷）
    SideEffect { dialog.showOrUpdate(spec) }
}

@Composable
private fun ModelPickerContent(
    state: ModelPickerState,
    providers: List<ProviderSetting>,
) {
    Column(modifier = Modifier.fillMaxSize()) {
        if (providers.isEmpty()) {
            Text(
                text = "尚未配置任何 AI 提供商。请先在「设置 → 提供商」中添加。",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
            )
        } else {
            val index = state.tabIndex.coerceIn(0, providers.lastIndex)
            val provider = providers[index]

            ModelProviderTabs(
                tabs = providers.map { it.name.ifBlank { it.id.toString() } },
                selectedIndex = index,
                onSelect = { state.tabIndex = it },
            )

            val models = provider.models.filter {
                it.type == ModelType.CHAT && it.modelId.isNotBlank()
            }
            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
            ) {
                if (models.isEmpty()) {
                    item {
                        Text(
                            text = "「${provider.name.ifBlank { provider.id.toString() }}」下暂无模型。" +
                                "可在「设置 → 提供商」里获取或手动添加。",
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.8f),
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                            modifier = Modifier.padding(vertical = 14.dp),
                        )
                    }
                } else {
                    items(models, key = { it.id }) { model ->
                        ModelPickerRow(
                            model = model,
                            checked = model.id == state.selectedModelId,
                            onClick = { state.selectedModelId = model.id },
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))

        // ---- 思考深度 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "思考深度",
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = reasoningLevelLabel(state.level),
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f),
                fontSize = 13.sp,
            )
        }
        Spacer(Modifier.height(4.dp))

        ReasoningLevelSlider(state)
    }
}

/** 厂商 tab：可横向滚动，选中项下方有一条短下划线（Litchi CyreneTabRow 的直角改色版）。 */
@Composable
private fun ModelProviderTabs(
    tabs: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Column(
                modifier = Modifier
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(index) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = label,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    fontSize = 14.sp,
                    fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                )
                Spacer(Modifier.height(4.dp))
                Box(
                    modifier = Modifier
                        .width(24.dp)
                        .height(2.dp)
                        .background(
                            if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
                        ),
                )
            }
        }
    }
}

/** 一行模型：展示名 +（展示名与 id 不同时）id 副标题 + 选中勾。 */
@Composable
private fun ModelPickerRow(
    model: Model,
    checked: Boolean,
    onClick: () -> Unit,
) {
    val display = model.displayName.ifBlank { model.modelId }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                if (checked) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                else Color.Transparent
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = display,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // 显示名与 id 不同才加副标题，避免两行说同一件事
            if (display != model.modelId) {
                Text(
                    text = model.modelId,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (checked) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = "已选中",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
    }
}

@Composable
private fun ReasoningLevelSlider(state: ModelPickerState) {
    val levels = ReasoningLevel.entries
    val sliderState = remember {
        SliderState(
            value = levels.indexOf(state.level).coerceAtLeast(0).toFloat(),
            trackRange = 0f..(levels.size - 1).toFloat(),
            steps = (levels.size - 2).coerceAtLeast(0),
        )
    }

    Slider(
        state = sliderState,
        onValueChange = { sliderState.value = it },
        onValueChangeFinished = {
            val idx = sliderState.value.roundToInt().coerceIn(0, levels.lastIndex)
            sliderState.value = idx.toFloat()
            state.level = levels[idx]
        },
        modifier = Modifier.fillMaxWidth(),
    )

    ReasoningScale(
        selectedIndex = levels.indexOf(state.level).coerceAtLeast(0),
    ) { idx ->
        sliderState.value = idx.toFloat()
        state.level = levels[idx]
    }
}

/**
 * 思考深度刻度：每个档位一个可点的标签，首尾各内缩半个标签宽、中间按点位均分。
 * 移植自 Litchi ChatDetailPage.ReasoningScale（布局算法一处未改）。
 */
@Composable
private fun ReasoningScale(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
) {
    val levels = ReasoningLevel.entries
    Layout(
        content = {
            levels.forEachIndexed { i, level ->
                val on = i == selectedIndex
                Text(
                    text = reasoningLevelLabel(level),
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelect(i) },
                    color = if (on) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                    },
                    fontSize = 10.sp,
                    fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1,
                )
            }
        },
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(Constraints(maxWidth = constraints.maxWidth)) }
        val w = constraints.maxWidth
        val h = placeables.maxOfOrNull { it.height } ?: 0
        layout(w, h) {
            val n = placeables.size
            if (n == 0) return@layout
            // 首尾各内缩半个标签宽, 避免文字被裁掉; 中间按点位均分
            val inset = placeables.maxOf { it.width } / 2f
            val usable = (w - inset * 2).coerceAtLeast(1f)
            placeables.forEachIndexed { i, pl ->
                val cx = if (n > 1) inset + usable * i / (n - 1) else w / 2f
                val x = (cx - pl.width / 2f).toInt()
                    .coerceIn(0, (w - pl.width).coerceAtLeast(0))
                pl.place(x, 0)
            }
        }
    }
}

/** 思考深度各档位的中文文案（与 ReasoningPicker 同一套 string 资源）。 */
@Composable
private fun reasoningLevelLabel(level: ReasoningLevel): String = when (level) {
    ReasoningLevel.OFF -> stringResource(R.string.reasoning_off)
    ReasoningLevel.AUTO -> stringResource(R.string.reasoning_auto)
    ReasoningLevel.LOW -> stringResource(R.string.reasoning_light)
    ReasoningLevel.MEDIUM -> stringResource(R.string.reasoning_medium)
    ReasoningLevel.HIGH -> stringResource(R.string.reasoning_heavy)
    ReasoningLevel.XHIGH -> stringResource(R.string.reasoning_xhigh)
    ReasoningLevel.MAX -> stringResource(R.string.reasoning_max)
}
