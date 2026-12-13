package io.github.beaverdamdemo.dieselobd.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalConfiguration

/**
 * Screen classes the layout adapts to. A phone keeps the phone layout in both orientations;
 * a tablet (shortest side 600 dp or more, e.g. a 7–8" tablet on the dashboard) gets more
 * tiles, the RPM × load map beside them and side-by-side panes.
 */
object ScreenSize {
    /** Shortest side of a 7" tablet. */
    private const val TABLET_MIN_DP = 600

    @Composable
    fun isTablet(): Boolean = LocalConfiguration.current.smallestScreenWidthDp >= TABLET_MIN_DP

    @Composable
    fun isLandscape(): Boolean = LocalConfiguration.current.let { it.screenWidthDp > it.screenHeightDp }

    /** Tablet held sideways: panes next to each other. */
    @Composable
    fun isTabletLandscape(): Boolean = isTablet() && isLandscape()
}
