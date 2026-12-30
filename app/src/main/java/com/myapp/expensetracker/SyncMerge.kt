package com.myapp.expensetracker

/**
 * Resolves which local row (if any) an incoming cloud record corresponds to.
 *
 * Matching is by remoteId first, then by content for rows that were recorded
 * on this device before they were ever uploaded. Each local row can be claimed
 * only once: if two cloud records resolve to the same row, the second is
 * treated as new rather than overwriting the first — two remote records must
 * never collapse into one local row.
 */
internal class LocalTransactionMatcher(local: List<Transaction>) {

    private val byRemoteId: Map<String, Transaction> =
        local.filter { !it.remoteId.isNullOrBlank() }.associateBy { it.remoteId!! }

    private val byContent: Map<String, Transaction> = local.associateBy { it.dedupKey() }

    private val claimed = mutableSetOf<Int>()

    fun match(remoteId: String?, incoming: Transaction): Transaction? {
        val byId = remoteId?.let { byRemoteId[it] }
        if (byId != null && claimed.add(byId.id)) return byId

        val byBody = byContent[incoming.dedupKey()]
        if (byBody != null && claimed.add(byBody.id)) return byBody

        return null
    }
}

/**
 * A cloud record as a local row. The sheet's sign is trusted: every version of
 * the app has uploaded spending as negative and income as positive. Guessing
 * from the wording instead turned manual credits into spending on each sync.
 *
 * The one exception is a row someone typed into the sheet as type "debit" with
 * a plain positive amount.
 */
internal fun RemoteTransaction.toTransaction(): Transaction {
    val remoteAmount = amount ?: 0.0
    val remoteType = type ?: "automated"
    val unsignedDebit = remoteType.equals("debit", ignoreCase = true) && remoteAmount > 0
    val safeBody = body.orEmpty()

    return Transaction(
        remoteId = id,
        sender = sender.orEmpty(),
        amount = if (unsignedDebit) -remoteAmount else remoteAmount,
        date = date ?: System.currentTimeMillis(),
        body = safeBody,
        bodyHash = safeBody.hashCode(),
        category = category ?: "Other",
        tag = tag.orEmpty(),
        status = status ?: "Cleared",
        type = remoteType,
        latitude = latitude,
        longitude = longitude,
        syncStatus = "synced"
    )
}
