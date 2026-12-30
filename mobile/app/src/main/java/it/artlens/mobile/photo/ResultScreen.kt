package it.artlens.mobile.photo

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import it.artlens.mobile.ActionButton
import it.artlens.mobile.R
import it.artlens.mobile.ScreenTitle
import it.artlens.mobile.catalog.ArtworkCardDto
import it.artlens.mobile.isLandscape
import it.artlens.mobile.testtools.PhotoDetails

/** What is happening to the last photo, then what was found. The test tools can send more photos: one is shown at a time. */
@Composable
fun ResultScreen(viewModel: PhotoViewModel, onRetake: () -> Unit, onShowOnMap: (ArtworkCardDto) -> Unit, onBack: () -> Unit) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var chosen by rememberSaveable { mutableIntStateOf(1) }
    val result = state.results.find { it.number == chosen } ?: state.results.firstOrNull()
    val waiting = if (result == null) state.analyzing else result.case == ResultCase.WAITING
    val scroll = rememberScrollState()
    // With a large text the last step would be hidden: follow it, then go back to the top for the result.
    val target = if (waiting) scroll.maxValue else 0
    LaunchedEffect(waiting, target) { scroll.animateScrollTo(target) }
    Scaffold(
        topBar = {
            ScreenTitle(stringResource(if (waiting) R.string.result_searching else R.string.result_title), onBack) {
                if (result != null && !waiting) Menu(result, onPicture = { viewModel.declarePicture(result.number) })
            }
        },
        bottomBar = {
            if (result != null) {
                Buttons(result) { action ->
                    when (action) {
                        ResultAction.CANCEL -> viewModel.cancelSearch(result.number)
                        ResultAction.RETAKE -> onRetake()
                        ResultAction.SEND_ANYWAY, ResultAction.RETRY -> viewModel.retry(result.number)
                        ResultAction.SHOW_ON_MAP -> result.card?.let(onShowOnMap)
                        ResultAction.REFUSE -> viewModel.refuseArtwork(result.number)
                    }
                }
            }
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).verticalScroll(scroll).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (state.results.size > 1) Numbers(state.results, result?.number, onChoose = { chosen = it })
            when {
                waiting -> Waiting(result)
                result != null -> Found(result)
                // Android closed the app in the background: the photo was only in memory.
                else -> Text(stringResource(R.string.result_none))
            }
        }
    }
}

/** Side by side when the phone is turned: one below the other, only the image would be visible. */
@Composable
fun PictureAndText(picture: @Composable () -> Unit, text: @Composable () -> Unit) {
    if (isLandscape()) {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Column(Modifier.weight(1f)) { picture() }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) { text() }
        }
    } else {
        picture()
        text()
    }
}

@Composable
private fun Numbers(results: List<PhotoResult>, shown: Int?, onChoose: (Int) -> Unit) =
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        results.forEach {
            FilterChip(it.number == shown, { onChoose(it.number) }, label = { Text(stringResource(R.string.result_photo, it.number)) })
        }
    }

/** Always visible and close to the thumb. Side by side when the phone is turned, to leave more space above. */
@Composable
private fun Buttons(result: PhotoResult, onClick: (ResultAction) -> Unit) {
    val actions = result.actions
    if (actions.isEmpty()) return
    val modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    if (isLandscape()) {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEach { ResultButton(it, result.case, Modifier.weight(1f), onClick) }
        }
    } else {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            actions.forEach { ResultButton(it, result.case, Modifier.fillMaxWidth(), onClick) }
        }
    }
}

@Composable
private fun ResultButton(action: ResultAction, case: ResultCase, modifier: Modifier, onClick: (ResultAction) -> Unit) {
    val text = when (action) {
        ResultAction.CANCEL -> R.string.cancel
        ResultAction.RETAKE -> if (case == ResultCase.NOT_SENT) R.string.photo_redo else R.string.photo_retake
        ResultAction.SEND_ANYWAY -> R.string.photo_send_anyway
        ResultAction.RETRY -> R.string.retry
        ResultAction.SHOW_ON_MAP -> R.string.show_on_map
        ResultAction.REFUSE -> R.string.result_refuse
    }
    ActionButton(stringResource(text), { onClick(action) }, modifier, main = action in MAIN_ACTIONS)
}

private val MAIN_ACTIONS = setOf(ResultAction.RETAKE, ResultAction.RETRY, ResultAction.SHOW_ON_MAP)

@Composable
private fun Menu(result: PhotoResult, onPicture: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    var details by rememberSaveable { mutableStateOf(false) }
    Box {
        IconButton({ open = true }) { Icon(painterResource(R.drawable.more), stringResource(R.string.more_actions)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            if (result.canBeDeclaredPicture) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.result_was_picture)) },
                    onClick = {
                        open = false
                        onPicture()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.result_technical)) },
                onClick = {
                    open = false
                    details = true
                },
            )
        }
    }
    if (details) {
        AlertDialog(
            onDismissRequest = { details = false },
            title = { Text(stringResource(R.string.result_technical)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { PhotoDetails(result) } },
            confirmButton = { TextButton({ details = false }) { Text(stringResource(R.string.close)) } },
        )
    }
}
