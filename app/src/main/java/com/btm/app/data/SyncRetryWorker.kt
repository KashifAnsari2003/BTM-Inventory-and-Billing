package com.btm.app.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters

class SyncRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val storeId = inputData.getString(KEY_STORE_ID)?.takeIf(String::isNotBlank) ?: return Result.failure()
        val db = AppDatabase.getInstance(applicationContext, storeId)
        val dao = db.pendingSyncDao()
        for (item in dao.nextBatch()) {
            val success = SupabaseManager.sendQueuedSync(applicationContext, item)
            if (!success) return Result.retry()
            dao.deleteById(item.id)
        }
        return if (dao.count() > 0) Result.retry() else Result.success()
    }

    companion object {
        private const val KEY_STORE_ID = "store_id"
        fun schedule(context: Context, storeId: String) {
            val request = OneTimeWorkRequestBuilder<SyncRetryWorker>()
                .setInputData(Data.Builder().putString(KEY_STORE_ID, storeId).build())
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("cloud-sync-$storeId", ExistingWorkPolicy.APPEND_OR_REPLACE, request)
        }
    }
}
