package org.elektronnet.mobile.service

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.elektronnet.mobile.ChainConfig
import org.elektronnet.mobile.node.Chain
import org.elektronnet.mobile.node.NodeConfig
import org.elektronnet.mobile.node.NetworkServices
import org.elektronnet.mobile.node.NodeController
import org.elektronnet.mobile.node.ServiceBinaries
import org.elektronnet.mobile.node.NodeState
import org.elektronnet.mobile.policy.PolicyEngine
import org.elektronnet.mobile.runtime.NodeRuntime
import org.elektronnet.mobile.runtime.RuntimeSnapshot
import org.elektronnet.mobile.wallet.AddressCheck
import org.elektronnet.mobile.wallet.AddressStore
import org.elektronnet.mobile.wallet.Bip39
import org.elektronnet.mobile.wallet.PaymentUri
import org.elektronnet.mobile.wallet.ReceiveWallet
import org.elektronnet.mobile.wallet.EscrowManager
import org.elektronnet.mobile.wallet.MessageTools
import org.elektronnet.mobile.wallet.PsbtTools
import org.elektronnet.mobile.wallet.SetupRequest
import org.elektronnet.mobile.wallet.SetupStatus
import org.elektronnet.mobile.wallet.WalletSetup
import org.elektronnet.mobile.wallet.SendEngine
import org.elektronnet.mobile.wallet.SweepEngine
import org.elektronnet.mobile.wallet.WalletReader
import org.elektronnet.mobile.wallet.CoinControl
import org.elektronnet.mobile.wallet.OwnWallet
import org.elektronnet.mobile.wallet.WalletBootstrap
import org.elektronnet.mobile.wallet.WalletRegistry
import org.elektronnet.mobile.wallet.asWalletRpc

object NodeHost {
    private const val SCAN_TIMEOUT_MS = 900_000
    private const val REBROADCAST_INTERVAL_MS = 600_000L
    private const val REMOVE_TIMEOUT_MS = 130_000

    @Volatile
    var appVisible: Boolean = false

    var latest: RuntimeSnapshot? by mutableStateOf(null)
        private set

    private var settings: SettingsStore? = null

    val store: SettingsStore? get() = settings
    private var runtime: NodeRuntime? = null
    private var controller: NodeController? = null
    var networkServices: NetworkServices? = null
        private set

    var kdfSupervisor: org.elektronnet.mobile.kdf.KdfSupervisor? by mutableStateOf(null)
        private set

    var networkPorts: org.elektronnet.mobile.node.NetworkPorts = ChainConfig.networkPorts
        private set
    var nodePorts: org.elektronnet.mobile.node.NodePorts = org.elektronnet.mobile.node.NodePorts(ChainConfig.rpcPort, ChainConfig.p2pPort)
        private set
    private var datadir: File? = null
    private var appContext: Context? = null

    private val walletSetup = WalletSetup(onNameTaken = { old -> renameForSetup(old) }) { name -> appContext?.let { bootstrap(it, name) } }

    private var registry: WalletRegistry? = null

    var walletFlag: Boolean by mutableStateOf(false)
        private set

    private fun markWalletReady(value: Boolean) {
        walletFlag = value
        settings?.setWalletReady(value)
    }

    var activeWallet: String by mutableStateOf(WalletBootstrap.DEFAULT_WALLET)
        private set

    var wallets: List<OwnWallet> by mutableStateOf(emptyList())
        private set

    val activeOwnWallet: OwnWallet? get() = wallets.firstOrNull { it.name == activeWallet }
    val activeCoin: String get() = activeOwnWallet?.coin ?: "ELEK"
    val activeCoinTicker: String get() = if (activeCoin.equals("BTC", ignoreCase = true)) {
        if (ChainConfig.isTestnet) "tBTC" else "BTC"
    } else {
        if (ChainConfig.isTestnet) "tELEK" else "ELEK"
    }

    /**
     * Wallet a swap coin lands in. An explicit mapping wins; then the wallet this
     * install calls its own for the coin; when the app has exactly one wallet of
     * that coin it is taken without asking. Anything else has none, because the
     * node does not carry that chain.
     */
    fun walletForCoin(coin: String): String? = claimWallets().let { known ->
        when (
            val target = org.elektronnet.mobile.kdf.ClaimTarget.resolve(
                coin = coin,
                wallets = known,
                mapped = settings?.coinWallets?.get(coin.uppercase()),
                activeWallet = activeWallet,
                canNodeHold = canNodeHold(coin),
            )
        ) {
            is org.elektronnet.mobile.kdf.ClaimTarget.Resolved.Wallet -> target.name
            else -> null
        }
    }

    /** Wallets of the given coin, for the picker when more than one exists. */
    fun walletsForCoin(coin: String): List<String> =
        claimWallets()
            .filter { org.elektronnet.mobile.kdf.ClaimTarget.sameCoin(it.coin, coin) }
            .map { it.name }

    private fun claimWallets(): List<org.elektronnet.mobile.kdf.ClaimWallet> =
        wallets.map { org.elektronnet.mobile.kdf.ClaimWallet(it.name, it.coin) }

    fun canNodeHold(coin: String): Boolean =
        org.elektronnet.mobile.kdf.KdfConfig.coinsFor(ChainConfig.isTestnet, emptyList())
            .firstOrNull { it.ticker.equals(coin, ignoreCase = true) }
            ?.kind == org.elektronnet.mobile.kdf.KdfConfig.KdfCoinKind.UTXO

    fun mapCoinWallet(coin: String, wallet: String) {
        val store = settings ?: return
        store.coinWallets = store.coinWallets + (coin.uppercase() to wallet)
        // the coin is answered now, a later swap of it lands without a question
        askedForWallet.remove(coin.uppercase())
    }

    /** Last automatic move of a swap result, for the swap screen to report. */
    var lastClaim: Pair<String, String>? by mutableStateOf(null)

    /** Why the last automatic move failed, if it did. */
    var lastClaimError: String? by mutableStateOf(null)

    /** Coin of a finished swap that has no wallet yet and could get one. */
    var missingWalletCoin: String? by mutableStateOf(null)

    /** Wallets of [missingWalletCoin]; empty when the coin has no wallet at all. */
    var missingWalletCandidates: List<String> by mutableStateOf(emptyList())

    /** Amount the unanswered swap brought in, so the picker moves exactly that. */
    var missingWalletAmount: java.math.BigDecimal? by mutableStateOf(null)

    /** Coins the picker was already shown for, so an unanswered swap does not reopen it every tick. */
    private val askedForWallet = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var claimRunning = false

    /**
     * Moves the received amount of every finished swap into its coin's wallet,
     * once per swap. Runs from the runtime tick so it does not depend on the
     * swap screen being open; a coin this node cannot hold is left alone.
     */
    private fun maintainSwapClaims() {
        val supervisor = kdfSupervisor ?: return
        if (supervisor.state != org.elektronnet.mobile.kdf.KdfState.Running) return
        if (claimRunning) return
        val store = settings ?: return
        claimRunning = true
        Thread({
            try {
                val claimed = store.claimedSwaps.toMutableSet()
                val swaps = runCatching { supervisor.getRecentSwapsMerged(10) }.getOrDefault(emptyList())
                val log = java.io.File(supervisor.kdfDir, "claim.log")
                fun note(line: String) { runCatching { log.appendText("${System.currentTimeMillis()} $line\n") } }
                note("tick: ${swaps.size} swaps, claimed=${claimed.size}")
                for (sw in swaps) {
                    val decision = org.elektronnet.mobile.kdf.SwapClaimPolicy.decide(
                        swap = sw,
                        claimed = claimed,
                        wallets = claimWallets(),
                        mapped = settings?.coinWallets?.get(sw.myCoin.uppercase()),
                        activeWallet = activeWallet,
                        canNodeHold = ::canNodeHold,
                    ) ?: continue
                    note("${decision.action} ${sw.uuid.take(8)} coin=${decision.coin} amount=${decision.amount} wallet=${decision.wallet}")
                    when (decision.action) {
                        // the user picks; only the answered swap is marked, in claimInto()
                        org.elektronnet.mobile.kdf.ClaimAction.AskForWallet -> {
                            if (askedForWallet.add(decision.coin.uppercase())) {
                                missingWalletCandidates = decision.candidates
                                missingWalletAmount = decision.amount
                                missingWalletCoin = decision.coin
                            }
                        }
                        org.elektronnet.mobile.kdf.ClaimAction.KeepInMesh -> {
                            // nothing will ever move this one, so do not look at it again
                            claimed += sw.uuid
                            store.claimedSwaps = claimed
                        }
                        org.elektronnet.mobile.kdf.ClaimAction.Claim -> {
                            // marked only after the move went through, so a failure is retried on the next tick
                            val received = org.elektronnet.mobile.kdf.SwapClaimPolicy.amountText(decision.amount)
                            kotlinx.coroutines.runBlocking {
                                withdrawClaim(
                                    coin = decision.coin,
                                    wallet = decision.wallet!!,
                                    amount = received,
                                )
                            }.onSuccess {
                                claimed += sw.uuid
                                store.claimedSwaps = claimed
                                lastClaim = decision.coin to decision.wallet!!
                                lastClaimError = null
                                note("ok ${sw.uuid.take(8)} -> ${decision.wallet}")
                            }.onFailure { error ->
                                lastClaimError = "${decision.coin}: ${error.message ?: error.javaClass.simpleName}"
                                note("failed ${sw.uuid.take(8)}: ${error.message}")
                            }
                        }
                    }
                }
            } finally {
                claimRunning = false
            }
        }, "kdf-claims").apply { isDaemon = true }.start()
    }

    /**
     * Moves exactly [amount] of [coin] into [wallet]. A coin network charges its
     * fee on top, so a swap wallet that holds only the received amount refuses
     * that withdraw; only then the whole balance of the coin is swept instead.
     * The user's goal is a wallet without leftover mesh balance, not a fee guess.
     */
    private suspend fun withdrawClaim(coin: String, wallet: String, amount: String): Result<String> {
        val first = withdrawFromKdfToWallet(coin, wallet, amount = amount, max = false)
        val error = first.exceptionOrNull() ?: return first
        if (!org.elektronnet.mobile.kdf.ClaimRetry.isInsufficientFunds(error.message)) return first
        return withdrawFromKdfToWallet(coin, wallet, max = true)
    }

    /**
     * Moves the received side of one swap into [wallet] and remembers the choice
     * for the coin, so the next swap of that coin needs no question. Called from
     * the wallet picker and from the "claim" button on a finished swap.
     */
    suspend fun claimInto(coin: String, wallet: String, amount: java.math.BigDecimal): Result<String> =
        withdrawClaim(
            coin = coin,
            wallet = wallet,
            amount = org.elektronnet.mobile.kdf.SwapClaimPolicy.amountText(amount),
        ).onSuccess {
            mapCoinWallet(coin, wallet)
            missingWalletCoin = null
            missingWalletCandidates = emptyList()
            missingWalletAmount = null
            lastClaim = coin to wallet
            lastClaimError = null
        }.onFailure { error ->
            lastClaimError = "$coin: ${error.message ?: error.javaClass.simpleName}"
        }

    // set while the add-wallet screen runs, so the new wallet gets the coin
    @Volatile
    var pendingCoinWallet: String? = null

    fun finishPendingCoinWallet() {
        val coin = pendingCoinWallet ?: return
        pendingCoinWallet = null
        mapCoinWallet(coin, activeWallet)
    }

    // a watch-only wallet has no keys on this phone, a signing device signs for it
    fun isWatchOnly(name: String = activeWallet): Boolean = wallets.firstOrNull { it.name == name }?.watchOnly == true

    private fun refreshWallets() {
        val reg = registry ?: return
        wallets = reg.wallets()
        activeWallet = reg.active().name
    }

    // The wallet name is already used on the node: give the new wallet the next free name and keep its entry in the list
    private fun renameForSetup(old: String): String? {
        val reg = registry ?: return null
        val onDisk = runningSupervisor()?.let { org.elektronnet.mobile.wallet.WalletReconciler(it.rpc.asWalletRpc(), reg).namesOnDisk() } ?: return null
        walletNamesOnDisk = onDisk.toSet()
        val next = reg.nextName(walletNamesOnDisk + old)
        reg.changeName(old, next)
        refreshWallets()
        return next
    }

    // The "Reload wallets" button: lists the wallets the node has but the list lacks, drops entries without a wallet and loads the rest
    fun reloadWallets(): org.elektronnet.mobile.wallet.WalletReconciler.Result? {
        val supervisor = runningSupervisor() ?: return null
        val reg = registry ?: return null
        val rpc = supervisor.rpc.asWalletRpc()
        val busy = if (setupStatus != SetupStatus.None) setOf(walletSetup.walletName) else emptySet()
        val reconciler = org.elektronnet.mobile.wallet.WalletReconciler(rpc, reg) { busy + removing }
        val result = reconciler.reconcile(adopt = true) ?: return null
        walletNamesOnDisk = reconciler.namesOnDisk().orEmpty().toSet()
        if (reg.wallets().isNotEmpty()) markWalletReady(true)
        refreshWallets()
        return result
    }

    // Lets the next tick compare the wallet list with the node again and load wallets that are listed but not loaded
    fun requestReconcile() {
        reconciledFor = 0L
    }

    fun switchWallet(name: String) {
        registry?.setActive(name)
        refreshWallets()
        requestReconcile()
    }

    fun renameWallet(name: String, label: String) {
        registry?.rename(name, label)
        refreshWallets()
    }

    // wallets that are being removed right now: the list reconciliation must not load them again between unloading and deleting
    private val removing: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    fun walletIsUnused(name: String): Boolean {
        val supervisor = runningSupervisor() ?: return false
        return org.elektronnet.mobile.wallet.WalletRemover(supervisor.rpc.asWalletRpc()) {}.isUnused(name)
    }

    // the node logs the folder it keeps its wallets in, which is where the files have to be removed from
    private fun nodeWalletDir(output: org.elektronnet.mobile.node.OutputBuffer): File? =
        output.snapshot().lastOrNull { it.contains("Using wallet directory ") }?.substringAfter("Using wallet directory ")?.trim()?.takeIf { it.isNotEmpty() }?.let { File(it) }

    // what the node or the file removal reported for the last failed removal
    @Volatile
    var removeDetail: String? = null

    fun removeWallet(name: String): org.elektronnet.mobile.wallet.RemoveFailure? {
        val supervisor = runningSupervisor() ?: return org.elektronnet.mobile.wallet.RemoveFailure.NodeNotReady
        val root = datadir ?: return org.elektronnet.mobile.wallet.RemoveFailure.Unknown
        val chain = Chain.fromBuildName(ChainConfig.chain)
        removing.add(name)
        org.elektronnet.mobile.wallet.WalletLoadGuard.block(name)
        pendingCoinRefresh.remove(name)
        removeDetail = null
        val remover = org.elektronnet.mobile.wallet.WalletRemover(supervisor.rpc.asWalletRpc(REMOVE_TIMEOUT_MS, autoLoad = false)) { wallet ->
            org.elektronnet.mobile.wallet.deleteWalletEverywhere(root, chain.subdir, wallet, nodeWalletDir(supervisor.output))
        }
        val failure = try {
            remover.removeConfirmed(name)
        } finally {
            removeDetail = remover.lastError?.let { it + nodeWalletDir(supervisor.output)?.let { dir -> " (wallet folder of the node: ${dir.path})" }.orEmpty() }
            removing.remove(name)
            org.elektronnet.mobile.wallet.WalletLoadGuard.release(name)
        }
        if (failure != null) return failure
        registry?.remove(name)
        settings?.setReceiveAddressFor(name, null)
        refreshWallets()
        if (wallets.isEmpty()) {
            walletSetup.cancel()
            setupStatus = walletSetup.status
            markWalletReady(false)
            settings?.rescanPending = false
        }
        return null
    }

    fun rescanActiveWallet(passphrase: String): org.elektronnet.mobile.wallet.RescanOutcome {
        val context = appContext ?: return org.elektronnet.mobile.wallet.RescanOutcome.Failed(org.elektronnet.mobile.wallet.BootstrapFailure.NodeNotReady)
        val node = bootstrap(context, activeWallet) ?: return org.elektronnet.mobile.wallet.RescanOutcome.Failed(org.elektronnet.mobile.wallet.BootstrapFailure.NodeNotReady)
        // a watch-only wallet has no keys to unlock
        return node.rescan(if (isWatchOnly()) "" else passphrase)
    }

    fun walletNames(): List<String> = (registry?.wallets().orEmpty().map { it.name } + WalletBootstrap.DEFAULT_WALLET).distinct()

    @Volatile
    private var walletNamesOnDisk: Set<String> = emptySet()

    // Reads the cached list, the screens call this on the main thread
    fun nextWalletName(): String = registry?.nextName(walletNamesOnDisk) ?: WalletBootstrap.DEFAULT_WALLET

    private fun liveWalletName(): String {
        val reg = registry ?: return WalletBootstrap.DEFAULT_WALLET
        val onDisk = runningSupervisor()?.let { org.elektronnet.mobile.wallet.WalletReconciler(it.rpc.asWalletRpc(), reg).namesOnDisk() }
        if (onDisk != null) walletNamesOnDisk = onDisk.toSet()
        return reg.nextName(walletNamesOnDisk)
    }

    var setupStatus: SetupStatus by mutableStateOf(SetupStatus.None)
        private set

    @Synchronized
    fun init(context: Context): SettingsStore {
        settings?.let { return it }
        val app = context.applicationContext
        appContext = app
        val store = SettingsStore(app)
        val reg = WalletRegistry(store.walletRegistryStore())
        walletFlag = store.walletReady()
        if (store.walletReady()) reg.ensureDefault()
        registry = reg
        refreshWallets()
        if (store.walletReady() && store.rescanPending) {
            walletSetup.markRescanPending(store.rescanWallet)
            // a watch-only wallet has no passphrase to ask for
            if (isWatchOnly(store.rescanWallet)) walletSetup.resumeRescan("")
            setupStatus = walletSetup.status
        }
        networkPorts = ChainConfig.networkPorts.resolved()
        nodePorts = networkPorts.resolveNodePorts(ChainConfig.rpcPort, ChainConfig.p2pPort)
        val datadir = File(app.filesDir, ChainConfig.datadirName)
        datadir.mkdirs()
        this.datadir = datadir
        // On the isolated testnet the phone is its own peer source: the wallet
        // line binds this port first and this node finds it here. If this app
        // owns the port itself, the connection attempt is a no-op.
        // Testnet4 has a public reachable peer, so a fresh install syncs even
        // when nothing else runs on the phone (testnet-p2p-report.md).
        val extraArgs = if (ChainConfig.isTestnet) {
            listOf("-addnode=127.0.0.1:${ChainConfig.p2pPort}") + ChainConfig.testnet4Peers.map { "-addnode=$it:${ChainConfig.p2pPort}" }
        } else {
            emptyList()
        }
        val config = NodeConfig(
            binary = File(app.applicationInfo.nativeLibraryDir, "libelektrond.so"),
            datadir = datadir,
            chain = Chain.fromBuildName(ChainConfig.chain),
            rpcPort = nodePorts.rpc,
            p2pPort = nodePorts.p2p,
            fastprune = store.fastprune(),
            homeDir = app.filesDir,
            network = store.loadNetwork(),
            ports = networkPorts,
            extraArgs = extraArgs,
        )
        val device = AndroidDeviceState(app, datadir)
        val services = NetworkServices(
            binaries = ServiceBinaries(File(app.applicationInfo.nativeLibraryDir, "libtor.so"), File(app.applicationInfo.nativeLibraryDir, "libi2pd.so")),
            root = File(app.filesDir, "network"),
            ports = networkPorts,
            dnsServers = { AndroidDeviceState.dnsServers(app) },
            prepareI2pData = { dir -> installI2pData(app, dir) },
        )
        networkServices = services
        val nodeController = NodeController(config, services = services)
        controller = nodeController
        runtime = NodeRuntime(
            controller = nodeController,
            engine = PolicyEngine(),
            settings = { store.load() },
            device = { device.read(appVisible) },
            budget = store.loadBudget(),
        )
        settings = store
        org.elektronnet.mobile.ui.theme.UnitState.current = store.amountUnit
        org.elektronnet.mobile.ui.theme.FiatState.load(store.fiat)
        org.elektronnet.mobile.wallet.Amount.unitProvider = { org.elektronnet.mobile.ui.theme.UnitState.current }
        org.elektronnet.mobile.wallet.Amount.coinProvider = { activeCoin }
        org.elektronnet.mobile.wallet.Amount.testnetProvider = { ChainConfig.isTestnet }
        org.elektronnet.mobile.ui.theme.NumberState.grouping = store.numberGrouping
        org.elektronnet.mobile.ui.theme.NumberState.groupChoice = org.elektronnet.mobile.wallet.SeparatorChoice.of(store.numberGroupChar)
        org.elektronnet.mobile.ui.theme.NumberState.decimalChoice = org.elektronnet.mobile.wallet.SeparatorChoice.of(store.numberDecimalChar)
        org.elektronnet.mobile.wallet.Amount.styleProvider = { org.elektronnet.mobile.ui.theme.NumberState.style() }
        org.elektronnet.mobile.ui.theme.UpdateState.load()
        org.elektronnet.mobile.ui.theme.UiState.settings = store.loadUi(org.elektronnet.mobile.ui.theme.Palettes.all.map { it.key }.toSet())
        kdfSupervisor = org.elektronnet.mobile.kdf.KdfSupervisor(
            context = app,
            discoveredPeersProvider = { discoveredKdfPeers() },
        )
        return store
    }

    fun tick(): RuntimeSnapshot? {
        val current = runtime ?: return null
        val snapshot = current.tick()
        settings?.saveBudget(current.budget)
        latest = snapshot
        cleanLogsIfDue()
        maintainWallets(snapshot)
        maintainRegistryPeers()
        maintainKdfP2pPeers(snapshot)
        maybeAutostartKdf(snapshot)
        maintainSwapClaims()
        return snapshot
    }

    @Volatile
    private var lastKdfPeerPollMs = 0L

    private fun discoveredKdfPeers(): List<String> {
        val addresses = peers()?.map { it.peer.address }.orEmpty()
        return org.elektronnet.mobile.kdf.KdfConfig.extractP2pSeedIps(
            peerAddresses = addresses,
            ownAddress = appContext?.let { org.elektronnet.mobile.kdf.LanAddress.current(it) },
        )
    }

    private fun maintainKdfP2pPeers(snapshot: org.elektronnet.mobile.runtime.RuntimeSnapshot) {
        if (snapshot.status == null) return
        val supervisor = kdfSupervisor ?: return
        val now = System.currentTimeMillis()
        if (now - lastKdfPeerPollMs < 30_000L) return
        lastKdfPeerPollMs = now
        val found = discoveredKdfPeers()
        if (found.isNotEmpty()) supervisor.updateDiscoveredPeers(found)
    }

    @Volatile
    private var kdfAutostartDone = false

    /**
     * The DEX is useless while the engine sleeps, so it comes up with the app.
     * Tried once per launch: a user who stops it from the Swap page keeps it off
     * until the next start.
     */
    private fun maybeAutostartKdf(snapshot: org.elektronnet.mobile.runtime.RuntimeSnapshot) {
        if (kdfAutostartDone) return
        val supervisor = kdfSupervisor ?: return
        val store = settings ?: return
        if (!store.kdfAutostart) return
        if (snapshot.status == null) return
        if (supervisor.state != org.elektronnet.mobile.kdf.KdfState.Stopped) return
        if (!supervisor.isBinaryAvailable()) return
        kdfAutostartDone = true
        supervisor.start()
    }

    @Volatile
    private var registryRunning = false

    // the public peer lists of the registry serve as stepping stones when the node has no peer on Tor or I2P yet
    private fun maintainRegistryPeers() {
        val supervisor = runningSupervisor() ?: return
        val store = settings ?: return
        if (ChainConfig.isTestnet || registryRunning) return
        val network = store.loadNetwork()
        if (!network.tor.enabled && !network.i2p.enabled) return
        registryRunning = true
        Thread {
            try {
                org.elektronnet.mobile.node.RegistryBootstrap(
                    store = store.registryStore(),
                    fetch = { url, port -> org.elektronnet.mobile.node.RegistryPeers.fetch(url, port) },
                    peers = { supervisor.peers() },
                    connect = { runCatching { supervisor.rpc.call("addnode", listOf(it, "onetry")) }.isSuccess },
                ).step(network, networkPorts.torSocks)
            } finally {
                registryRunning = false
            }
        }.start()
    }

    @Volatile
    private var reconciledFor = 0L

    @Volatile
    private var maintenanceRunning = false

    @Volatile
    private var lastRebroadcast = 0L

    private val pendingCoinRefresh = java.util.Collections.synchronizedSet(linkedSetOf<String>())

    var restoreNotice: String? by mutableStateOf(null)

    private fun maintainWallets(snapshot: RuntimeSnapshot) {
        val supervisor = controller?.current ?: return
        if (supervisor.state != NodeState.Running || maintenanceRunning) return
        val synced = snapshot.headline is org.elektronnet.mobile.runtime.Headline.Synchronized
        val reconcileNeeded = reconciledFor != supervisor.startedAt
        val refreshNeeded = synced && pendingCoinRefresh.isNotEmpty()
        val rebroadcastNeeded = synced && System.currentTimeMillis() - lastRebroadcast > REBROADCAST_INTERVAL_MS && registry?.wallets().orEmpty().isNotEmpty()
        if (!reconcileNeeded && !refreshNeeded && !rebroadcastNeeded) return
        maintenanceRunning = true
        Thread {
            try {
                val reg = registry
                val rpc = supervisor.rpc.asWalletRpc()
                if (reconcileNeeded && reg != null) {
                    val busy = if (setupStatus != SetupStatus.None) setOf(walletSetup.walletName) else emptySet()
                    val result = org.elektronnet.mobile.wallet.WalletReconciler(rpc, reg) { busy + removing }.reconcile(adopt = false)
                    if (result != null) {
                        walletNamesOnDisk = org.elektronnet.mobile.wallet.WalletReconciler(rpc, reg).namesOnDisk().orEmpty().toSet()
                        reconciledFor = supervisor.startedAt
                        pendingCoinRefresh.addAll(reg.wallets().map { it.name })
                        if (reg.wallets().isNotEmpty()) markWalletReady(true)
                        refreshWallets()
                    }
                }
                if (synced) {
                    val refreshRpc = supervisor.rpc.asWalletRpc(SCAN_TIMEOUT_MS, autoLoad = false)
                    val skip = org.elektronnet.mobile.wallet.CoinRefresh.nodeScansItself(refreshRpc)
                    val refresh = org.elektronnet.mobile.wallet.CoinRefresh(refreshRpc)
                    pendingCoinRefresh.toList().forEach { name ->
                        if (name in removing) return@forEach
                        if (!skip) refresh.refresh(name)
                        pendingCoinRefresh.remove(name)
                    }
                    if (rebroadcastNeeded) {
                        lastRebroadcast = System.currentTimeMillis()
                        val again = org.elektronnet.mobile.wallet.Rebroadcast(rpc)
                        registry?.wallets().orEmpty().filter { it.name !in removing }.forEach { again.run(it.name) }
                    }
                }
            } finally {
                maintenanceRunning = false
            }
        }.start()
    }

    fun beginSetup(request: SetupRequest, label: String = "") {
        registry?.add(request.walletName, label, request.watch != null)
        walletSetup.begin(request)
        setupStatus = walletSetup.status
    }

    fun retrySetup() {
        walletSetup.retry()
        setupStatus = walletSetup.status
    }

    fun cancelSetup() {
        val name = walletSetup.walletName
        val before = walletSetup.status
        walletSetup.cancel()
        if (before == SetupStatus.Waiting || before is SetupStatus.Failed) {
            val onNode = runningSupervisor()?.let { org.elektronnet.mobile.wallet.WalletRemover(it.rpc.asWalletRpc()) {}.existsOnNode(name) }
            if (onNode != true && registry?.wallets()?.size.let { it != null && it > 0 }) {
                registry?.remove(name)
                refreshWallets()
            }
            requestReconcile()
        }
        settings?.rescanPending = false
        setupStatus = walletSetup.status
    }

    fun provideRescanPassphrase(passphrase: String) {
        walletSetup.resumeRescan(passphrase)
        setupStatus = walletSetup.status
    }

    val needsRescanPassphrase: Boolean get() = setupStatus == SetupStatus.NeedsRescan && !walletSetup.hasRescanPassphrase

    fun setupTick() {
        val synced = latest?.headline is org.elektronnet.mobile.runtime.Headline.Synchronized
        val status = walletSetup.step(synced)
        val store = settings
        when (status) {
            is SetupStatus.Ready -> {
                markWalletReady(true)
                store?.rescanPending = false
                registry?.setActive(walletSetup.walletName)
                refreshWallets()
            }
            SetupStatus.NeedsRescan, SetupStatus.Rescanning -> {
                markWalletReady(true)
                store?.rescanPending = true
                store?.rescanWallet = walletSetup.walletName
                registry?.setActive(walletSetup.walletName)
                refreshWallets()
            }
            else -> Unit
        }
        setupStatus = status
    }

    fun bootstrap(context: Context, walletName: String = WalletBootstrap.DEFAULT_WALLET): WalletBootstrap? {
        val supervisor = controller?.current?.takeIf { it.state == NodeState.Running } ?: return null
        val root = datadir ?: return null
        val chain = Chain.fromBuildName(ChainConfig.chain)
        val words = context.applicationContext.assets.open("bip39/english.txt").bufferedReader().readLines().filter { it.isNotBlank() }
        return WalletBootstrap(
            rpc = supervisor.rpc.asWalletRpc(),
            bip39 = Bip39(words),
            testnet = ChainConfig.isTestnet,
            removeWalletFiles = { name -> org.elektronnet.mobile.wallet.deleteWalletEverywhere(root, chain.subdir, name) },
            walletName = walletName,
        )
    }

    fun receiveWallet(walletName: String = activeWallet): ReceiveWallet? {
        val supervisor = controller?.current?.takeIf { it.state == NodeState.Running } ?: return null
        val store = settings ?: return null
        return ReceiveWallet(
            rpc = supervisor.rpc.asWalletRpc(),
            store = object : AddressStore {
                override var current: String?
                    get() = store.receiveAddressFor(walletName)
                    set(value) {
                        store.setReceiveAddressFor(walletName, value)
                    }
            },
            walletName = walletName,
        )
    }

    suspend fun withdrawFromKdfToWallet(
        coin: String,
        targetWallet: String = activeWallet,
        amount: String? = null,
        max: Boolean = false,
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val supervisor = kdfSupervisor ?: throw IllegalStateException("KDF supervisor not available")
            val client = supervisor.client
            val rw = receiveWallet(targetWallet) ?: throw IllegalStateException("Wallet not ready")
            val targetAddress = rw.newAddress()
            val draft = client.withdraw(
                coin = coin,
                toAddress = targetAddress,
                amount = amount,
                max = max,
            )
            // the draft comes back unsigned by the network; the node broadcasts reliably,
            // the engine's own electrum broadcast does not reach our indexer
            runCatching { rw.broadcast(draft.txHex) }
                .recoverCatching { client.sendRawTransaction(coin, draft.txHex) }
                .getOrThrow()
        }
    }

    fun walletReader(): WalletReader? {
        val supervisor = controller?.current?.takeIf { it.state == NodeState.Running } ?: return null
        return WalletReader(supervisor.rpc.asWalletRpc(), activeWallet)
    }

    var incomingUri: String? by mutableStateOf(null)

    private fun runningSupervisor() = controller?.current?.takeIf { it.state == NodeState.Running }

    private val addressCheck: AddressCheck get() = AddressCheck(ChainConfig.isTestnet)

    private var cachedFees: Pair<Long, org.elektronnet.mobile.explorer.RecommendedFees>? = null

    fun explorerFees(): org.elektronnet.mobile.explorer.RecommendedFees? {
        val urls = settings?.explorers.orEmpty()
        if (urls.isEmpty()) return null
        val now = System.currentTimeMillis()
        cachedFees?.let { if (now - it.first < FEE_CACHE_MS) return it.second }
        val fresh = org.elektronnet.mobile.explorer.ExplorerClient().fees(urls) ?: return null
        cachedFees = now to fresh
        return fresh
    }

    fun explorerTxUrl(txid: String): String? = settings?.explorers?.firstOrNull()?.let { org.elektronnet.mobile.explorer.ExplorerList.txUrl(it, txid) }

    fun sendEngine(wallet: String = activeWallet): SendEngine? =
        runningSupervisor()?.let { SendEngine(it.rpc.asWalletRpc(), addressCheck, wallet, ::explorerFees, { store?.spendReused != false }) }

    fun escrowManager(wallet: String = activeWallet): EscrowManager? {
        val supervisor = runningSupervisor() ?: return null
        val store = settings ?: return null
        val root = datadir ?: return null
        val chain = Chain.fromBuildName(ChainConfig.chain)
        return EscrowManager(
            rpc = supervisor.rpc.asWalletRpc(),
            store = store.escrowStore(),
            testnet = ChainConfig.isTestnet,
            mainWallet = wallet,
            removeWalletFiles = { name -> org.elektronnet.mobile.wallet.deleteWalletEverywhere(root, chain.subdir, name) },
        )
    }

    fun psbtTools(): PsbtTools? {
        val supervisor = runningSupervisor() ?: return null
        val store = settings ?: return null
        val owner = activeWallet
        return PsbtTools(supervisor.rpc.asWalletRpc()) {
            listOf(owner) + store.escrowStore().load().filter { it.owner == owner && it.phase == org.elektronnet.mobile.wallet.EscrowPhase.Active }.map { it.walletName }
        }
    }

    fun sweepEngine(): SweepEngine? =
        runningSupervisor()?.let { SweepEngine(it.rpc.asWalletRpc(timeoutMs = SCAN_TIMEOUT_MS), ChainConfig.isTestnet, addressCheck) }

    fun messageTools(): MessageTools? = runningSupervisor()?.let { MessageTools(it.rpc.asWalletRpc(), addressCheck, activeWallet) }

    fun consoleRunner(): org.elektronnet.mobile.console.ConsoleRunner? {
        val supervisor = runningSupervisor() ?: return null
        val context = appContext ?: return null
        val floor = settings?.load()?.storageFloorBytes ?: 0L
        return ConsoleStore.runner(context, supervisor.rpc, floor)
    }

    fun consoleRpc(): org.elektronnet.mobile.wallet.WalletRpc? = runningSupervisor()?.rpc?.asWalletRpc(timeoutMs = 120_000)

    fun feeBumper(): org.elektronnet.mobile.wallet.FeeBumper? = runningSupervisor()?.let { org.elektronnet.mobile.wallet.FeeBumper(it.rpc.asWalletRpc(), activeWallet) }

    fun cpfp(): org.elektronnet.mobile.wallet.Cpfp? = runningSupervisor()?.let { org.elektronnet.mobile.wallet.Cpfp(it.rpc.asWalletRpc(), activeWallet) }

    fun walletExport(): org.elektronnet.mobile.wallet.WalletExport? = runningSupervisor()?.let { org.elektronnet.mobile.wallet.WalletExport(it.rpc.asWalletRpc(), activeWallet) }

    private fun walletRestore(): org.elektronnet.mobile.wallet.WalletRestore? {
        val supervisor = runningSupervisor() ?: return null
        val root = datadir ?: return null
        val chain = Chain.fromBuildName(ChainConfig.chain)
        return org.elektronnet.mobile.wallet.WalletRestore(
            supervisor.rpc.asWalletRpc(timeoutMs = SCAN_TIMEOUT_MS),
            testnet = ChainConfig.isTestnet,
        ) { name ->
            org.elektronnet.mobile.wallet.deleteWalletEverywhere(root, chain.subdir, name)
        }
    }

    private fun registerRestored(name: String) {
        registry?.add(name, "")
        registry?.setActive(name)
        markWalletReady(true)
        pendingCoinRefresh.add(name)
        restoreNotice = name
        refreshWallets()
    }

    /**
     * Restores a wallet file. A Bitcoin Core backup comes back encrypted=false
     * and asks for a new passphrase; an Electrum wallet (plain or its encrypted
     * storage blob) is imported through [org.elektronnet.mobile.wallet.ElectrumWalletParser],
     * with [passphrase] serving as the Electrum password when needed.
     */
    fun restoreWalletFile(file: File, passphrase: String? = null): org.elektronnet.mobile.wallet.RestoreResult {
        val restore = walletRestore() ?: return org.elektronnet.mobile.wallet.RestoreResult.Failed(org.elektronnet.mobile.wallet.RestoreFailure.NodeNotReady)
        val result = restore.restore(file, liveWalletName(), passphrase)
        if (result is org.elektronnet.mobile.wallet.RestoreResult.Restored && result.encrypted) registerRestored(result.walletName)
        return result
    }

    fun protectRestoredWallet(name: String, passphrase: String): org.elektronnet.mobile.wallet.RestoreFailure? {
        val restore = walletRestore() ?: return org.elektronnet.mobile.wallet.RestoreFailure.NodeNotReady
        val failure = restore.protect(name, passphrase)
        if (failure == null) registerRestored(name)
        return failure
    }

    // true when the wallet is gone from the node and from the disk
    fun discardRestoredWallet(name: String): Boolean {
        val restore = walletRestore() ?: return false
        removing.add(name)
        try {
            return restore.discard(name)
        } finally {
            removing.remove(name)
        }
    }

    fun addressBook(): org.elektronnet.mobile.wallet.AddressBook? = appContext?.let { org.elektronnet.mobile.wallet.AddressBook(File(it.filesDir, "contacts.json"), addressCheck) }

    fun coinControl(wallet: String = activeWallet): CoinControl? = runningSupervisor()?.let { CoinControl(it.rpc.asWalletRpc(), wallet) }

    fun lockWallet() {
        val supervisor = runningSupervisor() ?: return
        val names = walletNames() + (settings?.escrowStore()?.load().orEmpty()).map { it.walletName }
        Thread { names.forEach { runCatching { supervisor.rpc.call("walletlock", emptyList<Any?>(), wallet = it) } } }.start()
    }

    private const val FEE_CACHE_MS = 60_000L
    private const val LOG_CLEAN_EVERY_MS = 60 * 60 * 1000L

    fun paymentUriFor(coin: String = activeCoin): PaymentUri {
        val isBtc = coin.equals("BTC", ignoreCase = true)
        val scheme = if (isBtc) "bitcoin" else ChainConfig.uriScheme
        return PaymentUri(scheme, AddressCheck(ChainConfig.isTestnet), isBtc = isBtc)
    }

    val paymentUri: PaymentUri get() = paymentUriFor(activeCoin)

    data class PeerRow(val peer: org.elektronnet.mobile.node.PeerInfo, val country: org.elektronnet.mobile.geo.Country?)

    private var geoIp: org.elektronnet.mobile.geo.GeoIp? = null
    val geoAvailable: Boolean get() = geoIp?.available == true

    private fun geo(): org.elektronnet.mobile.geo.GeoIp {
        geoIp?.let { return it }
        val reader = runCatching {
            val app = appContext ?: return@runCatching null
            val file = File(app.filesDir, "geoip/dbip-country-lite.mmdb")
            if (!file.exists()) {
                file.parentFile?.mkdirs()
                app.assets.open("geoip/dbip-country-lite.mmdb").use { input -> file.outputStream().use { input.copyTo(it) } }
            }
            java.io.RandomAccessFile(file, "r").use { raf ->
                org.elektronnet.mobile.geo.MmdbReader(raf.channel.map(java.nio.channels.FileChannel.MapMode.READ_ONLY, 0, raf.length()))
            }
        }.getOrNull()
        return org.elektronnet.mobile.geo.GeoIp(reader).also { geoIp = it }
    }

    enum class PeerResult { Added, Saved, Exists, Invalid }

    var peerResult: PeerResult? by mutableStateOf(null)
    var peerVersion by mutableStateOf(0)

    // call from a background thread, it talks to the node
    fun addPeer(text: String): PeerResult {
        val arg = org.elektronnet.mobile.node.PeerAddress.parse(text)
        val store = store
        val result = when {
            arg == null || store == null -> PeerResult.Invalid
            arg in store.manualPeers -> PeerResult.Exists
            else -> {
                store.manualPeers = store.manualPeers + arg
                val running = controller?.current?.takeIf { it.state == NodeState.Running }
                if (running != null && runCatching { running.rpc.call("addnode", listOf(arg, "add")) }.isSuccess) PeerResult.Added else PeerResult.Saved
            }
        }
        peerResult = result
        peerVersion++
        return result
    }

    fun removePeer(arg: String) {
        val store = store ?: return
        store.manualPeers = store.manualPeers - arg
        controller?.current?.takeIf { it.state == NodeState.Running }?.let { runCatching { it.rpc.call("addnode", listOf(arg, "remove")) } }
        peerResult = null
        peerVersion++
    }

    var storageReport: org.elektronnet.mobile.node.StorageReport? by mutableStateOf(null)

    fun refreshStorage() {
        val app = appContext ?: return
        storageReport = org.elektronnet.mobile.node.StorageScan.scan(app.filesDir, ChainConfig.datadirName, Chain.fromBuildName(ChainConfig.chain).subdir)
    }

    private fun logFiles(): List<File> {
        val app = appContext ?: return emptyList()
        val chain = Chain.fromBuildName(ChainConfig.chain)
        val dir = datadir?.let { if (chain.subdir.isEmpty()) it else File(it, chain.subdir) }
        val node = dir?.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("debug.log") }
        val helpers = File(app.filesDir, "network").walkTopDown().filter { it.isFile && it.name.contains(".log") }.toList()
        return node + helpers
    }

    @Volatile
    private var lastLogClean = 0L

    // trims the log files of the node, Tor and I2P to the days and size from the settings, call from a background thread
    fun cleanLogs(): org.elektronnet.mobile.node.LogCleaner.Result {
        val store = settings ?: return org.elektronnet.mobile.node.LogCleaner.Result(0, 0)
        lastLogClean = System.currentTimeMillis()
        return org.elektronnet.mobile.node.LogCleaner.clean(logFiles(), store.logDays, store.logMaxMb * 1024L * 1024L, lastLogClean)
    }

    private fun cleanLogsIfDue() {
        if (System.currentTimeMillis() - lastLogClean < LOG_CLEAN_EVERY_MS) return
        lastLogClean = System.currentTimeMillis()
        Thread { runCatching { cleanLogs() } }.start()
    }

    fun clearNodeLog() {
        controller?.current?.output?.clear()
    }

    fun clearHelperLog(tor: Boolean) {
        networkServices?.let { if (tor) it.clearTorOutput() else it.clearI2pOutput() }
    }

    fun telemetry(): org.elektronnet.mobile.node.Telemetry? {
        val supervisor = controller?.current?.takeIf { it.state == NodeState.Running } ?: return null
        return runCatching { supervisor.telemetry() }.getOrNull()
    }

    fun peers(): List<PeerRow>? {
        val supervisor = controller?.current?.takeIf { it.state == NodeState.Running } ?: return null
        val geo = geo()
        return runCatching { supervisor.peers().map { PeerRow(it, geo.lookup(it.address)) } }.getOrNull()
    }

    data class Diagnostics(val startedAt: Long, val warmup: String?, val lastLogAt: Long, val rpcProblem: String?)

    fun diagnostics(): Diagnostics? {
        val supervisor = controller?.current ?: return null
        return Diagnostics(supervisor.startedAt, supervisor.warmup, supervisor.output.lastAddedAt, supervisor.rpcProblem)
    }

    fun logTail(count: Int): List<String> = controller?.current?.output?.tail(count).orEmpty()

    fun clearCrash() {
        controller?.clearCrash()
    }

    var addressNotice: org.elektronnet.mobile.node.AddressKind? by mutableStateOf(null)

    var addressNothingToRenew: org.elektronnet.mobile.node.AddressKind? by mutableStateOf(null)

    fun renewAddress(kind: org.elektronnet.mobile.node.AddressKind) {
        val root = datadir ?: return
        val chain = Chain.fromBuildName(ChainConfig.chain)
        val keys = org.elektronnet.mobile.node.AddressKeys(File(root, chain.subdir))
        addressNotice = null
        addressNothingToRenew = null
        if (!keys.exists(kind)) {
            addressNothingToRenew = kind
            return
        }
        Thread {
            controller?.restartNode()
            if (keys.renew(kind)) addressNotice = kind
        }.start()
    }

    fun resetChainData(): Boolean {
        val dir = datadir ?: return false
        controller?.shutdown()
        return runCatching { org.elektronnet.mobile.node.DatadirReset.perform(dir, Chain.fromBuildName(ChainConfig.chain).subdir) }.isSuccess
    }

    // only the node restarts, Tor and I2P keep running, the next tick starts it again
    fun restartNode() {
        controller?.restartNode()
    }

    // node, Tor and I2P stop together and the next tick starts them again, for a stuck helper
    fun restartWithNetwork() {
        controller?.shutdown()
    }

    fun stopNow() {
        controller?.shutdown()
    }

    fun delayFor(snapshot: RuntimeSnapshot): Long = runtime?.suggestedDelayMs(snapshot, appVisible) ?: 30_000

    private fun installI2pData(context: Context, dir: File) {
        val target = File(dir, "certificates")
        if (target.isDirectory) return
        copyAssetTree(context, "i2pd/certificates", target)
    }

    private fun copyAssetTree(context: Context, asset: String, target: File) {
        val children = context.assets.list(asset).orEmpty()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            runCatching { context.assets.open(asset).use { input -> target.outputStream().use { input.copyTo(it) } } }
            return
        }
        target.mkdirs()
        children.forEach { copyAssetTree(context, "$asset/$it", File(target, it)) }
    }
}
