package com.scantrader.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import com.scantrader.app.data.catalog.CardLanguageResolver
import com.scantrader.app.data.export.BlueprintNames
import com.scantrader.app.data.catalog.CardTraderPrices
import com.scantrader.app.data.catalog.CatalogLookup
import com.scantrader.app.data.catalog.CtExpansionResolver
import com.scantrader.app.data.catalog.ExpansionsSyncController
import com.scantrader.app.data.catalog.LocalSetCatalog
import com.scantrader.app.data.catalog.RiftboundCatalog
import com.scantrader.app.data.catalog.ScryfallEurPrices
import com.scantrader.app.data.catalog.ScryfallSetDownloader
import com.scantrader.app.data.catalog.TcgdexSetDownloader
import com.scantrader.app.data.db.AppDatabase
import com.scantrader.app.data.prefs.SecretStore
import com.scantrader.app.data.prefs.UserPreferences
import com.scantrader.app.network.cardtrader.CardTraderApi
import com.scantrader.app.data.repo.CardRepository
import com.scantrader.app.network.NetworkModule
import com.scantrader.app.network.scryfall.ScryfallApi
import com.scantrader.app.network.scryfall.ScryfallClient
import com.scantrader.app.network.scryfall.ScryfallSetApi
import com.scantrader.app.network.tcgdex.CachingTcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexApi
import com.scantrader.app.network.tcgdex.TcgdexResponseCache
import com.scantrader.app.network.tcgdex.TcgdexSetApi
import java.io.File
import com.scantrader.app.scan.CardOcr
import com.scantrader.app.scan.ScanSession
import com.scantrader.app.update.AppUpdateController
import com.scantrader.app.update.DisabledUpdateInstaller
import com.scantrader.app.update.DisabledUpdateSource
import com.scantrader.app.update.GithubReleaseUpdateSource
import com.scantrader.app.update.PackageUpdateInstaller
import com.scantrader.app.vision.GalleryMatcher
import com.scantrader.app.vision.CatalogUpdateWorker
import com.scantrader.app.vision.NeuralPackManager
import com.scantrader.app.vision.SilentCatalogUpdates
import com.scantrader.app.vision.PokemonCatalogController
import com.scantrader.app.vision.VisualRanker
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ScanTraderApp : Application(), ImageLoaderFactory {
    lateinit var database: AppDatabase
        private set
    lateinit var repository: CardRepository
        private set
    lateinit var catalog: CatalogLookup

    lateinit var riftbound: RiftboundCatalog

    /** One Piece, Dragon Ball, Yu-Gi-Oh!, Union Arena: catalogo CardTrader per espansione. */
    lateinit var ctGames: Map<com.scantrader.app.data.model.Game, com.scantrader.app.data.catalog.CtGameCatalog>

    lateinit var tracker: com.scantrader.app.tracker.TrackerLink
        private set
    lateinit var localSets: LocalSetCatalog
        private set
    lateinit var prefs: UserPreferences
        private set
    lateinit var ocr: CardOcr
        private set
    lateinit var visualRanker: VisualRanker
        private set
    lateinit var neuralPack: NeuralPackManager
        private set
    lateinit var catalogUpdates: SilentCatalogUpdates
        private set
    lateinit var pokemonCatalogs: PokemonCatalogController
        private set
    lateinit var galleryMatcher: GalleryMatcher
        private set
    lateinit var scryfall: ScryfallClient
        private set
    lateinit var tcgdexLive: CachingTcgdexApi
        private set
    lateinit var scryfallEur: ScryfallEurPrices
        private set
    lateinit var secrets: SecretStore
        private set
    lateinit var cardTraderPrices: CardTraderPrices
        private set
    lateinit var expansionResolver: CtExpansionResolver
        private set
    lateinit var expansionsSync: ExpansionsSyncController
        private set
    lateinit var languageResolver: CardLanguageResolver
        private set
    lateinit var blueprintNames: BlueprintNames
        private set
    lateinit var appUpdates: AppUpdateController
        private set
    val scanSession = ScanSession()

    /** Friends' collections (read-only snapshots) and «Mi interessa». */
    lateinit var friends: com.scantrader.app.data.repo.FriendRepository
        private set

    /** This phone's id and name in a shared collection. */
    lateinit var sharer: com.scantrader.app.data.prefs.SharerProfile
        private set

    /** A collection file opened from another app (VIEW / SEND), waiting for Home. */
    val incomingShare = kotlinx.coroutines.flow.MutableStateFlow<android.net.Uri?>(null)

    private val http by lazy { NetworkModule.client() }
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.create(this)
        repository = CardRepository(database)
        friends = com.scantrader.app.data.repo.FriendRepository(database)
        sharer = com.scantrader.app.data.prefs.SharerProfile(this)
        val scryfallRetrofit = NetworkModule.retrofit("https://api.scryfall.com/", http)
        scryfall = ScryfallClient(scryfallRetrofit.create(ScryfallApi::class.java))
        val tcgdexRetrofit = NetworkModule.retrofit("https://api.tcgdex.net/", http)
        val tcgdex = CachingTcgdexApi(
            tcgdexRetrofit.create(TcgdexApi::class.java),
            TcgdexResponseCache(File(cacheDir, "tcgdex")),
        )
        tcgdexLive = tcgdex
        localSets = LocalSetCatalog(
            dir = File(cacheDir, "set-catalog"),
            mtgSource = ScryfallSetDownloader(
                scryfallRetrofit.create(ScryfallSetApi::class.java),
                scryfall.gate,
            ),
            pokemonSource = TcgdexSetDownloader(tcgdexRetrofit.create(TcgdexSetApi::class.java)),
            scope = appScope,
        )
        scryfallEur = ScryfallEurPrices(scryfall)
        secrets = SecretStore(this)
        prefs = UserPreferences(this)
        // «Log diagnostici»: detailed logcat lines in release follow the saved switch.
        appScope.launch {
            prefs.defaults.collect { com.scantrader.app.scan.ScanDebug.diagnosticLogs = it.diagnosticLogs }
        }
        val cardTraderApi = NetworkModule.retrofit(
            "https://api.cardtrader.com/api/v2/",
            NetworkModule.cardTraderClient { secrets.getCardTraderToken() },
        ).create(CardTraderApi::class.java)
        expansionResolver = CtExpansionResolver(
            dao = database.expansions(),
            api = cardTraderApi,
            token = { secrets.getCardTraderToken() },
            blueprintCacheDir = File(cacheDir, "ct-blueprints"),
        )
        expansionsSync = ExpansionsSyncController(
            api = cardTraderApi,
            token = { secrets.getCardTraderToken() },
            dao = database.expansions(),
            prefs = prefs,
            scope = appScope,
            resolver = expansionResolver,
        )
        cardTraderPrices = CardTraderPrices(
            api = cardTraderApi,
            expansionResolver = expansionResolver,
            conditionCaps = { prefs.currentConditionCaps() },
            token = { secrets.getCardTraderToken() },
        )
        // Riftbound: catalogo da CardTrader (serve il token), salvato sul telefono
        riftbound = RiftboundCatalog(
            api = cardTraderApi,
            token = { secrets.getCardTraderToken() },
            file = File(filesDir, "riftbound/catalog.json"),
        )
        ctGames = com.scantrader.app.data.catalog.CtGameCatalog.GAME_IDS.mapValues { (g, id) ->
            com.scantrader.app.data.catalog.CtGameCatalog(g, id, cardTraderApi, { secrets.getCardTraderToken() }, File(filesDir, "catalogo-${g.csvLabel}"))
        }
        catalog = CatalogLookup(
            scryfall,
            tcgdex,
            localSets,
            riftbound,
            ctGames,
            pokemonExpansionCodes = { expansionResolver.pokemonCodes() },
        )
        // collegamento con il DLS Tracker: le carte salvate vanno nel registro e da li' su Cardtrader
        tracker = com.scantrader.app.tracker.TrackerLink(this, secrets, appScope, database, expansionResolver)
        languageResolver = CardLanguageResolver(scryfall, tcgdex)
        blueprintNames = BlueprintNames(scryfall, tcgdex) { repository.updateCard(it) }
        ocr = CardOcr()
        visualRanker = VisualRanker(http)
        neuralPack = NeuralPackManager(this, http)
        catalogUpdates = SilentCatalogUpdates(
            visionDir = File(filesDir, "vision"),
            http = http,
            forgetLoaded = neuralPack::forgetLoaded,
        )
        CatalogUpdateWorker.enqueue(this)
        pokemonCatalogs = PokemonCatalogController(
            visionDir = File(filesDir, "vision"),
            baseHttp = http,
            scope = appScope,
            onChanged = { neuralPack.ensurePokemonReady() },
        )
        galleryMatcher = GalleryMatcher(neuralPack, scryfall, tcgdex)
        val updateClient = http.newBuilder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.MINUTES)
            .callTimeout(0, TimeUnit.MILLISECONDS)
            .build()
        val updateSource = if (BuildConfig.GITHUB_SELF_UPDATE) {
            GithubReleaseUpdateSource(updateClient)
        } else {
            DisabledUpdateSource
        }
        appUpdates = AppUpdateController(
            context = this,
            source = updateSource,
            prefs = prefs,
            client = updateClient,
            installer = if (BuildConfig.GITHUB_SELF_UPDATE) {
                PackageUpdateInstaller(this)
            } else {
                DisabledUpdateInstaller
            },
            versionCode = BuildConfig.VERSION_CODE,
            sdkInt = android.os.Build.VERSION.SDK_INT,
            scope = appScope,
        )
        appScope.launch {
            val defaults = prefs.currentDefaults()
            scanSession.zoomRatio = defaults.zoomRatio
            scanSession.cameraId = defaults.cameraId
            scanSession.lensKey = defaults.lensKey
            scanSession.language = defaults.language
            scanSession.condition = defaults.condition
            // Warm only the last game's gallery if already downloaded (no network).
            neuralPack.ensureLoaded()
        }
    }

    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this)
            .okHttpClient { http }
            .crossfade(true)
            .respectCacheHeaders(false)
            .build()
}
