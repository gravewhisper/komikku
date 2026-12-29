package eu.kanade.tachiyomi.ui.browse.scanner

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.produceState
import cafe.adriel.voyager.core.model.StateScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import com.aallam.similarity.NormalizedLevenshtein
import eu.kanade.domain.source.service.SourcePreferences
import eu.kanade.tachiyomi.source.Source
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.collections.immutable.persistentListOf
import kotlinx.collections.immutable.persistentSetOf
import kotlinx.collections.immutable.toImmutableList
import kotlinx.collections.immutable.toImmutableSet
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import logcat.LogPriority
import mihon.domain.manga.model.toDomainManga
import tachiyomi.core.common.util.QuerySanitizer.sanitize
import tachiyomi.core.common.util.system.logcat
import tachiyomi.domain.manga.interactor.GetManga
import tachiyomi.domain.manga.interactor.NetworkToLocalManga
import tachiyomi.domain.manga.model.Manga
import tachiyomi.domain.source.service.SourceManager
import uy.kohesive.injekt.Injekt
import uy.kohesive.injekt.api.get
import java.util.concurrent.Executors

class TitleScanScreenModel(
    private val initialImageUri: String? = null,
    private val sourcePreferences: SourcePreferences = Injekt.get(),
    private val sourceManager: SourceManager = Injekt.get(),
    private val networkToLocalManga: NetworkToLocalManga = Injekt.get(),
    private val getManga: GetManga = Injekt.get(),
) : StateScreenModel<TitleScanScreenModel.State>(
    State(
        aiEnabled = sourcePreferences.titleScanAiEnabled.get(),
        hasGeminiApiKey = sourcePreferences.titleScanGeminiApiKey.get().isNotBlank(),
        pinnedSourcesOnly = sourcePreferences.titleScanPinnedSourcesOnly.get(),
    ),
) {

    private val searchDispatcher = Executors.newFixedThreadPool(5).asCoroutineDispatcher()
    private val normalizedLevenshtein = NormalizedLevenshtein()
    private var imageLoadJob: Job? = null
    private var ocrJob: Job? = null
    private var aiJob: Job? = null
    private var searchJob: Job? = null
    private var searchGeneration = 0L
    private var initialUriConsumed = false

    init {
        screenModelScope.launch {
            sourcePreferences.titleScanAiEnabled.changes().collectLatest { enabled ->
                mutableState.update { it.copy(aiEnabled = enabled) }
            }
        }
        screenModelScope.launch {
            sourcePreferences.titleScanGeminiApiKey.changes().collectLatest { key ->
                mutableState.update { it.copy(hasGeminiApiKey = key.isNotBlank()) }
            }
        }
        screenModelScope.launch {
            sourcePreferences.titleScanPinnedSourcesOnly.changes().collectLatest { pinnedOnly ->
                mutableState.update { it.copy(pinnedSourcesOnly = pinnedOnly) }
            }
        }
        screenModelScope.launch {
            sourceManager.isInitialized.first { it }
            updateHasPinnedSources()
            sourcePreferences.pinnedSources.changes().collectLatest {
                updateHasPinnedSources()
            }
        }
    }

    override fun onDispose() {
        imageLoadJob?.cancel()
        searchJob?.cancel()
        aiJob?.cancel()
        ocrJob?.cancel()
        searchDispatcher.close()
        super.onDispose()
    }

    fun consumeInitialImageIfNeeded(context: Context) {
        if (initialUriConsumed || initialImageUri.isNullOrBlank()) return
        initialUriConsumed = true
        val uri = runCatching { Uri.parse(initialImageUri) }.getOrNull() ?: return
        processImageUri(context, uri)
    }

    @Composable
    fun getManga(initialManga: Manga): androidx.compose.runtime.State<Manga> {
        return produceState(initialValue = initialManga) {
            getManga.subscribe(initialManga.url, initialManga.source)
                .filterNotNull()
                .collectLatest { manga ->
                    value = manga
                }
        }
    }

    private fun updateHasPinnedSources() {
        mutableState.update { it.copy(hasPinnedSources = computeHasPinnedSources()) }
    }

    private fun computeHasPinnedSources(): Boolean {
        val enabledLanguages = sourcePreferences.enabledLanguages.get()
        val disabledSources = sourcePreferences.disabledSources.get()
        val pinnedSources = sourcePreferences.pinnedSources.get()
        return sourceManager.getVisibleSources().any {
            it.lang in enabledLanguages && "${it.id}" !in disabledSources && "${it.id}" in pinnedSources
        }
    }

    fun toggleAiEnabled(): Boolean {
        if (sourcePreferences.titleScanGeminiApiKey.get().isBlank()) {
            return false
        }
        val next = !state.value.aiEnabled
        sourcePreferences.titleScanAiEnabled.set(next)
        return true
    }

    fun processImageUri(context: Context, uri: Uri) {
        imageLoadJob?.cancel()
        ocrJob?.cancel()
        aiJob?.cancel()
        searchJob?.cancel()

        mutableState.update {
            it.copy(
                stage = Stage.Review,
                isReadingOcr = true,
                isExtractingAi = false,
                textLines = persistentListOf(),
                selectedLineIds = persistentSetOf(),
                aiTitles = persistentListOf(),
                query = "",
                errorMessage = null,
            )
        }

        imageLoadJob = screenModelScope.launch {
            try {
                val bitmap = TitleScanExtractor.decodeBitmapFromUri(context, uri)
                if (bitmap == null) {
                    mutableState.update {
                        it.copy(
                            stage = Stage.Camera,
                            isReadingOcr = false,
                            errorMessage = "Could not load image",
                        )
                    }
                    return@launch
                }
                startOcrOnBitmap(bitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                mutableState.update {
                    it.copy(
                        stage = Stage.Camera,
                        isReadingOcr = false,
                        errorMessage = e.message ?: "Failed to load image",
                    )
                }
            }
        }
    }

    fun onBitmapCaptured(bitmap: Bitmap) {
        imageLoadJob?.cancel()
        startOcrOnBitmap(bitmap)
    }

    private fun startOcrOnBitmap(bitmap: Bitmap) {
        ocrJob?.cancel()
        aiJob?.cancel()
        searchJob?.cancel()

        mutableState.update {
            it.copy(
                stage = Stage.Review,
                capturedBitmap = bitmap,
                isReadingOcr = true,
                isExtractingAi = false,
                textLines = persistentListOf(),
                selectedLineIds = persistentSetOf(),
                aiTitles = persistentListOf(),
                query = "",
                results = persistentListOf(),
                errorMessage = null,
            )
        }

        ocrJob = screenModelScope.launch {
            val lines = try {
                TitleScanExtractor.recognizeTextLines(bitmap)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                emptyList()
            }

            mutableState.update {
                it.copy(
                    isReadingOcr = false,
                    textLines = lines.toImmutableList(),
                )
            }

            val shouldAutoRunAi = state.value.aiEnabled &&
                sourcePreferences.titleScanGeminiApiKey.get().isNotBlank()

            if (shouldAutoRunAi) {
                runAiExtraction(autoSearchOnResult = true)
            }
        }
    }

    fun toggleLineSelection(lineId: Int) {
        mutableState.update { current ->
            val updatedIds = if (lineId in current.selectedLineIds) {
                current.selectedLineIds - lineId
            } else {
                current.selectedLineIds + lineId
            }
            val joined = current.textLines
                .filter { it.id in updatedIds }
                .joinToString(" ") { it.text.trim() }
                .trim()
            current.copy(
                selectedLineIds = updatedIds.toImmutableSet(),
                query = joined,
            )
        }
    }

    fun updateQuery(query: String) {
        mutableState.update { it.copy(query = query) }
    }

    fun selectSuggestedTitle(title: String, triggerSearch: Boolean = true) {
        mutableState.update { it.copy(query = title) }
        if (triggerSearch) {
            searchSources(title)
        }
    }

    fun runAiExtraction(autoSearchOnResult: Boolean = false) {
        val bitmap = state.value.capturedBitmap ?: return
        val apiKey = sourcePreferences.titleScanGeminiApiKey.get().trim()
        if (apiKey.isBlank()) {
            mutableState.update { it.copy(errorMessage = "Set a Gemini API key in Settings → Browse → Title Scanner") }
            return
        }

        aiJob?.cancel()
        mutableState.update {
            it.copy(
                isExtractingAi = true,
                errorMessage = null,
            )
        }

        aiJob = screenModelScope.launch {
            try {
                val ocrText = state.value.textLines.joinToString("\n") { it.text }
                val model = sourcePreferences.titleScanGeminiModel.get()
                val titles = TitleScanExtractor.extractTitlesWithGemini(
                    bitmap = bitmap,
                    ocrText = ocrText,
                    apiKey = apiKey,
                    model = model,
                )

                if (titles.isEmpty()) {
                    mutableState.update {
                        it.copy(
                            isExtractingAi = false,
                            aiTitles = persistentListOf(),
                            errorMessage = "AI could not find a manga title. Tap a text box or type it below.",
                        )
                    }
                    return@launch
                }

                val primaryTitle = titles.first()
                mutableState.update {
                    it.copy(
                        isExtractingAi = false,
                        aiTitles = titles.toImmutableList(),
                        query = primaryTitle,
                    )
                }

                if (autoSearchOnResult) {
                    searchSources(primaryTitle)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logcat(LogPriority.ERROR, e)
                mutableState.update {
                    it.copy(
                        isExtractingAi = false,
                        errorMessage = e.message ?: "AI extraction failed",
                    )
                }
            }
        }
    }

    fun setPinnedSourcesOnly(pinnedOnly: Boolean) {
        sourcePreferences.titleScanPinnedSourcesOnly.set(pinnedOnly)
        mutableState.update { it.copy(pinnedSourcesOnly = pinnedOnly) }
        val currentQuery = state.value.query.trim()
        if (state.value.stage == Stage.Results && currentQuery.isNotEmpty()) {
            searchSources(currentQuery, pinnedOnlyOverride = pinnedOnly)
        }
    }

    fun openManualEntry() {
        searchJob?.cancel()
        mutableState.update {
            it.copy(
                stage = Stage.Results,
                isSearching = false,
                searchedSourcesCount = 0,
                totalSourcesCount = 0,
                results = persistentListOf(),
                failedSources = persistentListOf(),
                errorMessage = null,
            )
        }
    }

    fun searchSources(
        rawQuery: String = state.value.query,
        pinnedOnlyOverride: Boolean? = null,
    ) {
        val query = rawQuery.trim()
        if (query.isEmpty()) return

        searchJob?.cancel()
        val generation = ++searchGeneration
        val usePinnedOnly = pinnedOnlyOverride ?: state.value.pinnedSourcesOnly

        mutableState.update {
            it.copy(
                stage = Stage.Results,
                query = query,
                isSearching = true,
                searchedSourcesCount = 0,
                totalSourcesCount = 0,
                results = persistentListOf(),
                failedSources = persistentListOf(),
                errorMessage = null,
            )
        }

        searchJob = screenModelScope.launch {
            sourceManager.isInitialized.first { it }
            if (generation != searchGeneration) return@launch

            val enabledLanguages = sourcePreferences.enabledLanguages.get()
            val disabledSources = sourcePreferences.disabledSources.get()
            val pinnedSources = sourcePreferences.pinnedSources.get()

            val allEnabled = sourceManager.getVisibleSources()
                .filter { it.lang in enabledLanguages && "${it.id}" !in disabledSources }
                .sortedWith(
                    compareBy(
                        { "${it.id}" !in pinnedSources },
                        { "${it.name.lowercase()} (${it.lang})" },
                    ),
                )

            val pinnedEnabled = allEnabled.filter { "${it.id}" in pinnedSources }
            val targetSources = if (usePinnedOnly && pinnedEnabled.isNotEmpty()) {
                pinnedEnabled
            } else {
                allEnabled
            }

            mutableState.update {
                it.copy(
                    hasPinnedSources = pinnedEnabled.isNotEmpty(),
                    isSearching = targetSources.isNotEmpty(),
                    totalSourcesCount = targetSources.size,
                )
            }

            if (targetSources.isEmpty()) return@launch

            val collected = mutableListOf<ScanMatch>()
            val failed = mutableListOf<String>()
            val lock = Any()
            val sanitizedQuery = query.sanitize()
            val normalizedQuery = query.lowercase()

            targetSources.map { source ->
                async {
                    val isPinned = "${source.id}" in pinnedSources
                    var failureLabel: String? = null
                    val sourceMatches = try {
                        val page = withTimeoutOrNull(SOURCE_SEARCH_TIMEOUT_MS) {
                            withContext(searchDispatcher) {
                                source.getSearchManga(1, sanitizedQuery, source.getFilterList())
                            }
                        }
                        if (page == null) {
                            failureLabel = "${source.name} (timed out)"
                            emptyList()
                        } else {
                            val localMangas = page.mangas
                                .map { it.toDomainManga(source.id) }
                                .distinctBy { it.url }
                                .let { networkToLocalManga(it) }

                            localMangas
                                .take(6)
                                .map { manga ->
                                    val similarity = computeSimilarity(normalizedQuery, manga.title.lowercase())
                                    ScanMatch(
                                        manga = manga,
                                        sourceName = source.name,
                                        sourceLang = source.lang,
                                        isPinnedSource = isPinned,
                                        similarity = similarity,
                                    )
                                }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        logcat(LogPriority.WARN, e) { "Title scan search failed for ${source.name}" }
                        failureLabel = source.name
                        emptyList()
                    }

                    if (!isActive || generation != searchGeneration) return@async

                    val (sortedSnapshot, failedSnapshot) = synchronized(lock) {
                        collected.addAll(sourceMatches)
                        if (failureLabel != null) {
                            failed.add(failureLabel)
                        }
                        val sorted = collected
                            .sortedWith(
                                compareByDescending<ScanMatch> { it.similarity >= STRONG_MATCH_THRESHOLD }
                                    .thenByDescending { it.isPinnedSource }
                                    .thenByDescending { it.similarity }
                                    .thenBy { it.sourceName.lowercase() },
                            )
                            .toImmutableList()
                        sorted to failed.toImmutableList()
                    }

                    mutableState.update { current ->
                        if (generation != searchGeneration) return@update current
                        current.copy(
                            searchedSourcesCount = current.searchedSourcesCount + 1,
                            results = sortedSnapshot,
                            failedSources = failedSnapshot,
                        )
                    }
                }
            }.awaitAll()

            if (isActive && generation == searchGeneration) {
                mutableState.update { it.copy(isSearching = false) }
            }
        }
    }

    private fun computeSimilarity(normalizedQuery: String, normalizedTitle: String): Double {
        if (normalizedTitle == normalizedQuery) return 1.0
        val lev = normalizedLevenshtein.similarity(normalizedQuery, normalizedTitle)
        return if (normalizedTitle.contains(normalizedQuery) || normalizedQuery.contains(normalizedTitle)) {
            maxOf(lev, 0.85)
        } else {
            lev
        }
    }

    fun returnToCamera() {
        imageLoadJob?.cancel()
        ocrJob?.cancel()
        aiJob?.cancel()
        searchJob?.cancel()
        mutableState.update {
            it.copy(
                stage = Stage.Camera,
                capturedBitmap = null,
                isReadingOcr = false,
                isExtractingAi = false,
                isSearching = false,
                textLines = persistentListOf(),
                selectedLineIds = persistentSetOf(),
                aiTitles = persistentListOf(),
                results = persistentListOf(),
                failedSources = persistentListOf(),
                errorMessage = null,
            )
        }
    }

    fun returnToReview() {
        searchJob?.cancel()
        val hasImage = state.value.capturedBitmap != null
        mutableState.update {
            it.copy(
                stage = if (hasImage) Stage.Review else Stage.Camera,
                isSearching = false,
                errorMessage = null,
            )
        }
    }

    fun showError(message: String) {
        mutableState.update { it.copy(errorMessage = message) }
    }

    fun clearError() {
        mutableState.update { it.copy(errorMessage = null) }
    }

    enum class Stage {
        Camera,
        Review,
        Results,
    }

    @Immutable
    data class ScanMatch(
        val manga: Manga,
        val sourceName: String,
        val sourceLang: String,
        val isPinnedSource: Boolean,
        val similarity: Double,
    )

    @Immutable
    data class State(
        val stage: Stage = Stage.Camera,
        val capturedBitmap: Bitmap? = null,
        val isReadingOcr: Boolean = false,
        val isExtractingAi: Boolean = false,
        val textLines: ImmutableList<ScannedTextLine> = persistentListOf(),
        val selectedLineIds: ImmutableSet<Int> = persistentSetOf(),
        val aiTitles: ImmutableList<String> = persistentListOf(),
        val query: String = "",
        val aiEnabled: Boolean = false,
        val hasGeminiApiKey: Boolean = false,
        val pinnedSourcesOnly: Boolean = true,
        val hasPinnedSources: Boolean = false,
        val isSearching: Boolean = false,
        val searchedSourcesCount: Int = 0,
        val totalSourcesCount: Int = 0,
        val results: ImmutableList<ScanMatch> = persistentListOf(),
        val failedSources: ImmutableList<String> = persistentListOf(),
        val errorMessage: String? = null,
    )

    companion object {
        private const val STRONG_MATCH_THRESHOLD = 0.72
        private const val SOURCE_SEARCH_TIMEOUT_MS = 12_000L
    }
}
