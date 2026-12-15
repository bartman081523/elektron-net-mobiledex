package org.elektronnet.mobile.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.elektronnet.mobile.R
import org.elektronnet.mobile.node.ReleaseKind
import org.elektronnet.mobile.node.UpdateCheck
import org.elektronnet.mobile.node.UpdateResult
import org.elektronnet.mobile.ui.theme.UpdateState

@Composable
internal fun UpdateOffer(offer: UpdateResult.Newer) {
    val context = LocalContext.current
    val targetUrl = offer.downloadUrl?.takeIf { it.isNotEmpty() } ?: (UpdateCheck.RELEASE_URL + offer.tag)
    Text(stringResource(R.string.update_available, offer.tag), color = MaterialTheme.colorScheme.primary)
    when (offer.kind) {
        ReleaseKind.Debug -> Text(stringResource(R.string.update_note_debug), color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReleaseKind.Test -> Text(stringResource(R.string.update_note_test), color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReleaseKind.Candidate -> Text(stringResource(R.string.update_note_candidate), color = MaterialTheme.colorScheme.onSurfaceVariant)
        ReleaseKind.Final -> Unit
    }
    TextButton(onClick = {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
    }) { Text(stringResource(R.string.update_open)) }
    if (targetUrl != UpdateCheck.RELEASE_URL + offer.tag) {
        TextButton(onClick = {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdateCheck.RELEASE_URL + offer.tag)))
        }) { Text(stringResource(R.string.update_open_notes)) }
    }
}

// Shown on the wallet screen until dismissed or replaced by a newer release
@Composable
fun UpdateBanner() {
    val offer = UpdateState.visibleOffer ?: return
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        UpdateOffer(offer)
        Row { TextButton(onClick = { UpdateState.dismiss() }) { Text(stringResource(R.string.update_dismiss)) } }
    }
}

// Startup popup when an exact matching newer release is available; silent when up to date.
@Composable
fun UpdatePopupDialog() {
    val offer = UpdateState.visibleOffer ?: return
    val context = LocalContext.current
    val targetUrl = offer.downloadUrl?.takeIf { it.isNotEmpty() } ?: (UpdateCheck.RELEASE_URL + offer.tag)
    val channelLabel = stringResource(
        when {
            UpdateState.isTestnet && offer.kind == ReleaseKind.Debug -> R.string.update_variant_testnet_debug
            UpdateState.isTestnet -> R.string.update_variant_testnet_release
            offer.kind == ReleaseKind.Debug -> R.string.update_variant_mainnet_debug
            else -> R.string.update_variant_mainnet_release
        },
    )
    AlertDialog(
        onDismissRequest = { UpdateState.dismiss() },
        title = { Text(stringResource(R.string.update_popup_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(channelLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(stringResource(R.string.update_available, offer.tag), color = MaterialTheme.colorScheme.primary)
                when (offer.kind) {
                    ReleaseKind.Debug -> Text(stringResource(R.string.update_note_debug), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ReleaseKind.Test -> Text(stringResource(R.string.update_note_test), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ReleaseKind.Candidate -> Text(stringResource(R.string.update_note_candidate), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    ReleaseKind.Final -> Unit
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                UpdateState.dismiss()
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl)))
            }) { Text(stringResource(R.string.update_open)) }
        },
        dismissButton = {
            TextButton(onClick = { UpdateState.dismiss() }) { Text(stringResource(R.string.update_dismiss)) }
        },
    )
}
