package com.ehgallery.app

import android.content.Context
import coil.ImageLoader
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.dedupe.DedupeRepository
import com.ehgallery.app.data.dedupe.DedupeStore
import com.ehgallery.app.data.dedupe.NetworkPauseController
import com.ehgallery.app.data.local.AppPreferences
import com.ehgallery.app.data.local.AndroidCookieCipher
import com.ehgallery.app.data.net.CookieStore
import com.ehgallery.app.data.net.EhApi
import com.ehgallery.app.data.net.EhHttp
import com.ehgallery.app.data.update.UpdateManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val prefs: AppPreferences = AppPreferences(appContext)
    val cookieStore: CookieStore = CookieStore(prefs, AndroidCookieCipher())
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Persistent dedupe state (also holds the global network pause deadline). */
    private val dedupeStore = DedupeStore(File(appContext.filesDir, "dedupe_store.json"))
    private val pauseController = NetworkPauseController(dedupeStore)

    /** The shared client: the pause gate runs before every site request (HTML/API/gdata/Coil). */
    private val httpClient = EhHttp.createClient(cookieStore, listOf(pauseController.gate()))
    val imageLoader: ImageLoader = EhHttp.createImageLoader(appContext, httpClient)
    private val api = EhApi(httpClient, cookieStore)
    val dedupe: DedupeRepository = DedupeRepository(
        context = appContext,
        client = httpClient,
        scope = appScope,
        imageLoader = imageLoader,
        store = dedupeStore,
    )
    val repository: EhRepository = EhRepository(
        context = appContext,
        prefs = prefs,
        api = api,
        cookieStore = cookieStore,
        imageLoader = imageLoader,
        appScope = appScope,
        httpClient = httpClient,
        dedupeRepository = dedupe,
    )

    /** 1.2.0 GitHub release updater (disabled in debug builds by the manager itself). */
    val updateManager: UpdateManager = UpdateManager(context = appContext, scope = appScope)
}
