package com.kisaanmadad.app.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kisaanmadad.app.data.remote.ApiException
import com.kisaanmadad.app.ui.theme.Danger
import com.kisaanmadad.app.ui.theme.Forest600

/** Result of a backend call driven from composition. [data] resets when the keys change. */
class RemoteState<T>(val data: T?, val loading: Boolean, val error: ApiException?, val retry: () -> Unit)

/** Runs [load] whenever [keys] change (or [RemoteState.retry] is called) and exposes its state. */
@Composable
fun <T> rememberRemote(vararg keys: Any?, load: suspend () -> T): RemoteState<T> {
    var attempt by remember { mutableIntStateOf(0) }
    var data by remember(*keys) { mutableStateOf<T?>(null) }
    var loading by remember(*keys) { mutableStateOf(true) }
    var error by remember(*keys) { mutableStateOf<ApiException?>(null) }
    LaunchedEffect(*keys, attempt) {
        loading = true
        error = null
        try {
            data = load()
        } catch (e: ApiException) {
            error = e
        } finally {
            loading = false
        }
    }
    return RemoteState(data, loading, error) { attempt++ }
}

/** Placeholder card body while a [RemoteState] has no data: a spinner, or the error with Retry. */
@Composable
fun RemotePlaceholder(state: RemoteState<*>, what: String, height: Dp = 220.dp) {
    val error = state.error
    if (error != null && !state.loading) {
        InfoBanner(
            title = "Couldn't load $what",
            text = error.message,
            icon = Icons.Rounded.CloudOff,
            color = Danger,
            action = "Retry",
            onAction = state.retry,
        )
    } else {
        KmCard {
            Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = Forest600, modifier = Modifier.size(32.dp))
            }
        }
    }
}
