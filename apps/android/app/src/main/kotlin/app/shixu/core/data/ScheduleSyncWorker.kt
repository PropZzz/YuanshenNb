package app.shixu.core.data

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ScheduleSyncWorkerEntryPoint {
    fun scheduleRepository(): ScheduleRepository
}

/**
 * 断网恢复后自动回放本地 pending_schedule_mutations 的后台补传 Worker。
 */
class ScheduleSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            ScheduleSyncWorkerEntryPoint::class.java,
        )
        val repository = entryPoint.scheduleRepository()
        return when (repository.flushPendingMutations()) {
            is ScheduleFlushResult.RetryableFailure -> Result.retry()
            is ScheduleFlushResult.Completed -> {
                repository.refreshRollingWindow()
                Result.success()
            }
            ScheduleFlushResult.Empty,
            ScheduleFlushResult.Unauthenticated,
            -> Result.success()
        }
    }
}
