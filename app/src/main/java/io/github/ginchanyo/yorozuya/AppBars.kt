package io.github.ginchanyo.yorozuya

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp

// The app's frame around the tab content: the message bubble and the bottom bar. Both are slots of
// AppScaffold's Scaffold; they only draw and report taps, the state they show lives in AppScaffold

// Custom look instead of the default full-width Snackbar: a small pill sized to its text.
// SnackbarHost's trailing lambda is called for each message; data.visuals.message - the text given to showSnackbar.
// Scaffold places the host above bottomBar and centers it horizontally
@Composable
fun PillSnackbarHost(state: SnackbarHostState) {
    SnackbarHost(state) { data ->
        // No width modifier - Surface is only as wide as its text, that's what makes it small.
        // RoundedCornerShape(50) - 50 percent of the height, fully round ends (4.dp would be a fixed radius).
        // inverseSurface/inverseOnSurface - same colors the default Snackbar uses (dark bubble in light theme).
        // contentColor - Text inside takes it automatically, no color = needed
        Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            Text(
                text = data.visuals.message,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
        }
    }
}

// Mini player stacked above the navigation bar. Scaffold measures the whole bottomBar, so its innerPadding
// grows by the bar's height automatically and screens need no manual bottom padding.
// A tap on the mini player is the same as tapping the "Now" tab - one callback, so the two can't drift apart
// (they once did: the mini player switched the tab but left Settings open on top of it)
@Composable
fun AppBottomBar(
    currentTab: Tab,
    currentTrack: Track?,
    player: PlayerState,
    onTabClick: (Tab) -> Unit,
) {
    Column {
        // Hidden on the "Now" tab: that screen already shows the same controls
        if (currentTrack != null && currentTab != Tab.NOW_PLAYING) {
            NowPlayingBar(
                track = currentTrack,
                isPlaying = player.isPlaying,
                onPreviousClick = { player.previous() },
                onNextClick = { player.next() },
                onPlayPauseClick = { player.togglePlayPause() },
                onClick = { onTabClick(Tab.NOW_PLAYING) },
                player = player
            )
        }
        // Default height is 80dp. NavigationBar adds the system gesture bar inset inside its own height,
        // so a plain height(68.dp) would squeeze the icons - add the inset on top.
        // asPaddingValues() turns insets into dp paddings; calculateBottomPadding() - the bottom one
        NavigationBar(
            modifier = Modifier.height(
                68.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
            )
        ) {
            // entries - list of all enum values in declaration order (like Enum.GetValues in C#)
            Tab.entries.forEach { tab ->
                NavigationBarItem(
                    selected = currentTab == tab,
                    onClick = { onTabClick(tab) },
                    // painterResource - loads the vector drawable by its id; Icon tints it with the theme color
                    // (selected/unselected colors come from NavigationBarItem)
                    icon = {
                        Icon(
                            painter = painterResource(tab.icon),
                            contentDescription = tab.label
                        )
                    },
                    label = null
                )
            }
        }
    }
}
