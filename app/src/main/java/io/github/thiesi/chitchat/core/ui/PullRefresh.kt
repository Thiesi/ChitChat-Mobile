package io.github.thiesi.chitchat.core.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.pullToRefresh
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier

/**
 * A list that can be pulled down to refresh. [onRefresh] is the screen's own explicit refresh, and the spinner shows only
 * for a refresh that was pulled. [isBusy] is read after it, so a refresh that was refused lets the spinner go at once.
 * Pulling needs a finger: a screen keeps a Refresh button for a keyboard, a switch and TalkBack.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PullRefreshList(busy: Boolean, isBusy: () -> Boolean, enabled: Boolean, onRefresh: () -> Unit, content: @Composable () -> Unit) {
    val state = rememberPullToRefreshState()
    var pulled by remember { mutableStateOf(false) }
    val current by rememberUpdatedState(isBusy)
    LaunchedEffect(pulled, busy) { if (pulled && !current()) pulled = false }
    Box(Modifier.fillMaxSize().pullToRefresh(isRefreshing = pulled, state = state, enabled = enabled) { pulled = true; onRefresh() }) {
        content()
        PullToRefreshDefaults.Indicator(state, isRefreshing = pulled, modifier = Modifier.align(Alignment.TopCenter))
    }
}
