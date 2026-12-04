package top.kiespro.stdu.ui.misc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.LocalLibrary
import androidx.compose.material.icons.outlined.MeetingRoom
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.School
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import top.kiespro.stdu.data.TermCalculator
import top.kiespro.stdu.data.model.campusById
import top.kiespro.stdu.ui.MainViewModel
import top.kiespro.stdu.ui.navigation.PageStack
import top.kiespro.stdu.ui.profile.SettingsHint
import top.kiespro.stdu.ui.profile.SettingsItem
import top.kiespro.stdu.ui.profile.SettingsPage
import top.kiespro.stdu.ui.profile.SettingsSection
import top.kiespro.stdu.ui.profile.SettingsTheme
import top.kiespro.stdu.ui.theme.InkDark
import top.kiespro.stdu.ui.theme.appBackground

internal enum class MiscPage(val title: String) {
    HOME("杂项"),
    EMPTY_CLASSROOM("空教室"),
    GRADES("成绩查询"),
    LIBRARY("图书系统"),
}

@Composable
fun MiscScreen(mainViewModel: MainViewModel, miscViewModel: MiscViewModel) {
    val mainState by mainViewModel.state.collectAsStateWithLifecycle()
    val miscState by miscViewModel.state.collectAsStateWithLifecycle()
    val currentTerm = mainState.term ?: TermCalculator.autoTerm()
    val scheduleHasLongshan = mainState.schedule?.courses?.takeIf { it.isNotEmpty() }?.any { "龙山" in it.campus }
    val preferredCampusId = mainState.settings.effectiveCampusId(scheduleHasLongshan)
    val preferredCampus = campusById(preferredCampusId)

    LaunchedEffect(mainState.settings.account, currentTerm, preferredCampusId) {
        miscViewModel.enter(
            currentTerm = currentTerm,
            currentWeek = mainState.week,
            preferredCampusId = preferredCampusId,
        )
    }

    val pageStateHolder = rememberSaveableStateHolder()
    var stack by rememberSaveable { mutableStateOf(listOf(MiscPage.HOME.name)) }
    fun go(next: MiscPage) {
        if (stack.lastOrNull() != next.name) stack = stack + next.name
    }
    fun back() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }

    SettingsTheme {
        PageStack(stack, ::back) { key ->
            val page = runCatching { MiscPage.valueOf(key) }.getOrDefault(MiscPage.HOME)
            pageStateHolder.SaveableStateProvider(page.name) {
                when (page) {
                    MiscPage.HOME -> {
                        SettingsPage(page.title, onBack = null) {
                            SettingsSection("教务与学习") {
                                SettingsItem(
                                    title = "空教室",
                                    icon = Icons.Outlined.MeetingRoom,
                                    subtitle = "直接展示${preferredCampus.shortName}当前时段全部空闲教室",
                                    value = preferredCampus.shortName,
                                    divider = true,
                                ) { go(MiscPage.EMPTY_CLASSROOM) }
                                SettingsItem(
                                    title = "成绩查询",
                                    icon = Icons.Outlined.School,
                                    subtitle = "正方教务各学期成绩、绩点与加权均分",
                                    value = if (miscState.grades.isNotEmpty()) "${miscState.grades.size} 门" else null,
                                ) { go(MiscPage.GRADES) }
                            }
                            SettingsSection("图书系统") {
                                SettingsItem(
                                    title = "馆藏检索与借阅",
                                    icon = Icons.Outlined.LocalLibrary,
                                    subtitle = "馆藏书目查询与借阅统计",
                                    value = miscState.libraryStats?.let { "在借 ${it.borrowCount} 册" },
                                ) { go(MiscPage.LIBRARY) }
                            }
                            SettingsHint("默认校区可在「我的 → 所在校区」中切换；快递取件已移至「服务 → 快递」。")
                        }
                    }

                    MiscPage.EMPTY_CLASSROOM -> {
                        LaunchedEffect(currentTerm, preferredCampusId) {
                            miscViewModel.ensureEmptyClassroomsLoaded(currentTerm)
                        }
                        MiscSubPage(
                            title = page.title,
                            onBack = ::back,
                            trailing = {
                                IconButton(
                                    onClick = { miscViewModel.queryEmptyClassrooms(currentTerm) },
                                    enabled = !miscState.roomsLoading,
                                ) {
                                    Icon(Icons.Outlined.Refresh, "刷新", tint = InkDark, modifier = Modifier.size(22.dp))
                                }
                            },
                        ) {
                            EmptyClassroomPanel(
                                state = miscState,
                                currentTerm = currentTerm,
                                maxWeeks = mainState.settings.termWeeks,
                                onSelectCampus = { miscViewModel.selectCampus(it, currentTerm) },
                                onSelectBuildingName = miscViewModel::selectBuildingName,
                                onSelectRoomType = { miscViewModel.selectRoomType(it, currentTerm) },
                                onSelectWeek = { miscViewModel.selectRoomWeek(it, mainState.settings.termWeeks, currentTerm) },
                                onSelectDay = { miscViewModel.selectRoomDay(it, currentTerm) },
                                onTogglePeriod = { miscViewModel.togglePeriod(it, currentTerm) },
                                onSetPeriods = { miscViewModel.setPeriods(it, currentTerm) },
                                onKeywordChange = miscViewModel::setRoomKeyword,
                            )
                        }
                    }

                    MiscPage.GRADES -> {
                        MiscSubPage(
                            title = page.title,
                            onBack = ::back,
                        ) {
                            GradesPanel(
                                state = miscState,
                                onRefresh = miscViewModel::refreshGrades,
                                onSelectTerm = miscViewModel::selectGradeTerm,
                            )
                        }
                    }

                    MiscPage.LIBRARY -> {
                        LaunchedEffect(mainState.settings.account) {
                            miscViewModel.ensureLibraryEntered()
                        }
                        MiscSubPage(
                            title = page.title,
                            onBack = ::back,
                            trailing = {
                                IconButton(
                                    onClick = miscViewModel::refreshLibraryStats,
                                    enabled = !miscState.libraryStatsLoading,
                                ) {
                                    Icon(Icons.Outlined.Refresh, "刷新借阅统计", tint = InkDark, modifier = Modifier.size(22.dp))
                                }
                            },
                        ) {
                            LibraryPanel(
                                state = miscState,
                                onRefreshStats = miscViewModel::refreshLibraryStats,
                                onKeywordChange = miscViewModel::setLibraryKeyword,
                                onSearch = miscViewModel::searchLibrary,
                                onSelectField = miscViewModel::selectLibraryField,
                                onSelectCampusScope = miscViewModel::selectLibraryCampusScope,
                                onSelectLocation = miscViewModel::selectLibraryLocation,
                                onSelectDocType = miscViewModel::selectLibraryDocType,
                                onSelectSortField = miscViewModel::selectLibrarySortField,
                                onLoadMore = miscViewModel::loadMoreLibrary,
                                onOpenBook = miscViewModel::openBookHoldings,
                                onDismissBook = miscViewModel::dismissBookHoldings,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiscSubPage(
    title: String,
    onBack: () -> Unit,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier
            .fillMaxSize()
            .background(appBackground())
            .statusBarsPadding(),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Outlined.ArrowBack, "返回", tint = InkDark, modifier = Modifier.size(24.dp))
            }
            Text(
                title,
                color = InkDark,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            trailing?.invoke()
        }
        content()
    }
}
