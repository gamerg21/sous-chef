package com.georgevina.souschef

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.*
import java.io.IOException
import java.util.concurrent.TimeUnit

// There is one selected kitchen. Never persist a URL, cookie, household ID
// or database path in a job. Recheck the encrypted consent at each run.
internal object ServerJobs {
    const val PERIODIC = 7101
    const val LEAVING = 7102

    fun schedule(context: Context, enabled: Boolean, leaving: Boolean = false): Boolean = runCatching {
        val scheduler = requireNotNull(context.getSystemService(JobScheduler::class.java))
        if (!enabled) {
            scheduler.cancel(PERIODIC)
            scheduler.cancel(LEAVING)
            return true
        }
        fun job(id: Int) = JobInfo.Builder(id, ComponentName(context, ServerSyncJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true)
        if (scheduler.getPendingJob(PERIODIC) == null &&
            scheduler.schedule(job(PERIODIC).setPeriodic(TimeUnit.MINUTES.toMillis(30)).build()) != JobScheduler.RESULT_SUCCESS)
            return false
        !leaving || scheduler.getPendingJob(LEAVING) != null ||
            scheduler.schedule(job(LEAVING).build()) == JobScheduler.RESULT_SUCCESS
    }.getOrDefault(false)

    // Main thread. MainActivity is singleTask. Reuse its writer and state
    // while stopped. If a cold job is already running, finish any local
    // transaction before a new model takes its first SQLite snapshot.
    private var owner: Kitchen? = null
    private var worker: Job? = null

    fun attach(kitchen: Kitchen): Job? {
        owner = kitchen
        return worker?.also { it.cancel() }
    }

    fun detach(kitchen: Kitchen, close: () -> Unit) {
        if (owner === kitchen) owner = null
        val active = worker
        if (active == null) close() else {
            active.invokeOnCompletion { close() }
            active.cancel()
        }
    }

    fun start(app: Application, scope: CoroutineScope, done: (Boolean) -> Unit): Job? {
        if (worker != null) return null
        val kitchen = owner
        var reschedule = false
        val task = scope.launch(start = CoroutineStart.LAZY) {
            reschedule = try {
                if (kitchen != null) kitchen.syncWhileAway()
                else withContext(Dispatchers.IO) { syncClosedKitchen(app) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                error is IOException && error !is ServerIssue && error !is ServerSessionEnded
            }
        }
        worker = task
        task.invokeOnCompletion {
            if (worker === task) worker = null
            done(reschedule)
        }
        task.start()
        return task
    }

    private suspend fun syncClosedKitchen(app: Application): Boolean {
        val selection = KitchenSelection(app)
        val key = selection.current() as? ServerKey ?: return false
        val vault = ServerVault(EncryptedAccountFile(app, "kitchen-server-v1"))
        if (vault.load()?.background?.contains(key.database) != true || !app.getDatabasePath(key.database).isFile)
            return false
        KitchenStore(app, key).use { store ->
            currentCoroutineContext().ensureActive()
            CompanionServer(app, vault).automatic(store, Placement(app.assets), background = true) { apply ->
                currentCoroutineContext().ensureActive()
                if (selection.current() != key) throw ServerDeferred()
                apply()
            }
        }
        ExpiryAlerts.sync(app)
        KitchenWidgets.refresh(app)
        return false
    }
}

class ServerSyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val tasks = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        val task = ServerJobs.start(application, scope) { retry ->
            if (tasks.remove(params.jobId) != null)
                jobFinished(params, retry && params.jobId == ServerJobs.LEAVING)
        } ?: return false
        if (task.isActive) tasks[params.jobId] = task
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        tasks.remove(params.jobId)?.cancel()
        return params.jobId == ServerJobs.LEAVING
    }

    override fun onDestroy() {
        tasks.clear()
        scope.cancel()
        super.onDestroy()
    }
}
