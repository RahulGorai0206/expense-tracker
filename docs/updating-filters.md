# Updating the Email Detection Rules

The rules that decide **whether a bank email is a transaction**, **how much it was for**, and **which
category it belongs to** live in a single file:

```
rules/extraction-rules.json
```

That file is fetched by the app at runtime from this public repo, so **filter changes ship by
pushing to `main` — no APK release required**. Users pick them up from
**Settings → Detection Rules → refresh**.

---

## Contents

- [How it reaches users](#how-it-reaches-users)
- [File format](#file-format)
- [Common tasks](#common-tasks)
- [Word-boundary matching (read this first)](#word-boundary-matching-read-this-first)
- [Validation — what gets rejected](#validation--what-gets-rejected)
- [Testing your change](#testing-your-change)
- [Releasing](#releasing)
- [Troubleshooting](#troubleshooting)

---

## How it reaches users

```
rules/extraction-rules.json  (this repo, main branch)
            │
            │  raw.githubusercontent.com
            ▼
   Settings → Detection Rules → refresh
            │
            │  parsed + validated
            ▼
   filesDir/remote_resources/extraction-rules.json
            │
            ▼
   EmailTransactionParser  (next check uses it — no restart needed)
```

A copy is also bundled in the APK as `assets/extraction-rules.json`. The app resolves in this
order:

1. Downloaded copy, if one exists, still parses, and isn't older than the bundled one
2. Bundled copy that shipped with the build

So a bad download can never leave a user worse off than the version they installed. If a previously
downloaded file later fails to parse, it is **deleted automatically** and the bundled baseline is
restored on next launch.

> The bundled copy is generated at build time from `rules/extraction-rules.json` by the
> `bundleRemoteResources` Gradle task. There is exactly one copy in version control — never edit
> anything under `assets/` directly.

---

## File format

```jsonc
{
  "schemaVersion": 2,      // format version — bump only when the app learns new fields
  "version": 6,            // rules version — MUST increase on every change
  "releasedAt": "2026-12-30",
  "notes": "What changed and why.",
  "creditCardBillPhrases": ["total amount due", "minimum amount due"],
  "categories": { "Dining": ["Swiggy", "Zomato", "Cafe"] },
  "email": { "debitPhrases": ["debited", "spent"], "creditPhrases": ["credited"] /* ... */ }
}
```

| Field | Purpose |
|---|---|
| `version` | **Must increase.** The app refuses anything lower than what's installed, and treats equal as "already current". |
| `releasedAt` | Shown in Settings so users can see how fresh their rules are. |
| `creditCardBillPhrases` | Marks an email as a card bill, skipped when *Ignore CC Bills* is on. |
| `categories` | Category name → merchant keywords, matched anywhere in the merchant's name. First match wins. |

### The `email` section

| Field | Purpose |
|---|---|
| `footerMarkers` | Everything after the first one is dropped, once an amount has appeared. |
| `ignoredSubjectPhrases` / `ignoredPhrases` | Email is skipped: OTPs, statements, declined and upcoming payments. |
| `debitPhrases` / `creditPhrases` | The one nearest the amount decides the direction. |
| `weakDebitPhrases` | Mean a debit only when nothing from the two lists above is near. |
| `amountPatterns` | Regexes for the amount, with the currency before or after the number. **Group 1 must be the number.** |
| `nonAmountWords`, `nonAmountLookback` | Words that, this many characters before an amount, mark it as a balance or limit. |
| `merchantLabels` | Labels in table-style emails ("Merchant Name: ..."). |
| `merchantPatterns` | Regexes tried in order; group 1 is the merchant. |
| `rejectedMerchantWords` | A match containing one of these isn't a merchant. |
| `referencePatterns` | Group 1 is the bank's reference, used to spot two emails about one payment. |

Matching is case-insensitive throughout — write keywords in whatever case reads best.

---

## Common tasks

### Stop an email being tracked

Find a phrase that is distinctive to the unwanted email and **absent from real transactions**, then
add it to `ignoredPhrases`, or to `ignoredSubjectPhrases` if it's in the subject. Prefer two or three
words. Single common words will silently swallow real transactions.

### Start tracking an email that's being missed

Look in Settings → Email Tracking → **Emails we couldn't read** for the reason. "Couldn't tell if
money went in or out" means its wording is missing from `debitPhrases` or `creditPhrases`; "No rupee
amount found" means `amountPatterns` doesn't cover how the amount is written. Unread emails are tried
again for a day, so a quick fix picks them up by itself.

### Add a category or merchant

```jsonc
"categories": {
  "Dining": ["Swiggy", "Zomato", "Cafe", "Blue Tokai"]
}
```

First match wins, so put narrower categories above broader ones if a merchant could match two.

### Support a new amount format

Add a regex with the number in **capture group 1**:

```jsonc
"amountPatterns": [
  "(?:Rs\\.?|INR|₹)\\s*(\\d+(?:,\\d+)*(?:\\.\\d{1,2})?)",
  "amount\\s+of\\s+(\\d+(?:,\\d+)*(?:\\.\\d{1,2})?)"
]
```

Remember JSON needs backslashes doubled: `\\d`, not `\d`.

---

## Word-boundary matching (read this first)

Phrases match **whole words**, not parts of words. Plain substring matching once found `sent` inside
"con**sent**" and logged a promotion as a ₹58,000 spend.

- `paid` does *not* match `prepaid`. If you need a prefixed form, add it as its own phrase.
- Trailing punctuation is respected: `not you?` matches "Not you?".
- `categories` are the exception: they match anywhere in the merchant's name.

---

## Validation — what gets rejected

The file is parsed and validated **before** it is saved, so a bad publish is discarded rather than
adopted. A rejected download leaves the user on their previous rules with an error in Settings.

Rejected if:

- it isn't valid JSON
- `schemaVersion` is newer than the app understands
- `version` is missing, or lower than the installed version
- the `email` section is missing, or its `debitPhrases`, `creditPhrases` or `amountPatterns` is empty
- any pattern fails to compile, has no capture group, or exceeds 300 characters
- a pattern list has more than 32 entries
- `nonAmountLookback` is outside 0–200

Blank and `null` entries inside lists are dropped rather than failing the file. Empty category
lists are dropped too.

---

## Testing your change

The unit tests run against **the real `rules/extraction-rules.json`**, so a bad edit fails the
build rather than reaching users:

```bash
./gradlew :app:testDebugUnitTest
```

Add a regression test for anything you fix, using the email's actual wording with account numbers
removed. See `EmailTransactionParserTest`:

```kotlin
@Test
fun `my bank's debit alert`() {
    val tx = parsed("Transaction alert", "Rs.45.00 has been debited from ...")
    assertEquals(-45.0, tx.amount, 0.0)
}
```

`ExtractionRulesParserTest` additionally asserts the shipped file is valid and still contains the
behaviour the extractor depends on.

---

## Releasing

1. Edit `rules/extraction-rules.json`
2. **Increase `version`** and update `releasedAt` and `notes`
3. Run the tests
4. Commit and push to `main`

Users then get it from **Settings → Detection Rules → refresh**. There's a **Revert to Bundled
Filters** action there too, which drops any downloaded update and returns to the rules that shipped
with their build.

> Anyone who can push to `main` changes how every installed app reads bank emails. Validation limits the
> blast radius to *bad* rules rather than arbitrary code — regexes are data, never executable — but
> treat this file as a live control channel and review changes accordingly.

---

## Troubleshooting

**"Filter update failed: …" in Settings**
The file was fetched but rejected. The message names the reason — check it against the validation
list above.

**Nothing happens / 404**
The app reads from `main`. Confirm your change is pushed, and that
`rules/extraction-rules.json` still exists at that path.

**"Already on the latest filters"**
`version` wasn't increased. The app compares versions, not content.

**A change needs an app update**
Anything beyond the data in this file — how matching works, new fields, the parser itself — is app
code. The file can only adjust keywords, phrases, patterns, categories and the lookback window.
