<p align="center">
  <img src="https://raw.githubusercontent.com/google/material-design-icons/master/png/action/account_balance_wallet/materialiconsoutlined/48dp/2x/outline_account_balance_wallet_black_48dp.png" alt="Expense Tracker" width="96"/>
</p>

<h1 align="center">Expense Tracker</h1>

<p align="center">
  <b>AI-Powered Automatic Expense Tracking for Android</b><br/>
  <i>Reads transactions from your bank emails, with accept/deny notifications, analytics, bill splitting and cloud sync to Google Sheets</i>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Kotlin-2.3.20-7F52FF?logo=kotlin&logoColor=white" alt="Kotlin"/>
  <img src="https://img.shields.io/badge/Jetpack%20Compose-Material%203-4285F4?logo=jetpackcompose&logoColor=white" alt="Compose"/>
  <img src="https://img.shields.io/badge/Room-2.8.4%20(schema%20v14)-orange?logo=android" alt="Room"/>
  <img src="https://img.shields.io/badge/Min%20SDK-31-green?logo=android" alt="Min SDK"/>
  <img src="https://img.shields.io/badge/Target%20SDK-36-blue?logo=android" alt="Target SDK"/>
</p>

---

## Table of Contents

- [Overview](#overview)
- [Key Features](#key-features)
- [Architecture](#architecture)
  - [High-Level Architecture](#high-level-architecture)
  - [Data Flow — Email to Cloud](#data-flow--email-to-cloud)
  - [Notification & User Decision Flow](#notification--user-decision-flow)
  - [Directory Structure](#directory-structure)
- [Screens & Navigation](#screens--navigation)
- [Splitting Expenses](#splitting-expenses)
- [Backup & Restore](#backup--restore)
- [Remote-Updatable Filters](#remote-updatable-filters)
- [Privacy & Security](#privacy--security)
- [Analytics & Budgets](#analytics--budgets)
- [Lazy Sync](#lazy-sync)
- [Adding Payments from Images](#adding-payments-from-images)
- [Cloud Sync — Google Sheets](#cloud-sync--google-sheets)
  - [Sync Architecture](#sync-architecture)
  - [Apps Script Backend](#apps-script-backend)
  - [API Operations](#api-operations)
- [Data Model](#data-model)
- [Getting Started](#getting-started)
  - [Prerequisites](#prerequisites)
  - [Build & Run](#build--run)
  - [Permissions](#permissions)
  - [Setting Up Cloud Sync](#setting-up-cloud-sync)
- [CI/CD & Automated Releases](#cicd--automated-releases)
- [Tech Stack](#tech-stack)

---

## Overview

**Expense Tracker** is a native Android application that **finds transactions in your bank's emails**.
Your own Google Apps Script reads the Gmail label you choose, and the app picks out the amount,
direction, merchant and category on your phone. Each new transaction arrives as a notification to
accept or deny. See [the setup guide](docs/email-source.md).

Transactions are persisted locally in a Room database and optionally synced to **Google Sheets** via
Apps Script for cloud backup, cross-device access, and spreadsheet-based analytics.

The UI is built entirely with **Jetpack Compose** and **Material 3**, featuring a premium financial
dashboard with animated navigation, comprehensive spending analytics, gradient balance cards, and a
dark/light theme system.

---

## Key Features

| Feature                           | Description                                                                                                                                                                                       |
|-----------------------------------|---------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| 📆 **Daily Budget Widget**        | Shows what you can spend today to stay inside the monthly budget, and how much of it is left; refreshes at midnight |
| 📧 **Automatic Email Tracking**   | Reads new bank emails under a Gmail label you choose, about every 30 minutes, through your own Apps Script ([setup](docs/email-source.md)) |
| 📊 **Advanced Analytics**         | Dedicated Analytics dashboard featuring 6-month bar charts, category breakdown donut charts, and dynamic daily average calculations across custom time ranges                                     |
| 📅 **Historical Budgets**         | Persistent monthly budget history stored in Room DB, with an interactive bottom sheet for editing and reactive UI progress indicators                                                             |
| 🧠 **Lazy Sync**                  | Scans older bank emails with the same rules as regular checks. On-device AI (Qwen3 0.6B) can suggest categories; it never decides an amount or direction |
| 📸 **Add from an Image**         | Share a payment screenshot or bill to the app. PP-OCRv5 reads it on the phone and fills in the add form for you to check |
| 🧩 **Glance App Widget**          | Material 3 widget with real-time updates; auto-refreshes whenever app is backgrounded or minimized; supports monthly budget logic                                                                 |
| 🤖 **ML Kit Extraction**          | Google ML Kit finds amounts on the device; the detection rules add any it misses and pick which one is the payment |
| 🛡️ **Robust Deduplication**      | Gmail message ids, bank reference numbers and time windows stop a payment being recorded twice |
| 💳 **Ignore CC Bills**            | Smart filter and settings toggle to automatically skip credit card statement and due-date alerts                                                                                                  |
| 🏷️ **AI Chip Tags**              | Clear visual labeling (MANUAL, EMAIL, or AI; AUTOMATED marks older SMS entries) to identify the source of each transaction                                                                                                       |
| 📍 **Location Tagging**           | Optionally save where you were when adding a transaction yourself |
| 🔔 **30-Second Accept/Deny**      | Rich notification with Accept/Deny actions; auto-accepts on timeout                                                                                                                               |
| ☁️ **Google Sheets Cloud Sync**   | Full CRUD sync via Google Apps Script with API key auth                                                                                                    |
| 🛠️ **AI Model Management**       | Download or delete each on-device model. Downloads resume after an interruption and are verified before use |
| 🌙 **Premium Theme System**       | Follow system theme or manually toggle Premium Dark Mode (deep blacks)                                                                                                                            |
| 🔄 **Intelligent Navigation**     | Refined back-gesture logic: Detail → Previous Page, History/Settings → Home, Home → Exit                                                                                                          |
| 🔄 **Offline-First Architecture** | Local Room DB as source of truth (schema v14); background cloud sync with retry for failed uploads                                                                                                        |
| 📤 **Smart Transaction Sharing**  | Premium receipt format with customization options: Toggle Screenshot, Merchant, Date, Location, and Message                                                                                       |
| 🔁 **Automatic Update Checker**   | Checks GitHub Releases daily at 6 PM IST; detects new tags *and* same-tag re-releases via commit-hash comparison; notifies user and surfaces a one-tap download link in Settings                  |
| 👥 **Split Expenses**             | Shared events with members, even/amount/percentage splits, net balances, settlement suggestions and a shareable summary image                                                                        |
| 💾 **Local Backup & Restore**     | Export transactions + splits, or everything including settings, to a single JSON file; import merges rather than overwrites                                                                        |
| 🎛️ **Remote-Updatable Filters**   | Email detection rules live in a versioned file fetched from this repo — filters improve without an app update ([docs](docs/updating-filters.md))                                                     |
| 🔒 **App Lock**                   | Optional biometric / device-credential gate, with the branded launch screen doubling as the lock screen                                                                                            |
| 🧾 **On-Device Crash Reports**    | Crashes are logged locally and viewable in Settings — nothing is uploaded, in line with the zero-server policy                                                                                     |
| 🏷️ **Tags**                       | Free-form tags on transactions, with tag-based analytics breakdowns                                                                                                                               |
| 🛟 **Durable Approvals**          | Pending transactions are persisted before the notification is shown, so a reboot or force-stop can't lose one                                                                                      |
| 🚀 **Automated Releases**         | GitHub Actions pipeline builds, signs, and publishes split APKs (`arm64-v8a` + `armeabi-v7a`) automatically on tag push; version is derived directly from the tag — no manual code changes needed |

---

## Architecture

### High-Level Architecture

```mermaid
graph TB
    subgraph Android Device
        WORK["EmailSyncWorker<br/>(every ~30 min)"]
        EXT["EmailTransactionParser<br/>(ML Kit + remote-updatable rules)"]
        NOTIF["Notification System<br/>(Accept / Deny / Timeout)"]
        NRCV["NotificationReceiver<br/>(BroadcastReceiver)"]
    end

    subgraph Data Layer
        DB["Room Database<br/>(SQLite v14)"]
        DAO["TransactionDao<br/>(Analytics & Sync)"]
        BUDGET_DAO["MonthlyBudgetDao<br/>(Historical Budgets)"]
        PREFS["SharedPreferences<br/>(Settings & Toggles)"]
    end

    subgraph UI Layer ["UI Layer (Jetpack Compose)"]
        MA["MainActivity"]
        HOME["HomeScreen<br/>(Dashboard)"]
        TXN["TransactionScreen<br/>(History)"]
        ANALYTICS["AnalyticsScreen<br/>(Charts & Graphs)"]
        DETAIL["TransactionDetailScreen"]
        SETTINGS["SettingsScreen"]
        SETUP["SetupScreen<br/>(Onboarding)"]
        MANUAL["ManualTransactionBottomSheet"]
        BUDGET_SHEET["BudgetEditSheet"]
    end

    subgraph Cloud Sync
        LOGGER["GoogleSheetsLogger<br/>(Retrofit)"]
        API["GoogleSheetsApi<br/>(HTTP Interface)"]
        SCRIPT["Google Apps Script<br/>(Web App)"]
        SHEET["Google Sheets<br/>(Spreadsheet)"]
        GMAIL["Gmail label"]
    end

    GMAIL -->|Labelled mail| SCRIPT
    SCRIPT -->|New emails| WORK
    WORK --> EXT
    EXT -->|Transaction| NOTIF
    NOTIF -->|User Action| NRCV
    NRCV --> DB
    NRCV --> LOGGER
    DB --> DAO
    DB --> BUDGET_DAO
    DAO -->|Flow<List>| HOME
    DAO -->|Flow<List>| TXN
    DAO -->|Flow<List>| ANALYTICS
    BUDGET_DAO -->|Flow<Budget>| HOME
    DAO -->|Flow<Transaction>| DETAIL
    LOGGER --> API
    API -->|HTTP POST| SCRIPT
    SCRIPT --> SHEET
    MA --> HOME
    MA --> TXN
    MA --> ANALYTICS
    MA --> SETTINGS
    MA --> SETUP
    HOME --> MANUAL
    HOME --> BUDGET_SHEET
    SETTINGS --> PREFS
```

### Data Flow — Email to Cloud

```mermaid
sequenceDiagram
    participant Worker as EmailSyncWorker
    participant Script as Apps Script
    participant Gmail
    participant Parser as EmailTransactionParser
    participant Room as Room DB
    participant Notif as Notification
    participant Sheet as Google Sheets

    Worker->>Script: gmail_fetch(label, since)
    Script->>Gmail: Read messages under the label
    Script-->>Worker: New emails
    loop Each email not handled before
        Worker->>Parser: Subject and body
        alt Transaction
            Worker->>Room: Queue it and mark the email handled (one DB transaction)
            Worker->>Notif: Accept / Deny (30s, then auto-accept)
        else OTP, statement, offer, declined
            Worker->>Room: Mark as ignored
        else Unclear
            Worker->>Room: List under "Emails we couldn't read"
        end
    end
    Notif->>Room: Accepted or timed out: save transaction
    Room->>Sheet: Background sync via Apps Script
```

### Directory Structure

```
ExpenseTracker/
├── rules/extraction-rules.json          # Remote-updatable email filters (see docs/)
├── scripts/apps-script.gs               # Google Apps Script, fetched at runtime
├── docs/updating-filters.md             # How to change the filters
├── baselineprofile/                     # Startup profile generator + macrobenchmark
├── app/schemas/                         # Exported Room schemas (migration diffs)
├── app/
│   ├── build.gradle.kts                    # App-level Gradle config
│   ├── proguard-rules.pro                  # ProGuard/R8 rules
│   └── src/
│       └── main/
│           ├── AndroidManifest.xml          # Permissions, receivers, activity
│           ├── res/                         # Resources (layouts, drawables, strings, themes)
│           └── java/com/myapp/expensetracker/
│               │
│               ├── ── Core ──
│               ├── ExpenseApplication.kt    # Custom Application class initializing Koin DI
│               ├── MainActivity.kt          # Entry point, lifecycle-aware widget updates, navigation
│               ├── Transaction.kt           # Room @Entity (transactions)
│               ├── MonthlyBudget.kt         # Room @Entity (historical monthly budgets)
│               ├── TransactionDao.kt        # Room @Dao (Duplicate checks, Analytics queries)
│               ├── MonthlyBudgetDao.kt      # Room @Dao (Budget history management)
│               ├── AppDatabase.kt           # Room database singleton (version 14, schemas exported)
               ├── PendingTransaction.kt    # Durable awaiting-approval queue + DAO
               ├── SplitModels.kt           # Split entities, modes, balances, settlements
               ├── SplitDao.kt / SplitRepository.kt / SplitCalculator.kt
               ├── BackupManager.kt         # Local JSON export/import (merge, atomic)
               ├── ExtractionRules.kt       # Remote-updatable filter parsing + validation
               ├── RemoteResource.kt        # Downloaded-copy -> bundled-asset resolution
               ├── AppsScriptProvider.kt    # Serves scripts/apps-script.gs
               ├── CrashReporter.kt         # On-device crash log
               ├── AppLog.kt                # Sensitive logging, debug builds only
│               │
│               ├── ── Email Processing & AI ──
│               ├── EmailSource.kt           # Chosen label, start time and last-check status
│               ├── GmailClient.kt           # Reads mail through the user's Apps Script
│               ├── EmailSync.kt             # Fetch, parse and queue new emails
│               ├── EmailTransactionParser.kt # Amount, direction, merchant, reference
│               ├── MlKitMoneyFinder.kt     # Finds amounts with ML Kit
│               ├── ProcessedEmail.kt        # Emails already handled + DAO
│               ├── BootReceiver.kt          # BroadcastReceiver — Recovers unanswered transactions after a reboot
│               ├── LazySyncManager.kt       # Scans older emails
│               ├── AiModel.kt               # Downloadable models: URLs, sizes, checksums
│               ├── PaymentImageReader.kt    # Shared image → payment details
│               ├── TextRecognizer.kt        # Image → text with PP-OCRv5
│               ├── PaymentTextParser.kt     # Text → amount, payee, date
│               ├── PaymentAssistant.kt      # Small questions for Qwen3 0.6B
│               ├── TransactionText.kt       # Keyword matching and categories
│               ├── TransactionApproval.kt   # Shared approve/deny/timeout pipeline + recovery
               ├── NotificationReceiver.kt  # Handles Accept/Deny/Timeout notification actions
│               │
│               ├── ── Architecture Components ──
│               ├── di/AppModule.kt          # Koin dependency injection module
│               ├── viewmodel/               # ViewModels (HomeViewModel, TransactionViewModel, AnalyticsViewModel)
│               ├── worker/
│               │   ├── SheetsSyncWorker.kt  # Background cloud sync
│               │   ├── WidgetUpdateWorker.kt# Triggers homescreen widget refresh
│               │   ├── EmailSyncWorker.kt   # Regular and on-demand email checks
│               │   ├── LazySyncWorker.kt    # Runs Lazy Sync in the background
│               │   ├── ModelDownloadWorker.kt # Resumable model downloads
│               │   └── UpdateCheckWorker.kt # Daily 6 PM IST GitHub release checker
│               │
│               ├── ── Cloud Sync & Updates ──
│               ├── GoogleSheetsLogger.kt    # Retrofit-based CRUD client for Apps Script
│               ├── GoogleSheetsApi.kt       # Retrofit API interface + response models
               ├── SyncMerge.kt             # Matches cloud records to local rows on restore
│               ├── GitHubApi.kt             # Retrofit interface for GitHub Releases & Git refs API
│               │
│               └── ui/
│                   ├── ── Theme ──
│                   ├── theme/
│                   │   └── Theme.kt         # Material 3 color schemes, typography, theme composable
│                   │
│                   ├── ── Screens ──
│                   ├── screens/
│                   │   ├── HomeScreen.kt             # Financial dashboard + balance card + recent list
│                   │   ├── TransactionScreen.kt      # Full transaction history grouped by date
│                   │   ├── AnalyticsScreen.kt        # Advanced charting, category breakdown, 6-month trends
│                   │   ├── TransactionDetailScreen.kt # Detail view + re-categorize + delete + share + map
│                   │   ├── SettingsScreen.kt          # Budget, cloud sync, CC Bill toggle, data management
│                   │   └── SetupScreen.kt             # 9-step onboarding wizard
│                   │
│                   └── ── Components & Widgets ──
│                       ├── components/
│                       │   ├── TransactionListItem.kt          # Reusable row with AI/Manual/Auto chip tags
│                       │   ├── ManualTransactionBottomSheet.kt # Manual expense entry bottom sheet
│                       │   ├── BudgetEditSheet.kt              # Reactive monthly budget editing
│                       │   └── CategoryUtils.kt                # Category → icon/color mapping
│                       └── ExpenseWidget.kt                    # Material 3 Glance homescreen widget
...
```

---

## Screens & Navigation

```mermaid
graph LR
    subgraph Onboarding
        SETUP["SetupScreen<br/>9-step wizard"]
    end

    subgraph Main Nav ["Main Navigation (Animated)"]
        HOME["🏠 HomeScreen<br/>Dashboard"]
        HISTORY["📋 TransactionScreen<br/>Ledger History"]
        ANALYTICS["📊 AnalyticsScreen<br/>Spending Insights"]
        SETTINGS["⚙️ SettingsScreen<br/>Preferences"]
    end

    subgraph Detail ["Detail Views"]
        DETAIL["TransactionDetailScreen<br/>Full transaction info"]
        MANUAL["ManualTransactionBottomSheet<br/>Add expense"]
        BUDGET["BudgetEditSheet<br/>Update budget"]
        CAT_DIALOG["CategorySelectionDialog"]
    end

    SETUP -->|Budget saved| HOME
    HOME <-->|"Bottom Nav"| HISTORY
    HOME <-->|"Bottom Nav"| ANALYTICS
    HOME <-->|"Bottom Nav"| SETTINGS
    HOME -->|Tap transaction| DETAIL
    HOME -->|FAB +| MANUAL
    HOME -->|Tap Budget| BUDGET
    HISTORY -->|Tap transaction| DETAIL
    DETAIL -->|Re-categorize| CAT_DIALOG
    DETAIL -->|Back| HOME

    style HOME fill:#1A237E,color:#fff
    style HISTORY fill:#0D47A1,color:#fff
    style ANALYTICS fill:#006064,color:#fff
    style SETTINGS fill:#01579B,color:#fff
```

| Screen                      | Description                                                                                                                                                                                                                            |
|-----------------------------|----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------|
| **SetupScreen**             | 9-step onboarding: welcome, privacy, permissions, budget, restore-from-backup, cloud sync                                                                                                                                                                   |
| **HomeScreen**              | Premium gradient balance card, dynamic monthly budget tracker (Room-backed), recent activity feed, FAB for manual logging, cloud sync status indicator                                                                                 |
| **TransactionScreen**       | Full transaction history grouped by date (Today, Yesterday, dated headers) with animated list items                                                                                                                                    |
| **AnalyticsScreen**         | Advanced 6-month spending bar chart, category breakdown donut chart, and summary cards (total spent, daily average) dynamically calculated across "This Month", "3 Months", and "6 Months" filters.                                    |
| **TransactionDetailScreen** | Detailed view with category icon, amount display, date, merchant source, original message, GPS coordinates, Google Maps link, re-categorize, delete, and share actions (with selective content toggles)                               |
| **SettingsScreen**          | AI & Intelligence (model management, lazy sync), Google Sheets cloud sync configuration (with embedded Apps Script code), appearance toggles, data management, **Updates section** (check now button, update status, one-tap download) |

---

## Data Model

### Transaction Entity (Room)

```kotlin
@Entity(tableName = "transactions")
data class Transaction(
    @PrimaryKey(autoGenerate = true) val id: Int = 0,
    val remoteId: String? = null,
    val syncStatus: String = "synced",
    val sender: String,
    val amount: Double,
    val date: Long,
    val body: String,
    val bodyHash: Int = body.hashCode(), // Indexed; used for restart-proof deduplication
    val category: String = "Other",
    val tag: String = "",
    val status: String = "Cleared",
    val type: String = "automated",      // "email" | "manual" | "AI" | "automated" (old SMS)
    val latitude: Double? = null,
    val longitude: Double? = null
)
```

### PendingTransaction Entity (Room)

Holds a detected transaction between the notification appearing and the user accepting, denying or
letting it time out. Persisting it means a reboot, force-stop or dropped alarm can't destroy a
transaction whose email has already been marked as handled — anything abandoned is reconciled on next launch.

```kotlin
@Entity(tableName = "pending_transactions")
data class PendingTransaction(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val notificationId: Int,
    val sender: String,
    val amount: Double,
    val date: Long,
    val body: String,
    val bodyHash: Int,
    val category: String,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val source: String = "automated"     // "email"; "automated" for old SMS rows
)
```

### Split Entities (Room)

`split_events` → `split_members`, `split_expenses` → `split_shares`, plus `split_payments`, all
cascading from the event. See `SplitModels.kt`.

### MonthlyBudget Entity (Room)

```kotlin
@Entity(tableName = "monthly_budgets")
data class MonthlyBudget(
    @PrimaryKey val monthKey: String, // "yyyy-MM" format
    val amount: Double,
    val createdAt: Long = System.currentTimeMillis()
)
```

### Database Operations (DAO)

| Operation              | Method                                   | Return                         |
|------------------------|------------------------------------------|--------------------------------|
| Get all transactions   | `getAllTransactions()`                   | `Flow<List<Transaction>>`      |
| Duplicate Check        | `checkDuplicate(date, amount, bodyHash, windowMs)` | `Int` (both arms time-bounded) |
| Insert/Update          | `insert(transaction)`                    | —                              |
| Update sync status     | `updateSyncStatus(...)`                  | —                              |
| Analytics: Daily Spend | `getDailySpending(start, end)`           | `Flow<List<DailySpending>>`    |
| Analytics: Monthly     | `getMonthlySpending(start, end)`         | `Flow<List<MonthlySpending>>`  |
| Analytics: Category    | `getCategorySpending(start, end)`        | `Flow<List<CategorySpending>>` |
| Budget: Upsert         | `upsert(monthlyBudget)`                  | —                              |
| Budget: Get Effective  | `observeEffectiveBudget(monthKey)`       | `Flow<MonthlyBudget?>`         |

---

## Splitting Expenses

A dedicated **Split** tab manages shared spending. Create an event, add members (optionally from
contacts), then log expenses split **evenly**, **by amount** or **by percentage**.

All arithmetic runs in integer paise and basis points rather than floating point, so shares always
reconcile to the total — the remainder from an uneven division is assigned deterministically instead
of being lost to rounding. `SplitCalculator` derives net per-member balances and a minimal set of
settlement suggestions ("A pays B ₹450"), and any member's position can be shared as a rendered
summary image.

Split data is included in local backups. It is **not** yet synced to Google Sheets.

---

## Backup & Restore

Two exports, both written through the Storage Access Framework so the user chooses the location and
no storage permission is needed:

| Export | Contents |
|---|---|
| **Expense Data** | Transactions + all split data |
| **All App Data** | The above plus budget history and every setting |

Import is offered during onboarding, on a dedicated step before cloud sync. It **merges** rather
than replaces: the whole import runs inside a single Room transaction, existing entries are
matched and skipped, and re-importing the same file is a no-op. Split rows are re-keyed on import
so imported events can't collide with existing ones.

If a restored backup includes cloud credentials, setup completes immediately and hands off to the
home screen.

> The "All App Data" file contains your Google Sheets API key in plain text. The export dialog says
> so — keep that file somewhere private.

---

## Remote-Updatable Filters

The email detection rules — phrases, exclusions, amount regexes, categories — are **not
compiled into the app**. They live in [`rules/extraction-rules.json`](rules/extraction-rules.json)
and are fetched from this repo at runtime, so filters can be corrected without shipping an APK.

The Apps Script for cloud sync is likewise a real file,
[`scripts/apps-script.gs`](scripts/apps-script.gs), reviewable on GitHub rather than embedded in a
Kotlin string.

Both are bundled into the APK as offline fallbacks and resolve **downloaded copy → bundled copy**,
so a failed or rejected download never leaves the app worse than the build it shipped with.
Downloads are validated before being saved: a file that fails to parse, omits a version, empties
the phrase lists or contains an uncompilable regex is rejected outright.

**→ [How to update the filters](docs/updating-filters.md)**

---

## Privacy & Security

- **Local first.** Room is the source of truth; nothing leaves the device unless cloud sync is
  enabled, and then only to *your* spreadsheet.
- **Zero servers.** There is no backend. Crash reports are written to a local file and shown in
  Settings — they are never uploaded.
- **Email access is narrow.** Your own Apps Script reads only the Gmail label you pick, and never
  changes or deletes mail. The app has no SMS or notification access.
- **App lock.** Optional biometric or device-credential gate, re-armed whenever the app is
  backgrounded.
- **No sensitive logging in release.** HTTP bodies, message text and credentials are logged only in
  debug builds.

---

## Analytics & Budgets

The app features an advanced **AnalyticsScreen** powered by SQLite aggregation queries. It
calculates accurate daily averages by determining the correct elapsed days within a selected
timeframe (e.g., stopping at the current day for "This Month" rather than using the full month
length).

The **Monthly Budget** system is backed by a dedicated Room table (`monthly_budgets`), allowing
users to have different budgets for different months. The UI provides smart preset suggestions based
on previous spending behavior, making budgeting interactive and intuitive.

## Lazy Sync

Lazy Sync scans older bank emails, from before email tracking was turned on. Pick a date range in
Settings → AI & Intelligence.

- **Rules first.** The same rules as regular checks read each email. Amounts only ever come from them.
- **Nothing is guessed.** If it isn't clear whether money went in or out, the email is listed under
  Transaction Source → Emails we couldn't read.
- **Optional AI.** If Qwen3 0.6B is downloaded, it suggests a category when the rules don't know the shop.
- **No repeats.** Anything already recorded is skipped, including payments older versions of the app
  recorded from SMS and transactions you deleted.
- Results are added directly, without a notification for each.

## Adding Payments from Images

Share a payment screenshot or a bill to the app from any other app. Everything happens on the phone.

1. **PP-OCRv5** (43 MB, LiteRT) turns the image into text.
2. **Rules** pick the amount, direction, date, UPI reference and payee.
3. **Qwen3 0.6B** (347 MB, LiteRT-LM, optional, 64-bit phones only) fills in what the rules can't. Its
   answers only count if the image contains them.
4. The add form opens, filled in, for you to check and save.

Models are downloaded from Hugging Face, pinned to one revision and verified by checksum. To host them
elsewhere, change the URLs in `AiModel.kt`.

---

## CI/CD & Automated Releases

This project uses **GitHub Actions** (`.github/workflows/release.yml`) to automate the entire build
and release process.

### How it works

A separate workflow warms the Gradle cache on pushes to `main`. GitHub only lets a run restore
caches from its own ref or the default branch, and every tag is a distinct ref — without that
warm-up, tag builds would always start cold.

When a tag is pushed (e.g., `v2.3.0`), the pipeline:

1. Provisions an Ubuntu runner with JDK 17.
2. Decodes your securely stored Base64 keystore from GitHub Secrets.
3. **Extracts the version automatically from the tag** — no manual version bumps in code ever
   needed.
4. Builds and signs split APKs (`arm64-v8a` and `armeabi-v7a`) via Gradle, with R8 minification
   enabled (see `app/proguard-rules.pro` — everything reached by reflection is kept explicitly).
5. Publishes a new **GitHub Release** with both APKs attached and auto-generated release notes.

---

<p align="center">
  <b>Built with ❤️ for effortless financial tracking</b><br/>
  <i>Your spending, captured automatically — one email at a time.</i>
</p>
