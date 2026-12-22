package io.github.balen920.cardscanner.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import io.github.balen920.cardscanner.CardScannerApp
import java.util.concurrent.TimeUnit

/** Gets new prices once a day over Wi-Fi, even when the app isn't opened. */
class CardListWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {

    override suspend fun doWork(): Result =
        if ((applicationContext as CardScannerApp).cards.updateIfOld()) Result.success() else Result.retry()

    companion object {
        fun schedule(context: Context) {
            val request = PeriodicWorkRequestBuilder<CardListWorker>(1, TimeUnit.DAYS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
                .build()
            WorkManager.getInstance(context)
                .enqueueUniquePeriodicWork("card-list", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
