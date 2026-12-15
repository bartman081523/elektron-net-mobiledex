package org.elektronnet.mobile.ui.firstrun

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.elektronnet.mobile.BuildConfig
import org.elektronnet.mobile.R
import org.elektronnet.mobile.node.ChangelogDoc
import org.elektronnet.mobile.ui.BrandBackground
import org.elektronnet.mobile.ui.BrandHeader
import org.elektronnet.mobile.ui.GlassCard

@Composable
fun WelcomeUpdateScreen(onContinue: () -> Unit) {
    val context = LocalContext.current
    val entry = remember {
        runCatching {
            context.assets.open(ChangelogDoc.ASSET_PATH).bufferedReader().use { it.readText() }
        }.getOrNull()?.let { ChangelogDoc.latestEntry(it) }
    }
    BackHandler { onContinue() }
    BrandBackground {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BrandHeader(compact = true)
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                GlassCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            stringResource(R.string.welcome_update_title, BuildConfig.VERSION_NAME),
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            stringResource(R.string.welcome_update_body),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        entry?.let { doc ->
                            Text(doc.heading, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                            doc.highlights.forEach { bullet ->
                                Text("• $bullet", style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
            }
            OutlinedButton(
                onClick = {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(ChangelogDoc.CHANGELOG_URL)))
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.welcome_open_changelog))
            }
            Button(
                onClick = onContinue,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.welcome_update_continue))
            }
        }
    }
}
