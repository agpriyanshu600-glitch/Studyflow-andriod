# StudyFlow Android WebView Wrapper (Zero Chrome Dependency)

Runs your live StudyFlow app (`https://cafinalmay27.netlify.app/`) inside **Android System WebView** under its own independent package (`in.ca.studyflow`), so Chrome can remain 100% blocked in Regain.

## Built-In Features
- **Zero Chrome Dependency:** Uses Android System WebView directly (never opens Chrome or Chrome Custom Tabs).
- **100% URL-Locked:** Blocks all external websites so it cannot become a browser loophole.
- **Native Excel (`.xlsx`) Backup:** Intercepts StudyFlow's `.xlsx` export and saves directly to Android's **Downloads** folder.
- **Change Host URL Anytime:** Open **Actions -> Build StudyFlow Android APK -> Run workflow**, enter a new URL (e.g., Cloudflare Pages), and download a fresh APK in ~90 seconds.
