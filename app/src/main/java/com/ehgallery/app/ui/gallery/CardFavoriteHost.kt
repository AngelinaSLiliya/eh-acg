package com.ehgallery.app.ui.gallery

import android.widget.Toast
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ehgallery.app.core.toUserMessage
import com.ehgallery.app.data.EhRepository
import com.ehgallery.app.data.model.FavoriteCategory
import com.ehgallery.app.data.model.FavoriteEditor
import com.ehgallery.app.data.model.GalleryItem
import com.ehgallery.app.data.net.EhException
import com.ehgallery.app.ui.components.CardFavoriteActions
import com.ehgallery.app.ui.components.LocalCardFavoriteActions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/**
 * 1.3.0 画廊卡片心形收藏的宿主。
 *
 * 用法（在 AppRoot 中包住 NavHost 即可，所有使用 [com.ehgallery.app.ui.components.GalleryListCard]
 * 的页面会自动出现心形，无需改调用方）：
 *
 * ```
 * CardFavoriteProvider(
 *     repository = container.repository,
 *     onRequireLogin = { navController.navigate(Routes.LOGIN) },
 * ) {
 *     NavHost(...)
 * }
 * ```
 *
 * 交互与详情页保持一致：
 * - 未登录时点击卡片心形只触发 [onRequireLogin]；
 * - 已登录时打开现有 [FavoriteSheet]（读取 editor 预填分类/备注，失败时降级到缓存/默认分类）；
 * - 保存/移除成功后关闭面板并用 Toast 提示；登录失效时关闭面板、提示并触发 [onRequireLogin]。
 *
 * 心形实心/空心状态来自 [EhRepository.knownFavoritedGids]（本机成功收藏/取消后即时更新，
 * 登录/登出由仓库清空）。面板打开期间读到的 editor 状态只用于本次表单预填。
 * 注意：该集合只包含本机收藏操作/本地持久化过的 gid；收藏页从服务端加载的历史收藏
 * 需要数据层在加载收藏页时把它们并入 knownFavoritedGids，才能在本 Provider 下显示实心
 * （Provider 自身不会为了心形状态额外请求收藏列表）。
 */
@Composable
fun CardFavoriteProvider(
    repository: EhRepository,
    onRequireLogin: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // onRequireLogin 可能在重组间变化（例如导航 lambda 捕获了新的状态）；controller 长期存活，
    // 通过 rememberUpdatedState 始终调用最新的回调。
    val currentOnRequireLogin by rememberUpdatedState(onRequireLogin)
    val knownFavoritedGids by repository.knownFavoritedGids.collectAsStateWithLifecycle()

    val controller = remember(repository, scope) {
        CardFavoriteController(
            repository = repository,
            scope = scope,
            notify = { message ->
                Toast.makeText(context.applicationContext, message, Toast.LENGTH_SHORT).show()
            },
            requireLogin = { currentOnRequireLogin() },
        )
    }
    // rememberCoroutineScope 在离开组合时自动取消；这里再显式取消在途 job，避免销毁后落地旧状态。
    DisposableEffect(controller) {
        onDispose { controller.dispose() }
    }

    // 只有收藏集合变化时才重建 actions（并触发读取该 Local 的卡片重组）；
    // 面板内的输入/保存状态不会影响 content。
    val actions = remember(knownFavoritedGids, controller) {
        CardFavoriteActions(
            favoritedGids = knownFavoritedGids,
            onFavoriteClick = controller::onFavoriteClick,
        )
    }

    CompositionLocalProvider(LocalCardFavoriteActions provides actions) {
        Box(modifier = modifier.fillMaxSize()) {
            content()
            CardFavoriteSheetHost(controller)
        }
    }
}

/**
 * 面板单独放在子组合里读取 controller 状态：备注输入、保存/移除进度只会重组这里，
 * 不会让 Provider 的 content（整个 NavHost）跟着重组。
 */
@Composable
private fun CardFavoriteSheetHost(controller: CardFavoriteController) {
    val target = controller.target
    FavoriteSheet(
        sheet = controller.sheet,
        galleryTitle = target?.title.orEmpty(),
        onDismiss = controller::dismiss,
        onSelectCategory = controller::selectCategory,
        onNoteChange = controller::onNoteChange,
        onSave = controller::save,
        onRemove = controller::remove,
    )
}

/** 当前打开收藏面板的目标画廊；note 仅作为 editor 读取失败时的备注兜底（收藏页列表自带备注）。 */
internal data class CardFavoriteTarget(
    val gid: Long,
    val token: String,
    val title: String,
    val fallbackNote: String? = null,
)

/**
 * 卡片收藏面板的控制器。由 [CardFavoriteProvider] remember；也可以脱离 Compose 观察其
 * 状态（[sheet] / [target] 都是 snapshot state）。所有写操作都在主线程协程中执行，
 * 并通过 `sheet.busy/loading` 与自增 generation 防止重复提交和过期结果落地。
 */
@Stable
internal class CardFavoriteController(
    private val repository: EhRepository,
    private val scope: CoroutineScope,
    private val notify: (String) -> Unit,
    private val requireLogin: () -> Unit,
) {
    var sheet by mutableStateOf(FavoriteSheetUiState())
        private set

    var target by mutableStateOf<CardFavoriteTarget?>(null)
        private set

    private var loadJob: Job? = null
    private var actionJob: Job? = null

    /** 每次打开/关闭/销毁自增；异步结果只在代数未变时落地，避免旧请求污染新面板。 */
    private var generation: Int = 0
    private var disposed: Boolean = false

    // ---------------------------------------------------------------------
    // 打开面板
    // ---------------------------------------------------------------------

    fun onFavoriteClick(item: GalleryItem) {
        if (disposed) return
        if (!repository.auth.value.isLoggedIn) {
            requireLogin()
            return
        }
        // 面板已打开（加载中/可操作）或正在保存/移除时忽略重复点击，避免并行读写。
        if (sheet.visible || sheet.busy) return

        loadJob?.cancel()
        actionJob?.cancel()
        val myGeneration = ++generation
        target = CardFavoriteTarget(
            gid = item.gid,
            token = item.token,
            title = item.title,
            fallbackNote = item.favoriteNote,
        )
        sheet = FavoriteSheetUiState(visible = true, loading = true)
        loadJob = scope.launch {
            try {
                // 与详情页一致：editor 与收藏夹并行读取，互不阻塞。
                val (editorResult, categoriesResult) = coroutineScope {
                    val editorDeferred = async { attempt { repository.loadFavoriteEditor(item.gid, item.token) } }
                    val categoriesDeferred = async { attempt { repository.loadFavoriteCategories() } }
                    editorDeferred.await() to categoriesDeferred.await()
                }
                if (disposed || myGeneration != generation || !sheet.visible) return@launch

                val editorError = editorResult.exceptionOrNull()
                val categoriesError = categoriesResult.exceptionOrNull()
                if (editorError is EhException.NotLoggedIn || categoriesError is EhException.NotLoggedIn) {
                    expireSession()
                    return@launch
                }

                // editor 读取失败（repository 内部通常返回 null）不阻止收藏：
                // 降级到仓库缓存的收藏夹 / 本次 categories 结果 / 默认 10 个收藏夹。
                val currentTarget = target ?: return@launch
                val prefill = resolveCardFavoritePrefill(
                    editor = editorResult.getOrNull(),
                    repoCategories = repository.favoriteCategories.value,
                    remoteCategories = categoriesResult.getOrNull(),
                    knownFavoritedGids = repository.knownFavoritedGids.value,
                    gid = currentTarget.gid,
                    fallbackNote = currentTarget.fallbackNote,
                )
                sheet = sheet.copy(
                    loading = false,
                    categories = prefill.categories,
                    selectedCategory = prefill.selectedCategory,
                    note = prefill.note,
                    noteBytes = prefill.noteBytes,
                    currentlyFavorited = prefill.currentlyFavorited,
                    editorMissing = prefill.editorMissing,
                    error = null,
                )
            } catch (e: CancellationException) {
                throw e
            } finally {
                // 只有仍是当前代数的加载任务才能清空句柄；被取消的旧任务不能误清掉新任务。
                if (myGeneration == generation) loadJob = null
            }
        }
    }

    /** 用户关闭面板（点遮罩/下拉/返回键/关闭按钮）。保存或移除进行中时忽略。 */
    fun dismiss() {
        if (sheet.busy) return
        closeSheet()
    }

    fun selectCategory(index: Int) {
        val current = sheet
        if (!current.visible || current.loading || current.busy) return
        sheet = current.copy(selectedCategory = index, error = null)
    }

    fun onNoteChange(note: String) {
        val current = sheet
        if (!current.visible || current.loading || current.busy) return
        sheet = current.copy(
            note = note,
            noteBytes = favoriteNoteUtf8Bytes(note),
            error = null,
        )
    }

    // ---------------------------------------------------------------------
    // 保存 / 移除
    // ---------------------------------------------------------------------

    fun save() {
        val current = sheet
        val currentTarget = target ?: return
        if (!current.visible || current.loading || current.busy) return
        val category = current.selectedCategory
        if (category == null) {
            sheet = current.copy(error = "请先选择一个收藏分类，再保存。")
            return
        }
        if (current.noteBytes > FAVORITE_NOTE_MAX_BYTES) {
            sheet = current.copy(
                error = "备注过长：${current.noteBytes} 字节，最多 $FAVORITE_NOTE_MAX_BYTES 字节（约 66 个汉字），请删减后再保存。",
            )
            return
        }
        val myGeneration = generation
        val wasFavorited = current.currentlyFavorited
        val note = current.note
        sheet = current.copy(saving = true, error = null)
        actionJob = scope.launch {
            try {
                repository.saveFavorite(currentTarget.gid, currentTarget.token, category, note)
                if (disposed || myGeneration != generation) return@launch
                closeSheet()
                notify(if (wasFavorited) "已更新收藏分类" else "已收藏")
            } catch (e: CancellationException) {
                throw e
            } catch (e: EhException.NotLoggedIn) {
                if (disposed || myGeneration != generation) return@launch
                expireSession()
            } catch (e: Throwable) {
                if (disposed || myGeneration != generation) return@launch
                // 保留面板和已填内容，把错误显示在 sheet.error，便于修改后重试。
                sheet = sheet.copy(saving = false, removing = false, error = e.toUserMessage())
            } finally {
                actionJob = null
            }
        }
    }

    fun remove() {
        val current = sheet
        val currentTarget = target ?: return
        if (!current.visible || current.loading || current.busy || !current.currentlyFavorited) return
        val myGeneration = generation
        sheet = current.copy(removing = true, error = null)
        actionJob = scope.launch {
            try {
                repository.removeFavorite(currentTarget.gid, currentTarget.token)
                if (disposed || myGeneration != generation) return@launch
                closeSheet()
                notify("已取消收藏")
            } catch (e: CancellationException) {
                throw e
            } catch (e: EhException.NotLoggedIn) {
                if (disposed || myGeneration != generation) return@launch
                expireSession()
            } catch (e: Throwable) {
                if (disposed || myGeneration != generation) return@launch
                sheet = sheet.copy(saving = false, removing = false, error = e.toUserMessage())
            } finally {
                actionJob = null
            }
        }
    }

    // ---------------------------------------------------------------------
    // 生命周期 / 内部工具
    // ---------------------------------------------------------------------

    /** 组件销毁：取消所有在途任务并让它们的结果失效。rememberCoroutineScope 也会取消 scope。 */
    fun dispose() {
        if (disposed) return
        disposed = true
        generation++
        loadJob?.cancel()
        loadJob = null
        actionJob?.cancel()
        actionJob = null
    }

    /** 关闭面板并让所有在途结果失效（只取消加载任务；保存/移除任务由自身 finally 收尾）。 */
    private fun closeSheet() {
        generation++
        loadJob?.cancel()
        loadJob = null
        target = null
        sheet = FavoriteSheetUiState()
    }

    /**
     * 弹窗读写时发现登录失效：关闭弹窗、提示，并让界面跳转登录页。
     * 不取消 loadJob：若由加载任务自身调用，取消会中断后续提示；generation 已自增，
     * 旧加载结果不会再落地。
     */
    private fun expireSession() {
        generation++
        loadJob = null
        target = null
        sheet = FavoriteSheetUiState()
        notify(EhException.NotLoggedIn.toUserMessage())
        requireLogin()
    }

    private suspend fun <T> attempt(block: suspend () -> T): Result<T> =
        try {
            Result.success(block())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            Result.failure(e)
        }
}

// -------------------------------------------------------------------------
// 纯逻辑（JVM 单测覆盖）
// -------------------------------------------------------------------------

/** 收藏面板一次打开的预填结果。 */
internal data class CardFavoritePrefill(
    val categories: List<FavoriteCategory>,
    val selectedCategory: Int?,
    val note: String,
    val noteBytes: Int,
    val currentlyFavorited: Boolean,
    val editorMissing: Boolean,
)

/** 备注在站点端最多 200 个 UTF-8 字节（与详情页 [FAVORITE_NOTE_MAX_BYTES] 一致）。 */
internal fun favoriteNoteUtf8Bytes(note: String): Int = note.toByteArray(Charsets.UTF_8).size

/**
 * 按详情页同款优先级计算卡片收藏面板的初始状态：
 * - 收藏夹：editor.categories → 仓库缓存 favoriteCategories → 本次 loadFavoriteCategories 结果 → 默认 10 个；
 * - 已选分类：editor.state.category（不在收藏夹列表内则不选并提示）；
 * - 备注：editor.state.note → 列表项自带备注（收藏页）→ 空；
 * - 是否已收藏：editor.state.favorited 为 true 或 gid 在 knownFavoritedGids 中；
 * - editorMissing：已收藏但没能读到 editor，或读到的 editor 没有分类（保存可能覆盖原备注/分类，界面给出警告）。
 */
internal fun resolveCardFavoritePrefill(
    editor: FavoriteEditor?,
    repoCategories: List<FavoriteCategory>,
    remoteCategories: List<FavoriteCategory>?,
    knownFavoritedGids: Set<Long>,
    gid: Long,
    fallbackNote: String? = null,
): CardFavoritePrefill {
    val categories = editor?.categories?.takeIf { it.isNotEmpty() }
        ?: repoCategories.takeIf { it.isNotEmpty() }
        ?: remoteCategories?.takeIf { it.isNotEmpty() }
        ?: EhRepository.defaultFavoriteCategories()
    val favorited = editor?.state?.favorited == true || gid in knownFavoritedGids
    val wantedCategory = editor?.state?.category
    val note = editor?.state?.note ?: fallbackNote.orEmpty()
    return CardFavoritePrefill(
        categories = categories,
        selectedCategory = wantedCategory?.takeIf { wanted -> categories.any { it.index == wanted } },
        note = note,
        noteBytes = favoriteNoteUtf8Bytes(note),
        currentlyFavorited = favorited,
        editorMissing = favorited && (editor == null || editor.state.category == null),
    )
}
