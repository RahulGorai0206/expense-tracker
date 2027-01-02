package com.myapp.expensetracker

import retrofit2.http.Field
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Url

interface GoogleSheetsApi {
    @FormUrlEncoded
    @POST
    suspend fun postAction(
        @Url url: String,
        @Field("action") action: String,
        @Field("id") id: String? = null,
        @Field("amount") amount: Double? = null,
        @Field("sender") sender: String? = null,
        @Field("date") date: Long? = null,
        @Field("body") body: String? = null,
        @Field("category") category: String? = null,
        @Field("tag") tag: String? = null,
        @Field("status") status: String? = null,
        @Field("type") type: String? = null,
        @Field("latitude") latitude: Double? = null,
        @Field("longitude") longitude: Double? = null,
        @Field("api_key") apiKey: String? = null
    ): GoogleSheetResponse

    @FormUrlEncoded
    @POST
    suspend fun getRecords(
        @Url url: String,
        @Field("action") action: String = "read",
        @Field("api_key") apiKey: String? = null
    ): GoogleSheetResponse

    @FormUrlEncoded
    @POST
    suspend fun syncSettings(
        @Url url: String,
        @Field("action") action: String = "settings",
        @Field("mode") mode: String = "read",
        @Field("settings_json") settingsJson: String? = null,
        @Field("api_key") apiKey: String? = null
    ): GoogleSheetResponse

    @FormUrlEncoded
    @POST
    suspend fun gmailLabels(
        @Url url: String,
        @Field("api_key") apiKey: String,
        @Field("action") action: String = "gmail_labels"
    ): GmailResponse

    @FormUrlEncoded
    @POST
    suspend fun gmailFetch(
        @Url url: String,
        @Field("api_key") apiKey: String,
        @Field("label") label: String,
        @Field("since") since: Long,
        @Field("offset") offset: Int,
        @Field("limit") limit: Int,
        @Field("action") action: String = "gmail_fetch"
    ): GmailResponse
}

// Element types are nullable: Gson fills these in without Kotlin's null checks.
data class GmailResponse(
    val success: Boolean = false,
    val error: String? = null,
    val labels: List<String?>? = null,
    /** Missing from script version 2, which only listed "Expense" labels. */
    val all_labels: Boolean? = null,
    val messages: List<GmailMessage?>? = null,
    val has_more: Boolean? = null,
    val script_version: Int? = null
)

data class GmailMessage(
    val id: String? = null,
    val sender: String? = null,
    val subject: String? = null,
    val date: Long? = null,
    val body: String? = null
)

data class GoogleSheetResponse(
    val success: Boolean,
    val action: String? = null,
    val records: List<RemoteTransaction>? = null,
    val settings: CloudSettingsBackup? = null,
    val error: String? = null,
    /** Missing from scripts older than version 4. */
    val script_version: Int? = null
)

data class RemoteTransaction(
    val id: String?,
    val created_at: String?,
    val updated_at: String?,
    val status: String?,
    val amount: Double?,
    val sender: String?,
    val date: Long?,
    val body: String?,
    val category: String?,
    val tag: String?,
    val type: String?,
    val latitude: Double?,
    val longitude: Double?
)
