package com.coursetable.app.ui

import com.coursetable.app.data.weeksLabel

import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.ui.platform.testTag
import com.coursetable.app.CourseApp
import com.coursetable.app.data.AppSettings
import com.coursetable.app.data.Course
import com.coursetable.app.data.PeriodTime
import com.coursetable.app.data.PeriodUtils
import com.coursetable.app.data.changeOccurrence
import com.coursetable.app.ui.icons.Icons
import com.coursetable.app.ui.liquid.*
import com.coursetable.app.ui.theme.fromStoredLong
import com.coursetable.app.ui.theme.LiquidTheme as MaterialTheme
import com.coursetable.app.util.WeekUtils
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

private val WEEKDAY_NAMES = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
private val DATE_FMT = DateTimeFormatter.ofPattern("M/d")

private const val TIME_COL_DP = 32f
private const val SLOT_H_DP = 62f
private const val HEADER_H_DP = 46f

private val CapsuleArrangement = object : Arrangement.Horizontal {
    override val spacing = 6.dp

    override fun Density.arrange(totalSize: Int, sizes: IntArray, layoutDirection: LayoutDirection, outPositions: IntArray) {
        with(Arrangement.SpaceBetween) { arrange(totalSize, sizes, layoutDirection, outPositions) }
    }
}

@Composable
fun TimetableScreen(
    vm: TimetableViewModel,
    bottomContentPadding: androidx.compose.ui.unit.Dp = 0.dp,
    onAtBottomChanged: (Boolean) -> Unit = {}
) {
    val settings = vm.latestSettings
    val courses by vm.courses.collectAsState()
    val courseIndex = remember(courses) { TimetableCourseIndex(courses) }
    val timetables by vm.timetables.collectAsState()
    ObserveCurrentDate(vm)

    val totalWeeks = settings.totalWeeks
    val displayedWeek = vm.displayedWeek()
    // Capture the page that was tapped, even during a scroll or across midnight.
    var sourceWeek by rememberSaveable { mutableIntStateOf(displayedWeek) }
    var selectedConflict by remember(settings.timetableId, displayedWeek, vm.weekFilter, settings.showNonCurrentWeek) {
        mutableStateOf<TimetableCourseBlock?>(null)
    }
    val activeConflict = remember(selectedConflict, courseIndex, displayedWeek, vm.weekFilter, settings.showNonCurrentWeek) {
        selectedConflict?.let { selected ->
            timetableCourseBlocks(courseIndex.forWeek(displayedWeek, settings.showNonCurrentWeek, vm.weekFilter))
                .firstOrNull { it.items.size > 1 && it == selected }
        }
    }
    LaunchedEffect(activeConflict) {
        if (activeConflict == null) selectedConflict = null
    }
    val todayWeek = vm.todayWeekNumber()
    val scope = rememberCoroutineScope()

    val pagerState = rememberPagerState(
        initialPage = (displayedWeek - 1).coerceIn(0, (totalWeeks - 1).coerceAtLeast(0)),
        pageCount = { totalWeeks.coerceAtLeast(1) }
    )
    var showWeekPicker by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState) {
        // The ViewModel owns initialization. A pager created before Room loads
        // must not write its initial placeholder page back over the real week.
        snapshotFlow { pagerState.settledPage }.drop(1).collect { page -> vm.setWeek(page + 1) }
    }

    LaunchedEffect(displayedWeek, totalWeeks) {
        val targetPage = (displayedWeek - 1).coerceIn(0, (totalWeeks - 1).coerceAtLeast(0))
        if (pagerState.currentPage != targetPage) {
            pagerState.scrollToPage(targetPage)
        }
    }

    val wallpaperBitmap = rememberWallpaperBitmap(settings.wallpaper)
    val wallpaperAxisStyle = rememberWallpaperAxisStyle(settings.wallpaper, wallpaperBitmap)
    androidx.compose.runtime.CompositionLocalProvider(LocalWallpaperActive provides (wallpaperBitmap != null),
        LocalWallpaperCardOpacity provides (settings.wallpaper?.normalized()?.cardOpacity ?: 1f)) {
        LiquidScrollablePage(wallpaperVisible = wallpaperBitmap != null, background = { WallpaperBackground(settings.wallpaper, wallpaperBitmap,
            it.testTag(if (wallpaperBitmap != null) "timetable-wallpaper-background" else "timetable-default-background")) }, topBarPadding = androidx.compose.foundation.layout.PaddingValues(0.dp), floatingTopBar = true, topBar = {
            WeekHeader(
                todayWeek = todayWeek,
                displayedWeek = displayedWeek,
                totalWeeks = totalWeeks,
                timetables = timetables,
                activeTimetableId = settings.timetableId,
                onSwitchTimetable = { vm.switchTimetable(it) },
                canPrev = pagerState.currentPage > 0,
                canNext = pagerState.currentPage < totalWeeks - 1,
                onPrev = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage - 1) } },
                onNext = { scope.launch { pagerState.animateScrollToPage(pagerState.currentPage + 1) } },
                onTitleClick = { showWeekPicker = true },
                filter = vm.weekFilter,
                onCycleFilter = {
                    val next = when (vm.weekFilter) {
                        WeekFilter.ALL -> WeekFilter.ODD
                        WeekFilter.ODD -> WeekFilter.EVEN
                        WeekFilter.EVEN -> WeekFilter.ALL
                    }
                    vm.setFilter(next)
                }
            )
        }) { pageInsets ->
                val direction = LocalLayoutDirection.current
                HorizontalPager(
                    state = pagerState,
                    // The root pager owns horizontal input until this page is fully
                    // active; a partially visible week pager must not steal its release.
                    userScrollEnabled = LocalBackLayerActive.current,
                    modifier = Modifier.fillMaxSize().padding(
                        start = pageInsets.calculateStartPadding(direction), end = pageInsets.calculateEndPadding(direction)
                    )
                ) { page ->
                    val week = page + 1
                    val visible = remember(courseIndex, settings.showNonCurrentWeek, vm.weekFilter, week) {
                        courseIndex.forWeek(week, settings.showNonCurrentWeek, vm.weekFilter)
                    }
                    TimetableGrid(
                        topContentPadding = pageInsets.calculateTopPadding(),
                        bottomContentPadding = bottomContentPadding + pageInsets.calculateBottomPadding(),
                        settings = settings,
                        semesterStart = settings.semesterStart,
                        displayedWeek = week,
                        visible = visible,
                        isTimeTodayColumn = todayWeek == week,
                        todayDay = vm.today.dayOfWeek.value,
                        onCourseTap = { sourceWeek = week; vm.showDetail(it) },
                        onCellTap = { day, section -> vm.openCellEditor(day, section) },
                        onAtBottomChanged = if (page == pagerState.currentPage) onAtBottomChanged else null,
                        onConflictTap = {
                            if (week == displayedWeek) {
                                sourceWeek = week
                                selectedConflict = it
                            }
                        },
                        axisStyle = wallpaperAxisStyle
                    )
                }
        }

    }
    if (showWeekPicker) {
        WeekPickerDialog(
            currentWeek = displayedWeek,
            todayWeek = todayWeek,
            totalWeeks = totalWeeks,
            onPick = { week ->
                showWeekPicker = false
                scope.launch { pagerState.scrollToPage(week - 1) }
            },
            onJumpToday = {
                showWeekPicker = false
                scope.launch { pagerState.animateScrollToPage(todayWeek - 1) }
            },
            onDismiss = { showWeekPicker = false }
        )
    }

    activeConflict?.let { block ->
        TimetableConflictPicker(block, onDismiss = { selectedConflict = null }, onSelect = { course ->
            selectedConflict = null
            // Resolve the occurrence again after the chooser's closing animation.
            courses.firstOrNull { it.id == course.id }?.let { vm.showDetail(it) }
        })
    }
    vm.detailCourse?.let { detail ->
        var adjusting by rememberSaveable(detail.id) { mutableStateOf(false) }
        CourseDetailDialog(
            course = detail,
            isNonCurrentWeek = !detail.visibleOnWeek(sourceWeek),
            onDismiss = { vm.closeDetail() },
            onEdit = { vm.openCourseEditor(detail) },
            onDelete = { vm.deleteCourse(detail) },
            onAdjust = { adjusting = true }
        )
        if (adjusting) {
            val app = LocalContext.current.applicationContext as CourseApp
            CourseOccurrenceDialog(detail, sourceWeek, settings, courses, onDismiss = { adjusting = false }) { target, reviewed ->
                app.database.changeOccurrence(detail, sourceWeek, target, settings, reviewed)
                vm.closeDetail()
            }
        }
    }
}

@Composable
private fun WeekHeader(
    todayWeek: Int,
    displayedWeek: Int,
    totalWeeks: Int,
    timetables: List<com.coursetable.app.data.Timetable>,
    activeTimetableId: Long,
    onSwitchTimetable: (Long) -> Unit,
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onTitleClick: () -> Unit,
    filter: WeekFilter,
    onCycleFilter: () -> Unit
) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .testTag("timetable-week-controls")
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val capsulePadding = if (maxWidth < 336.dp * fontScale) 8.dp else 10.dp
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = CapsuleArrangement,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (timetables.size > 1) {
                TimetableSelector(
                    timetables, activeTimetableId, onSwitchTimetable,
                    modifier = Modifier.weight(1f, fill = false),
                    horizontalPadding = capsulePadding
                )
            }
            WeekPickerChip(
                displayedWeek = displayedWeek,
                isTodayWeek = displayedWeek == todayWeek,
                onClick = onTitleClick,
                horizontalPadding = capsulePadding
            )
            if (timetables.size <= 1) {
                Spacer(Modifier.weight(1f))
            }
            FilterCycleButton(filter = filter, onClick = onCycleFilter, horizontalPadding = capsulePadding)
            WeekNavigationPill(
                canPrev = canPrev,
                canNext = canNext,
                onPrev = onPrev,
                onNext = onNext
            )
        }
    }
}

@Composable
private fun WeekPickerChip(
    displayedWeek: Int,
    isTodayWeek: Boolean,
    onClick: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 10.dp
) {
    val colors = MaterialTheme.colorScheme

    LiquidCapsuleSurface(
        modifier = Modifier.height(36.dp),
        onClick = onClick,
        preferTopChromeBackdrop = true
    ) {
        Row(
            Modifier
                .fillMaxHeight()
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isTodayWeek) {
                Box(
                    Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(colors.primary)
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                text = "第 $displayedWeek 周",
                style = MaterialTheme.typography.labelLarge,
                color = if (isTodayWeek) colors.primary else colors.onSurface,
                maxLines = 1,
                softWrap = false
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "▾",
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSurfaceVariant
            )
        }
    }
}

@Composable
internal fun TimetableSelector(
    timetables: List<com.coursetable.app.data.Timetable>,
    activeId: Long,
    onSwitch: (Long) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: androidx.compose.ui.unit.Dp = 10.dp
) {
    var expanded by remember { mutableStateOf(false) }
    var triggerHidden by remember { mutableStateOf(false) }
    var sourceRestoration by remember { mutableStateOf(0f) }
    val menuSource = rememberMenuSource()
    var pendingSwitch by remember { mutableStateOf<Long?>(null) }
    var anchorBounds by remember { mutableStateOf<Rect?>(null) }
    val active = timetables.firstOrNull { it.id == activeId } ?: timetables.firstOrNull()
    val colors = MaterialTheme.colorScheme

    Box(modifier) {
        LiquidCapsuleSurface(
            modifier = Modifier
                .height(36.dp)
                .graphicsLayer {
                    // Preserve the lens and shadow bounds while fading the real capsule back.
                    compositingStrategy = CompositingStrategy.ModulateAlpha
                    alpha = if (triggerHidden) sourceRestoration else 1f
                }
                .onGloballyPositioned { anchorBounds = it.boundsInRoot() },
            onClick = { expanded = true },
            preferTopChromeBackdrop = true
        ) {
            Row(
                Modifier
                    .fillMaxHeight()
                    .padding(horizontal = horizontalPadding)
                    .captureMenuSource(menuSource, triggerHidden),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = active?.name ?: "课表",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurface,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).widthIn(max = 60.dp)
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = "▾",
                    style = MaterialTheme.typography.labelLarge,
                    color = colors.onSurfaceVariant
                )
            }
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            anchorBounds = anchorBounds,
            alignment = DropdownMenuAlignment.START,
            sourceContent = menuSource,
            onSourceCovered = { triggerHidden = true },
            onSourceRestored = { sourceRestoration = it },
            onClosed = {
                triggerHidden = false
                pendingSwitch?.let(onSwitch)
                pendingSwitch = null
            }
        ) {
            timetables.forEach { table ->
                DropdownMenuItem(
                    text = {
                        Text(table.name)
                    },
                    onClick = {
                        expanded = false
                        pendingSwitch = table.id
                    },
                    selected = table.id == activeId
                )
            }
        }
    }
}

@Composable
private fun FilterCycleButton(
    filter: WeekFilter,
    onClick: () -> Unit,
    horizontalPadding: androidx.compose.ui.unit.Dp = 10.dp
) {
    val label = when (filter) {
        WeekFilter.ALL -> "全部"
        WeekFilter.ODD -> "单周"
        WeekFilter.EVEN -> "双周"
    }
    val isFiltered = filter != WeekFilter.ALL
    val colors = MaterialTheme.colorScheme
    val baseColor = if (isFiltered) colors.primary.copy(alpha = if (colors.isDark) 0.20f else 0.14f) else null
    val borderColor = if (isFiltered) colors.primary.copy(alpha = 0.45f) else null

    LiquidCapsuleSurface(
        modifier = Modifier.height(36.dp),
        onClick = onClick,
        baseColor = baseColor,
        borderColor = borderColor,
        preferTopChromeBackdrop = true
    ) {
        Row(
            Modifier
                .fillMaxHeight()
                .padding(horizontal = horizontalPadding),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center
        ) {
            Icon(
                Icons.Filled.FilterList,
                contentDescription = null,
                modifier = Modifier.size(14.dp),
                tint = if (isFiltered) colors.primary else colors.onSurfaceVariant
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = if (isFiltered) colors.primary else colors.onSurface,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
private fun WeekNavigationPill(
    canPrev: Boolean,
    canNext: Boolean,
    onPrev: () -> Unit,
    onNext: () -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val prevInteractionSource = remember { MutableInteractionSource() }
    val prevPressed by prevInteractionSource.collectIsPressedAsState()
    val prevProgress by animateFloatAsState(
        targetValue = if (prevPressed && canPrev) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 360f),
        label = "pillPrevPress"
    )

    val nextInteractionSource = remember { MutableInteractionSource() }
    val nextPressed by nextInteractionSource.collectIsPressedAsState()
    val nextProgress by animateFloatAsState(
        targetValue = if (nextPressed && canNext) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 360f),
        label = "pillNextPress"
    )

    val pillPressProgress = maxOf(prevProgress, nextProgress)

    LiquidCapsuleSurface(
        modifier = Modifier.height(36.dp),
        externalPressProgress = pillPressProgress,
        preferTopChromeBackdrop = true
    ) {
        Row(
            Modifier.fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .clip(RoundedCornerShape(topStart = 18.dp, bottomStart = 18.dp))
                    .clickable(
                        interactionSource = prevInteractionSource,
                        indication = null,
                        enabled = canPrev,
                        onClick = onPrev
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                    contentDescription = "上一周",
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            val scale = androidx.compose.ui.util.lerp(1f, 1.20f, prevProgress)
                            scaleX = scale
                            scaleY = scale
                        },
                    tint = colors.onSurface.copy(alpha = if (canPrev) 0.9f else 0.35f)
                )
            }
            Box(
                Modifier
                    .width(0.8.dp)
                    .height(14.dp)
                    .background(colors.glassBorder)
            )
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .width(34.dp)
                    .clip(RoundedCornerShape(topEnd = 18.dp, bottomEnd = 18.dp))
                    .clickable(
                        interactionSource = nextInteractionSource,
                        indication = null,
                        enabled = canNext,
                        onClick = onNext
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = "下一周",
                    modifier = Modifier
                        .size(18.dp)
                        .graphicsLayer {
                            val scale = androidx.compose.ui.util.lerp(1f, 1.20f, nextProgress)
                            scaleX = scale
                            scaleY = scale
                        },
                    tint = colors.onSurface.copy(alpha = if (canNext) 0.9f else 0.35f)
                )
            }
        }
    }
}

@Composable
internal fun TimetableGrid(
    topContentPadding: androidx.compose.ui.unit.Dp,
    bottomContentPadding: androidx.compose.ui.unit.Dp,
    settings: AppSettings,
    semesterStart: LocalDate,
    displayedWeek: Int,
    visible: List<TimetableCourseItem>,
    isTimeTodayColumn: Boolean,
    todayDay: Int,
    onCourseTap: (Course) -> Unit,
    onCellTap: (Int, Int) -> Unit,
    onAtBottomChanged: ((Boolean) -> Unit)?,
    onConflictTap: (TimetableCourseBlock) -> Unit = {},
    axisStyle: WallpaperAxisStyle? = null
) {
    val blocks = remember(visible) { timetableCourseBlocks(visible) }
    val timeColW = TIME_COL_DP.dp
    val slotH = SLOT_H_DP.dp
    val headerH = HEADER_H_DP.dp
    val vScroll = rememberContextScrollState(LocalTimetableScrollKey.current)
    val bottomThresholdPx = with(LocalDensity.current) { 8.dp.roundToPx() }
    val slots = settings.periods.size.coerceAtLeast(1)
    val periods = settings.periods
    val currentTime = remember { mutableStateOf(LocalTime.now()) }

    LaunchedEffect(isTimeTodayColumn, todayDay) {
        if (!isTimeTodayColumn || todayDay !in 1..7) return@LaunchedEffect
        while (true) {
            currentTime.value = LocalTime.now()
            delay(30_000L)
        }
    }

    val lineColor = MaterialTheme.colorScheme.outlineVariant
    val surfaceColor = if (LocalWallpaperActive.current) MaterialTheme.colorScheme.surface.copy(
        alpha = settings.wallpaper?.normalized()?.gridOpacity ?: .65f)
        else MaterialTheme.colorScheme.surface
    val containerCornerRadius = 12.dp
    val containerShape = RoundedCornerShape(containerCornerRadius)
    val viewportShape = RoundedCornerShape(
        topStart = containerCornerRadius,
        topEnd = containerCornerRadius
    )

    val currentOnAtBottomChanged by rememberUpdatedState(onAtBottomChanged)
    LaunchedEffect(vScroll, onAtBottomChanged != null, bottomThresholdPx) {
        if (onAtBottomChanged == null) return@LaunchedEffect
        snapshotFlow {
            vScroll.maxValue > 0 && vScroll.value >= (vScroll.maxValue - bottomThresholdPx).coerceAtLeast(0)
        }.collect { currentOnAtBottomChanged?.invoke(it) }
    }

    Column(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .testTag("timetable-scroll")
                .padding(horizontal = 8.dp)
                .clip(viewportShape)
                .verticalScroll(vScroll)
                .padding(
                    top = topContentPadding + 8.dp,
                    bottom = bottomContentPadding + 8.dp
                )
        ) {
            val viewportW = maxWidth
            val dayW = (viewportW - timeColW) / 7
            val gridW = viewportW
            val highlightToday = isTimeTodayColumn && todayDay in 1..7

            Box(
                Modifier
                    .width(gridW)
                    .height(headerH + slotH * slots)
                    .clip(containerShape)
                    .background(surfaceColor)
                    .drawBehind {
                        val hh = headerH.toPx()
                        axisStyle?.let {
                            drawRect(it.scrim, size = Size(size.width, hh))
                            drawRect(it.scrim, topLeft = Offset(0f, hh), size = Size(timeColW.toPx(), size.height - hh))
                        }
                        drawLine(lineColor, Offset(0f, hh), Offset(size.width, hh), 1.dp.toPx())
                    }
            ) {
                Row(Modifier.width(gridW).height(headerH).testTag("timetable-weekdays")) {
                    Spacer(Modifier.size(timeColW, headerH))
                    repeat(7) { dayIndex ->
                        val day = dayIndex + 1
                        val date = runCatching {
                            WeekUtils.dateOfWeek(semesterStart, displayedWeek, day).format(DATE_FMT)
                        }.getOrDefault("")
                        TimetableDayHeader(
                            label = WEEKDAY_NAMES[dayIndex],
                            date = date,
                            isToday = highlightToday && day == todayDay,
                            axisStyle = axisStyle,
                            modifier = Modifier.width(dayW).height(headerH)
                        )
                    }
                }
                Box(
                    Modifier
                        .offset(y = headerH)
                        .width(gridW)
                        .height(slotH * slots)
                ) {
                    Column(Modifier.width(timeColW)) {
                        repeat(slots) { row ->
                            Box(
                                Modifier
                                    .width(timeColW)
                                    .height(slotH),
                                contentAlignment = Alignment.Center
                            ) {
                                val period = periods.getOrNull(row)
                                TimetablePeriodLabel(
                                    axisStyle = axisStyle,
                                    section = row + 1,
                                    startTime = period?.start?.toString()?.substring(0, 5),
                                    endTime = period?.end?.toString()?.substring(0, 5),
                                    modifier = Modifier.fillMaxSize()
                                )
                            }
                        }
                    }

                    Box(
                        Modifier
                            .offset(x = timeColW)
                            .size(width = dayW * 7, height = slotH * slots)
                            .pointerInput(slots, dayW, timeColW) {
                                detectTapGestures { offset ->
                                    val day = (offset.x / dayW.toPx()).toInt() + 1
                                    val section = (offset.y / slotH.toPx()).toInt() + 1
                                    if (day in 1..7 && section in 1..slots) {
                                        onCellTap(day, section)
                                    }
                                }
                            }
                    )

                    blocks.forEach { block ->
                        key(block.key) {
                            if (block.items.size == 1) {
                                val item = block.items.single()
                                TimetableCourse(item, highlightToday && item.course.dayOfWeek == todayDay,
                                    currentTime, periods, timeColW, dayW, slotH, settings, onCourseTap)
                            } else {
                                TimetableConflictCardSurface(block,
                                    Modifier.offset(
                                        x = dayW * (block.dayOfWeek - 1) + timeColW + 1.5.dp,
                                        y = slotH * (block.startSection - 1) + 1.5.dp
                                    ).size(dayW - 3.dp, slotH * block.duration - 3.dp),
                                    onClick = { onConflictTap(block) })
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimetableCourse(
    item: TimetableCourseItem,
    today: Boolean,
    currentTime: State<LocalTime>,
    periods: List<PeriodTime>,
    timeColW: androidx.compose.ui.unit.Dp,
    dayW: androidx.compose.ui.unit.Dp,
    slotH: androidx.compose.ui.unit.Dp,
    settings: AppSettings,
    onCourseTap: (Course) -> Unit
) {
    // Only today's scheduled cards observe the clock. A time tick must not
    // recompose the whole grid, its date headers or the other course cards.
    val progress = if (today && item.scheduledThisWeek) {
        PeriodUtils.calculateCourseProgress(item.course.startSection, item.course.duration,
            periods, currentTime.value)
    } else null
    CourseCard(item.course, timeColW, dayW, slotH, settings,
        dimmed = !item.scheduledThisWeek, progress = progress, onClick = { onCourseTap(item.course) })
}

@Composable
private fun CourseCard(
    course: Course,
    timeColW: androidx.compose.ui.unit.Dp,
    dayW: androidx.compose.ui.unit.Dp,
    slotH: androidx.compose.ui.unit.Dp,
    settings: AppSettings,
    dimmed: Boolean,
    progress: Float? = null,
    onClick: () -> Unit
) {
    val x = dayW * (course.dayOfWeek - 1) + timeColW + 1.5.dp
    val y = slotH * (course.startSection - 1) + 1.5.dp
    val accent = Color.fromStoredLong(course.color)
    TimetableCourseCardSurface(
        name = course.name,
        teacher = course.teacher,
        location = course.location,
        accent = accent,
        duration = course.duration,
        alignLeft = settings.cardAlignLeft,
        showTeacher = settings.cardShowTeacher,
        showLocation = settings.cardShowLocation,
        locationFirst = settings.cardLocationFirst,
        dimmed = dimmed,
        progress = progress,
        onClick = onClick,
        modifier = Modifier
            .offset(x = x, y = y)
            .size(width = dayW - 3.dp, height = slotH * course.duration - 3.dp)
    )
}

@Composable
private fun WeekPickerDialog(
    currentWeek: Int,
    todayWeek: Int,
    totalWeeks: Int,
    onPick: (Int) -> Unit,
    onJumpToday: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            SheetHeader(
                title = "选择周次",
                subtitle = "当前第 $currentWeek 周 · 共 $totalWeeks 周"
            )
            Column(
                Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (todayWeek in 1..totalWeeks) {
                    Button(
                        onClick = onJumpToday,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            Icons.Filled.Today,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("回到本周（第 $todayWeek 周）")
                    }
                }
                val weeks = (1..totalWeeks).toList()
                weeks.chunked(5).forEach { rowWeeks ->
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        rowWeeks.forEach { week ->
                            val isCurrent = week == currentWeek
                            val isToday = week == todayWeek
                            val bg = when {
                                isCurrent -> MaterialTheme.colorScheme.primary
                                isToday -> MaterialTheme.colorScheme.primaryContainer
                                else -> MaterialTheme.colorScheme.surface
                            }
                            val fg = when {
                                isCurrent -> MaterialTheme.colorScheme.onPrimary
                                isToday -> MaterialTheme.colorScheme.onPrimaryContainer
                                else -> MaterialTheme.colorScheme.onSurface
                            }
                            Box(
                                Modifier
                                    .weight(1f)
                                    .height(44.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(bg)
                                    .border(
                                        1.dp,
                                        if (isCurrent || isToday) Color.Transparent
                                        else MaterialTheme.colorScheme.outlineVariant,
                                        RoundedCornerShape(8.dp)
                                    )
                                    .clickable { onPick(week) },
                                contentAlignment = Alignment.Center
                            ) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        text = "$week",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = if (isCurrent || isToday) FontWeight.Bold else FontWeight.Normal,
                                        color = fg
                                    )
                                    if (isToday) {
                                        Text(
                                            text = "本周",
                                            fontSize = 10.sp,
                                            lineHeight = 11.sp,
                                            color = fg.copy(alpha = 0.85f)
                                        )
                                    }
                                }
                            }
                        }
                        repeat(5 - rowWeeks.size) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) { Text("取消") }
            }
        }
    }
}

@Composable
internal fun CourseDetailDialog(
    course: Course,
    isNonCurrentWeek: Boolean = false,
    onDismiss: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onAdjust: (() -> Unit)? = null
) {
    val cardColor = Color.fromStoredLong(course.color)
    var showDeleteConfirm by remember { mutableStateOf(false) }
    if (showDeleteConfirm) DeleteConfirmationDialog("删除此时段？", "删除「${course.name}」的当前上课时段？",
        onDismiss = { showDeleteConfirm = false }, onConfirm = { showDeleteConfirm = false; onDelete() })
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(bottom = 12.dp)
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    Modifier
                        .size(12.dp)
                        .clip(CircleShape)
                        .background(cardColor)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = course.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (isNonCurrentWeek) {
                    Spacer(Modifier.width(8.dp))
                    Surface(
                        shape = LiquidButtonShape,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
                    ) {
                        Text(
                            text = "非本周",
                            fontSize = 11.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            // The sheet already supplies the material; keep detail rows on that
            // same surface instead of adding a second, whiter panel in the middle.
            Box(Modifier.padding(horizontal = 20.dp)) {
                Column(
                    Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    DetailRow(Icons.Filled.Person, "教师", course.teacher)
                    DetailRow(Icons.Filled.LocationOn, "地点", course.location)
                    DetailRow(
                        Icons.Filled.Schedule,
                        "时间",
                        "${WEEKDAY_NAMES.getOrNull(course.dayOfWeek - 1) ?: ""} " +
                            "第${course.startSection}-${course.startSection + course.duration - 1}节  " +
                            weekRangeText(course)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { showDeleteConfirm = true }) {
                    Icon(Icons.Filled.Delete, "删除当前时段", Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.weight(1f))
                if (onAdjust != null && !isNonCurrentWeek) {
                    FilledTonalButton(onClick = onAdjust, modifier = Modifier.testTag("course-adjust-once")) {
                        Text("调整本次")
                    }
                    Spacer(Modifier.width(8.dp))
                }
                Button(onClick = onEdit) {
                    Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("编辑")
                }
            }
        }
    }
}

@Composable
private fun DetailRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    value: String
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        ListItemIcon(icon)
        Spacer(Modifier.width(ListItemDefaults.IconGap))
        Text(
            text = label,
            modifier = Modifier.width(40.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value.ifBlank { "未填写" },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
    }
}

private fun weekRangeText(course: Course): String {
    return course.weeksLabel()
}
