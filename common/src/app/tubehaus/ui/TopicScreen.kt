package app.tubehaus.ui

import androidx.compose.foundation.layout.width
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.tubehaus.engine.Item
import app.tubehaus.engine.Video
import app.tubehaus.engine.YouTube
import kotlinx.coroutines.launch






val TOPICS = linkedMapOf(
    "Music" to "UC-9-kyTW8ZkZNDHQJ6FgpwQ",
    "Live" to "UC4R8DWoMoI7CAwX8_LjQHig",
    "News" to "UCYfdidRxbB8Qhf0Nx7ioOYw",
    "Sports" to "UCEgdi0XIXXZ-qJOFPf4JSKw",
    "Learning" to "UCtFRv9O2AHqOZjjynzrv-xg",
    "Gaming" to "UCOpNcN46UbXVtpKMrmU4Abg",
    "Fashion & beauty" to "UCrpQ4p1Ql_hG8rKXIKM1MOQ",
)

val TOP_TOPICS = listOf("Live")


fun Screen.underHome(): Boolean = this == Screen.Home || this == Screen.Subs || (this is Screen.Topic && key in TOP_TOPICS)

@Composable
fun TopicScreen(app: AppState, key: String) {
    val id = TOPICS[key] ?: return
    val scope = rememberCoroutineScope()
    val pager = rememberPager("topic:$key", { YouTube.channel(id, null as String?).items }, { YouTube.browseMore(it) })
    val noShorts = app.noShorts
    val items: List<Item> = pager.items.filter { !(noShorts && it is Video && it.short) && !(it is Video && it.members) }
    val titled = key !in TOP_TOPICS || app.platform.tv
    when {
        items.isEmpty() && pager.error != null -> Problem(pager.error!!) { scope.launch { pager.load() } }
        items.isEmpty() && (pager.loading || !pager.started) -> Skeleton()
        items.isEmpty() && pager.started && !pager.loading -> Column {
            if (titled) SectionTitle(tr(key))
            Empty(tr("YouTube shows nothing here for your region"))
        }
        else -> ItemGrid(
            items, app, loading = pager.loading, onEnd = { pager.loadMore() },
            header = { if (titled) SectionTitle(tr(key)) },
        )
    }
}





@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopTabs(app: AppState) {
    val root = app.stack.firstOrNull() ?: Screen.Home
    val discover = !app.store.settings.value.homeOff
    val onHome = root == Screen.Home && discover && !app.store.settings.value.kids
    val screens = buildList<Pair<Screen, String>> {
        if (!onHome) add(Screen.Home to tr("Home"))
        if (discover) for (k in TOP_TOPICS) add(Screen.Topic(k) to tr(k))
    }
    var more by remember { mutableStateOf(false) }
    val open = screens.indexOfFirst { it.first == root }.let { if (onHome) -1 else it.coerceAtLeast(0) }
    androidx.compose.foundation.layout.Row(
        Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState())
            .padding(horizontal = if (LocalCompact.current) 12.dp else 16.dp, vertical = 6.dp),
        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        if (onHome) {
            Chip(app.discover, onClick = { HomeCtl.show(true) }, label = "", icon = Sym.Explore.outline, iconLabel = tr("Discover"))
            Chip(!app.discover, onClick = { HomeCtl.show(false) }, label = tr("All"))
        }
        screens.forEachIndexed { i, (s, label) -> TopTab(i == open, label) { app.go(s) } }
        if (discover) Box {
            TopTab(false, tr("More")) { more = true }
            DropdownMenu(more, onDismissRequest = { more = false }) {
                for (k in TOPICS.keys) if (k !in TOP_TOPICS) DropdownMenuItem(
                    text = { Text(tr(k)) },
                    onClick = { more = false; app.go(Screen.Topic(k)) },
                    modifier = Modifier.padding(end = 24.dp),
                )
            }
        }

    }
}


@Composable
private fun TopTab(selected: Boolean, label: String, onClick: () -> Unit) {
    Chip(selected, onClick = onClick, label = label, icon = null)
}
