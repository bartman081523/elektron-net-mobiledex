package org.elektronnet.mobile.ui.theme

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elektronnet.mobile.BuildConfig
import org.elektronnet.mobile.ChainConfig
import org.elektronnet.mobile.node.AppChannel
import org.elektronnet.mobile.node.ReleaseKind
import org.elektronnet.mobile.node.UpdateCheck
import org.elektronnet.mobile.node.UpdateFetch
import org.elektronnet.mobile.node.UpdateResult
import org.elektronnet.mobile.service.NodeHost

enum class UpdateStatus { Idle, Checking, Failed, UpToDate }

object UpdateState {
    val channel: AppChannel = AppChannel.fromBuildType(BuildConfig.BUILD_TYPE)
    val isTestnet: Boolean = ChainConfig.isTestnet
    val testBuild: Boolean = channel != AppChannel.Release
    private val variantKey: String = "${channel.name}:${if (isTestnet) "tnet" else "mainnet"}"

    var auto by mutableStateOf(true)
        private set
    var status by mutableStateOf(UpdateStatus.Idle)
        private set
    var offer: UpdateResult.Newer? by mutableStateOf(null)
        private set
    var dismissed by mutableStateOf("")
        private set

    val visibleOffer: UpdateResult.Newer? get() = offer?.takeIf { it.tag != dismissed }

    fun load() {
        val store = NodeHost.store ?: return
        auto = store.updateAuto
        dismissed = store.updateDismissed
        offer = decode(store.updateOffer)?.takeIf { stillNewer(it) }
    }

    fun turnAuto(on: Boolean) {
        auto = on
        NodeHost.store?.updateAuto = on
    }

    fun dismiss() {
        val tag = offer?.tag ?: return
        dismissed = tag
        NodeHost.store?.updateDismissed = tag
    }

    // Runs when the app is open: nothing happens unless automatic check is enabled and due.
    suspend fun checkIfDue() {
        val store = NodeHost.store ?: return
        if (!auto || status == UpdateStatus.Checking) return
        if (!UpdateCheck.due(store.updateLastOkMs, store.updateLastAttemptMs, System.currentTimeMillis())) return
        check(manual = false)
    }

    // The automatic check stays silent unless a newer matching release exists; only manual checks report UpToDate or Failed.
    suspend fun check(manual: Boolean = true) {
        val store = NodeHost.store
        if (status == UpdateStatus.Checking) return
        status = UpdateStatus.Checking
        store?.updateLastAttemptMs = System.currentTimeMillis()
        val json = withContext(Dispatchers.IO) { runCatching { UpdateFetch.releases() }.getOrNull() }
        val result = json?.let {
            UpdateCheck.evaluate(
                versionName = BuildConfig.VERSION_NAME,
                mobileVersion = BuildConfig.MOBILE_VERSION,
                releasesJson = it,
                isTestnet = isTestnet,
                buildType = BuildConfig.BUILD_TYPE,
            )
        }
        when (result) {
            null, UpdateResult.Unknown -> {
                status = if (manual) UpdateStatus.Failed else UpdateStatus.Idle
                if (result == UpdateResult.Unknown) {
                    offer = null
                    store?.updateOffer = ""
                }
            }
            UpdateResult.UpToDate -> {
                status = if (manual) UpdateStatus.UpToDate else UpdateStatus.Idle
                offer = null
                store?.updateOffer = ""
                store?.updateLastOkMs = System.currentTimeMillis()
            }
            is UpdateResult.Newer -> {
                status = UpdateStatus.Idle
                offer = result
                store?.updateOffer = "$variantKey|${result.kind.name}|${result.tag}|${result.downloadUrl.orEmpty()}"
                store?.updateLastOkMs = System.currentTimeMillis()
            }
        }
    }

    private fun decode(text: String): UpdateResult.Newer? {
        val parts = text.split('|')
        if (parts.size < 3 || parts[0] != variantKey) return null
        val kind = ReleaseKind.entries.firstOrNull { it.name == parts[1] } ?: return null
        val tag = parts[2].ifEmpty { return null }
        val url = parts.getOrNull(3)?.ifEmpty { null }
        return UpdateResult.Newer(tag, kind, url)
    }

    // An offer saved by an older version is dropped once the app has caught up.
    private fun stillNewer(saved: UpdateResult.Newer): Boolean {
        val current = UpdateCheck.current(BuildConfig.VERSION_NAME, BuildConfig.MOBILE_VERSION) ?: return false
        val offered = org.elektronnet.mobile.node.AppVersion.parse(saved.tag) ?: return false
        return offered > current
    }
}
