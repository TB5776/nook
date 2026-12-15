package app.nook.home

import app.nook.NookApp
import kotlinx.coroutines.flow.MutableStateFlow

/** For builds made without Google's Home SDK. */
internal fun homeLink(@Suppress("UNUSED_PARAMETER") app: NookApp): HomeLink = object : HomeLink {
    override val state = MutableStateFlow(HomeLink.State.Unavailable("This copy of Nook was built without Google’s Home tools, so it can’t control anything yet."))
    override suspend fun connect() = state.value.why
    override suspend fun change(id: String, change: Change) = false
}
