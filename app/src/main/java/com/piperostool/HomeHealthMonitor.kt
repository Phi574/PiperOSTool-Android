package com.piperostool

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class HomeHealthSnapshot(
    val running: Boolean = false,
    val currentTitle: String? = null,
    val items: List<InfoHealthItem> = emptyList(),
    val completedAt: Long = 0L
)

/** Runs the same checks as Info, sequentially, after the home screen is available. */
internal object HomeHealthMonitor {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mutableState = MutableStateFlow(HomeHealthSnapshot())
    val state = mutableState.asStateFlow()

    fun start(context: Context, force: Boolean = false) {
        if (mutableState.value.running || (!force && mutableState.value.completedAt != 0L)) return
        val app = context.applicationContext
        mutableState.value = HomeHealthSnapshot(running = true)
        InfoConnectivityChecker.check(
            app,
            force = force,
            onUpdate = { item, items ->
                mutableState.value = HomeHealthSnapshot(
                    running = true,
                    currentTitle = item.title.takeIf { item.state == InfoHealthState.CHECKING },
                    items = items
                )
            },
            onComplete = { items ->
                val title = app.getString(R.string.startup_update_title)
                val checking = InfoHealthItem("update", title, app.getString(R.string.info_health_checking_item), InfoHealthState.CHECKING)
                mutableState.value = HomeHealthSnapshot(true, title, items + checking)
                scope.launch {
                    val result = if (!NetworkAccess.isOnline(app)) {
                        InfoHealthItem("update", title, app.getString(R.string.info_health_no_internet), InfoHealthState.WARNING)
                    } else {
                        try {
                            val releases = withTimeoutOrNull(20_000L) { AppUpdateRepository.releases() }
                            if (releases == null) {
                                InfoHealthItem("update", title, app.getString(R.string.startup_update_list_failure), InfoHealthState.WARNING)
                            } else {
                                val next = AppUpdateRepository.nextRelease(
                                    releases, AppVersion.name(app), AppUpdateRepository.Channel.STABLE
                                )
                                if (next != null) InfoHealthItem(
                                    "update", title, app.getString(R.string.startup_update_available, next.tag), InfoHealthState.WARNING
                                ) else InfoHealthItem(
                                    "update", title, app.getString(R.string.startup_latest_version), InfoHealthState.HEALTHY
                                )
                            }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            InfoHealthItem("update", title, app.getString(R.string.startup_update_list_failure), InfoHealthState.WARNING)
                        }
                    }
                    mutableState.value = HomeHealthSnapshot(
                        items = items + result,
                        completedAt = System.currentTimeMillis()
                    )
                }
            }
        )
    }
}
