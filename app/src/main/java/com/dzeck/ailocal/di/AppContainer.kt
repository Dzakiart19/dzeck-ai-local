package com.dzeck.ailocal.di

import android.content.Context
import com.dzeck.ailocal.agent.AgentOrchestrator
import com.dzeck.ailocal.agent.AgentTraceRepository
import com.dzeck.ailocal.agent.ToolCallParser
import com.dzeck.ailocal.agent.ToolExecutor
import com.dzeck.ailocal.agent.ToolRegistry
import com.dzeck.ailocal.data.db.DzeckDatabase
import com.dzeck.ailocal.data.prefs.SecureApiKeyStore
import com.dzeck.ailocal.data.prefs.SettingsRepository
import com.dzeck.ailocal.inference.LlamaCppEngine
import com.dzeck.ailocal.inference.ModelStore
import com.dzeck.ailocal.search.WebSearchProviderManager
import com.dzeck.ailocal.tools.DefaultTools
import com.dzeck.ailocal.tools.ToolContext
import com.dzeck.ailocal.tools.file.SafDocumentStore
import com.dzeck.ailocal.tools.web.WebReader
import com.dzeck.ailocal.util.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * Manual dependency container. One instance lives on the Application; there
 * is intentionally no service locator magic - screens receive the container
 * and build their ViewModels through small factories.
 */
class AppContainer(val appContext: Context) {

    val applicationScope: CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val database: DzeckDatabase = DzeckDatabase.build(appContext)

    val networkMonitor: NetworkMonitor = NetworkMonitor(appContext)

    val settingsRepository: SettingsRepository = SettingsRepository(appContext)

    val secureApiKeyStore: SecureApiKeyStore = SecureApiKeyStore(appContext)

    /** Client for search APIs (redirects followed by OkHttp itself). */
    val searchHttpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()

    /**
     * Client for web reading: automatic redirects are disabled so every hop
     * can be validated against SSRF rules by WebReader.
     */
    val webHttpClient: OkHttpClient = searchHttpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    val webSearchProviderManager: WebSearchProviderManager =
        WebSearchProviderManager(settingsRepository, secureApiKeyStore, searchHttpClient)

    val webReader: WebReader = WebReader(webHttpClient)

    val safDocumentStore: SafDocumentStore = SafDocumentStore(appContext)

    val toolContext: ToolContext = ToolContext(
        appContext = appContext,
        webReader = webReader,
        searchManager = webSearchProviderManager,
        networkMonitor = networkMonitor,
        memoryDao = database.memoryDao(),
        documentStore = safDocumentStore
    )

    val toolRegistry: ToolRegistry = ToolRegistry(DefaultTools.create())

    val toolCallParser: ToolCallParser = ToolCallParser()

    val inferenceEngine: LlamaCppEngine = LlamaCppEngine(appContext, toolCallParser)

    val agentTraceRepository: AgentTraceRepository =
        AgentTraceRepository(database.agentTraceDao(), applicationScope)

    val toolExecutor: ToolExecutor = ToolExecutor(toolRegistry)

    val agentOrchestrator: AgentOrchestrator = AgentOrchestrator(
        engine = inferenceEngine,
        registry = toolRegistry,
        executor = toolExecutor,
        traceRepository = agentTraceRepository,
        toolContext = toolContext,
        systemPromptTemplate = runCatching {
            appContext.assets.open(AgentOrchestrator.SYSTEM_PROMPT_ASSET)
                .use { stream -> stream.readBytes().decodeToString() }
        }.getOrNull()
    )

    val modelStore: ModelStore = ModelStore(appContext)
}
