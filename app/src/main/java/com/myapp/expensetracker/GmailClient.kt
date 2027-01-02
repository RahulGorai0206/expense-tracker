package com.myapp.expensetracker

import android.content.Context
import com.google.gson.JsonParseException
import kotlinx.coroutines.CancellationException
import okhttp3.OkHttpClient
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.io.IOException
import java.util.concurrent.TimeUnit

/** A failed Gmail request, with a message written for the user. */
class GmailException(message: String) : Exception(message)

/**
 * Reads bank emails through the user's own Apps Script deployment.
 *
 * Separate from [GoogleSheetsLogger]'s client for two reasons: Gmail searches
 * can outlast its default timeout, and email text must never reach its request
 * logging.
 */
object GmailClient {

    const val PAGE_SIZE = 25

    private val api: GoogleSheetsApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://script.google.com/")
            .addConverterFactory(GsonConverterFactory.create())
            .client(
                OkHttpClient.Builder()
                    .connectTimeout(20, TimeUnit.SECONDS)
                    .readTimeout(120, TimeUnit.SECONDS)
                    .build()
            )
            .build()
            .create(GoogleSheetsApi::class.java)
    }

    fun isConfigured(context: Context): Boolean = credentials(context) != null

    /** [complete] is false when an older script hid some of the labels. */
    data class Labels(val names: List<String>, val complete: Boolean)

    suspend fun labels(context: Context): Labels =
        call(context) { url, key -> api.gmailLabels(url, key) }.let {
            Labels(it.labels.orEmpty().filterNotNull(), it.all_labels == true)
        }

    suspend fun fetch(context: Context, label: String, since: Long, offset: Int): GmailResponse =
        call(context) { url, key -> api.gmailFetch(url, key, label, since, offset, PAGE_SIZE) }

    private fun credentials(context: Context): Pair<String, String>? {
        val prefs = context.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        val url = prefs.getString("script_url", "").orEmpty()
        val key = prefs.getString("api_key", "").orEmpty()
        return if (url.isBlank() || key.isBlank()) null else url to key
    }

    private suspend fun call(
        context: Context,
        request: suspend (url: String, key: String) -> GmailResponse
    ): GmailResponse {
        val (url, key) = credentials(context)
            ?: throw GmailException("Connect Google Sheets first.")
        val response = try {
            request(url, key)
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpException) {
            throw GmailException("Your script returned an error (${e.code()}).")
        } catch (e: JsonParseException) {
            // Google answers with a sign-in or error page instead of JSON.
            throw GmailException(
                "Your script didn't answer properly. Check that Gmail access is approved and it's deployed for \"Anyone\"."
            )
        } catch (e: IOException) {
            throw GmailException("Couldn't reach your script. Check your internet connection.")
        } catch (e: Exception) {
            throw GmailException("Unexpected error: ${e.javaClass.simpleName}")
        }
        if (!response.success) throw GmailException(explain(response.error))
        DeployedScript.record(context, response.script_version)
        return response
    }

    internal fun explain(error: String?): String = when {
        error == null -> "Your script reported an unknown error."
        error.startsWith("Unknown action") ->
            "Your script is an older version. Copy the new one from Google Sheets Sync, then redeploy it."
        error.contains("permission", ignoreCase = true) ||
                error.contains("authorization", ignoreCase = true) ->
            "Your script doesn't have Gmail access yet. Run authorizeGmail in the script editor, then redeploy it."
        error.startsWith("Too many emails") ->
            "Too many emails to read at once. For Lazy Sync, choose a more recent start date."
        else -> error
    }
}
