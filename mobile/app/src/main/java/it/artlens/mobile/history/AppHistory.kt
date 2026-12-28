package it.artlens.mobile.history

import android.content.Context
import androidx.room.Room
import it.artlens.mobile.BuildConfig
import it.artlens.mobile.auth.accounts
import it.artlens.mobile.nodes.CloudApi
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

private var instance: HistoryRepository? = null

/** The history of the whole app: more screens use it, and the database must be opened only once. */
@Synchronized
fun appHistory(context: Context): HistoryRepository = instance ?: run {
    // Without "fallbackToDestructiveMigration": a change of the tables needs a migration, or the app stops in the tests.
    val database = Room.databaseBuilder(context.applicationContext, HistoryDatabase::class.java, "history.db").build()
    val client = OkHttpClient()
    HistoryRepository(database.history()) { userId ->
        val token = userToken(userId, currentUserId = { accounts.user.value?.id }, accounts::token)
        CloudApi(BuildConfig.CLOUD_URL.toHttpUrl(), client, token = token)
    }.also { instance = it }
}
