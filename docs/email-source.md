# Reading transactions from email

Some banks no longer send SMS for small payments but still email them. Email mode reads those emails
from a Gmail label instead of reading SMS. Only one source is active at a time.

## Setup

1. **Gmail:** use any label you already have, or create one. Make sure a filter (Settings → Filters)
   applies it to your bank's alert emails. A label used only for those works best, since other mail
   under it is checked too.
2. **Script:** in the app, open Settings → Google Sheets Sync → **Copy Script Code**. Replace all the
   code in your existing Apps Script project and save.
3. **Permission:** in the script editor, choose `authorizeGmail` in the toolbar and press **Run**, then
   approve access.
4. **Redeploy:** Deploy → Manage deployments → Edit (pencil) → Version: **New version** → Deploy. This
   keeps your URL. A *new deployment* would change it.
5. **App:** Settings → Transaction Source → **Email**, then pick the label.

Google's permission screen describes full Gmail access, because that's the only option it offers for
this kind of script. The script itself only reads, and the app only asks for the label you pick.
You can check that in [`scripts/apps-script.gs`](../scripts/apps-script.gs). Anyone who has both your
script URL and API key could read emails under any of your labels, so keep them private.

## Good to know

- Checks run about every 30 minutes, and Android may delay them. **Sync now** checks immediately.
- Only emails that arrive after you switch are read.
- Payments your bank doesn't email about aren't recorded.
- Transactions auto-accept after 30 seconds unless you deny them, the same as SMS.
- Only rupee amounts are read. Others appear under **Emails we couldn't read**.
- If emails are being misread, the rules can be fixed without an app update: see
  [updating-filters.md](updating-filters.md).
