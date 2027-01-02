package com.myapp.expensetracker

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/** Which version of the Apps Script the user's sheet is running. */
object DeployedScript {

    /** First version whose updates save the merchant, notes and date. */
    const val SAVES_ALL_EDITS = 4

    private const val KEY_VERSION = "deployed_script_version"
    private const val KEY_SHEET_HAS_EDITS = "sheet_has_all_edits"

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    /** Call with every successful response; older scripts don't send a version. */
    fun record(context: Context, version: Int?) {
        val known = version ?: 0
        val prefs = prefs(context)
        if (prefs.getInt(KEY_VERSION, -1) != known) prefs.edit { putInt(KEY_VERSION, known) }
    }

    /** False until the script has answered at least once. */
    fun isOutdated(context: Context): Boolean =
        prefs(context).getInt(KEY_VERSION, -1) in 0 until SAVES_ALL_EDITS

    /**
     * False while the sheet may hold merchants, notes or dates from before they
     * were edited in the app, because an older script dropped those changes.
     */
    fun sheetHasAllEdits(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHEET_HAS_EDITS, false)

    fun markSheetHasAllEdits(context: Context) =
        prefs(context).edit { putBoolean(KEY_SHEET_HAS_EDITS, true) }
}
