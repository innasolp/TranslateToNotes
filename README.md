# To Yonote (TranslateToNotes)

An Android app for quickly saving selected words and phrases to a **Yonote** table along with translation options and phonetic transcription.

It supports three ways to trigger the save dialog:

* **Floating `+ Yonote` button / accessibility shortcut button** (via `AccessibilityService`) — the primary option for apps like **Stepik**, where third-party context menu items are hidden.
* **Context menu item `To Yonote`** (`ACTION_PROCESS_TEXT`) — works in browsers (such as Chrome) and standard text apps.
* **Share menu → `To Yonote`** (`ACTION_SEND`) — a fallback option that is usually available across all apps.

When the **Add to Yonote** dialog opens, the app fetches translation options (via the unofficial `translate.googleapis.com` endpoint) and phonetic transcription (via the Free Dictionary API), then sends the new row to Yonote via `/api/v2/database/transaction`.

---

## 1. Building and Installing the APK

### Getting the APK via GitHub Actions

1. Open the repository on GitHub and go to the **Actions** tab.
2. Select **Build Android APK** → **Run workflow**.
3. Once the build finishes, download the `.apk` from **Artifacts** and extract it (if downloaded as a `.zip` archive) to your phone's **Downloads** folder.

### Installing on Android

1. Open the downloaded `.apk` from a file manager (if prompted, allow **Install unknown apps** for that file manager).
2. **If Google Play Protect shows a "Harmful app blocked" warning**:
   * Do not bypass the warning or disable Play Protect — keep **Scan apps with Play Protect** enabled.
   * Verify the APK's provenance: build it yourself from this repository's **Actions** workflow (or otherwise confirm it came from a trusted build) and review the source code before installing.
   * If you are confident the APK is safe and believe the warning is a false positive, file a [Play Protect appeal](https://support.google.com/googleplay/android-developer/contact/protectappeals) (see also [Google's Play Protect guidance](https://support.google.com/googleplay/answer/2812853)).
3. After installation completes, tap **Open** to confirm that the settings screen launches properly.

> **Important when updating:** The current GitHub Actions workflow (**Build Android APK**) does not support a persistent signing key (such as `DEBUG_KEYSTORE_BASE64`)—it always signs the APK with an automatically generated, non-persistent debug keystore, so every build has a new key. If you see **"App not installed"**, completely uninstall the older copy first (check work profiles or Second Space as well) and install the fresh APK—you will need to re-import your settings from JSON afterward.

---

## 2. Configuring the Yonote Connection

On first launch, open **To Yonote** and fill in the fields manually **or** tap **Fill from JSON**.

### Quick Import from JSON (Paste or Load from File)

1. Tap **Fill from JSON**.
2. In the **Paste settings JSON** dialog:
   * **Paste manually** into the text field, **or**
   * Tap **From file** to open the system file picker and select a `.json` file (UTF-8 encoded; any leading BOM is stripped automatically). The file's contents will load straight into the text field so you can review or edit them.
3. Tap **Fill** to populate the settings form.
4. Review the populated fields and make sure to tap **Save settings**.

> Loading a file uses Android's system file picker (`ACTION_OPEN_DOCUMENT` with a fallback to `ACTION_GET_CONTENT`), so no extra storage permissions are required.

#### Sample JSON for Import

```json
{
  "apiUrl": "https://<your-domain>.yonote.ru/api/v2/database/transaction",
  "token": "<your_bearer_token>",
  "databaseId": "00000000-0000-0000-0000-000000000000",
  "collectionId": "00000000-0000-0000-0000-000000000000",
  "tableOrder": 1,
  "colWordId": "00000000-0000-0000-0000-000000000000",
  "colTranslationId": "00000000-0000-0000-0000-000000000000",
  "colTranscriptionId": "00000000-0000-0000-0000-000000000000",
  "sl": "auto",
  "tl": "ru"
}
```

### Field Descriptions

| JSON Key | App Field | Required | Description |
| :--- | :--- | :---: | :--- |
| `apiUrl` | `API URL` | Yes | Full URL of the Yonote transaction API (typically `https://<subdomain>.yonote.ru/api/v2/database/transaction`). |
| `token` | `API Token` | Yes | Bearer access token (without the `Bearer ` prefix). Toggle visibility with **Show token**. |
| `databaseId` | `Database ID (common)` | Yes | UUID of the target table/database in Yonote. |
| `collectionId` | `Collection ID` | Yes | UUID of the collection containing the table. |
| `tableOrder` | `Next tableOrder` | No | Integer sort order for the next row added (auto-increments by 1 after each successful save). |
| `colWordId` | `Column ID: Word` | Yes | UUID of the column for the source word or phrase **or** the literal `title` to write the word into the row title. |
| `colTranslationId` | `Column ID: Translation` | Yes | UUID of the column for the translation. |
| `colTranscriptionId` | `Column ID: Transcription` | Yes | UUID of the column for the phonetic transcription. |
| `sl` | `Source language (sl)` | No | Source language code (defaults to `auto`; e.g., `en`). |
| `tl` | `Target language (tl)` | No | Target translation language code (defaults to `ru`). |

> You can pass a partial JSON object—omitted keys will leave existing or default values unchanged. You can find `databaseId`, `collectionId`, and the column UUIDs by inspecting a row-save request to `/api/v2/database/transaction` in your browser's developer tools or via the Yonote API.

**Example: writing the word into the row title.** If you set `colWordId` to the literal `title` (case-insensitive), the source word is written into the row title (`title`) instead of a separate column. `colTranslationId` and `colTranscriptionId` still take column UUIDs:

```json
{
  "colWordId": "title",
  "colTranslationId": "00000000-0000-0000-0000-000000000000",
  "colTranscriptionId": "00000000-0000-0000-0000-000000000000"
}
```

---

## 3. Enabling the Floating Button Over Stepik (Accessibility)

In some native apps (including **Stepik**), the third-party `To Yonote` context menu item does not appear on modern Android versions. An accessibility service is used to handle those apps instead.

1. In **To Yonote**, tap **Enable the button over Stepik** to jump directly to the system **Accessibility** settings (especially helpful on skins like HyperOS/POCO, where the menu may be moved out of Additional Settings).
2. Open **Downloaded apps → `To Yonote (selection button)`**.
3. **If the toggle is blocked by a "Restricted settings" prompt** (common on Android 13+ for sideloaded APKs):
   * go to **Settings → Apps → Manage apps / All apps → To Yonote → `⋮` → Allow restricted settings**, and verify your screen lock;
   * return to the accessibility service and enable it. *(If that option does not appear in the `⋮` menu, the restriction is likely not active.)*
4. Enable the main **To Yonote** service toggle (and optionally the **Accessibility shortcut** toggle if you want a persistent floating shortcut button on the side of the screen).
5. **Optional battery optimization step:** On the **To Yonote** app info page, open **Battery / Activity control** and select **Unrestricted** / **No restrictions** so the OS is less likely to kill the service in the background. A separate "Display over other apps" permission is usually not required for `TYPE_ACCESSIBILITY_OVERLAY`.

After enabling or restarting the service, a toast reading **`To Yonote: service connected`** usually appears at the bottom of the screen.

---

## 4. Usage

1. **Via the accessibility service (Stepik and other apps):**
   * Select a word or short phrase (up to 120 characters).
   * Tap the **`+ Yonote`** button that appears in the top-right corner (it auto-hides after \~8 seconds), **or** tap the floating accessibility shortcut button on the side of the screen.
   * If the active app does not expose selected text directly (which often happens in Chrome and Stepik WebView blocks), the service attempts to tap **Copy** automatically and passes the text to the save dialog via the clipboard.
2. **Via the context menu (Chrome, Notes, etc.):**
   * Select text → tap **`To Yonote`** (check the **`⋮`** overflow menu if needed).
3. **Via the Share menu:**
   * Select text → **Share → `To Yonote`**.

In the **Add to Yonote** dialog:

* edit the `Word`, `Translation`, and `Transcription` fields if needed;
* check the desired options under **Translation variants** — selected items are joined with commas;
* tap **Save**.

---

## 5. Troubleshooting

| Issue | Likely Cause and Fix |
| :--- | :--- |
| **"App not installed"** | Signing key mismatch with an older APK. Uninstall the previous **To Yonote** (check all profiles) and install again. If needed, run `adb install -r path/to/app.apk` for the exact error code. |
| **No `To Yonote` option in the Stepik context menu** | Package visibility filtering or a custom in-app menu. Use the **`To Yonote (selection button)`** accessibility service or **Share → `To Yonote`** (the menu item typically appears in Chrome). |
| **Chrome/Stepik shows "Selected text not found"** | An older build of the service is installed without auto-clicking **Copy** and reading the clipboard. Install the latest APK and toggle the accessibility service off and back on. |
| **"Clipboard is empty"** | The service could not automatically tap **Copy** in time. Tap **Copy** manually, then tap the floating shortcut button. |
| **Notifications settings screen is completely grayed out** | On Android 13+, the toggle stays disabled when `POST_NOTIFICATIONS` is not declared in `AndroidManifest.xml`. This does not affect the button or save dialog. |
| **Missing background pop-up permissions on POCO/HyperOS** | Some C-series builds omit those toggles or move them under **Other permissions** on the app info page; they are generally not needed for accessibility overlays. |
| **"Invalid JSON" on import** | Check the JSON syntax: use double quotes, remove any `//` comments, and make sure there is no trailing comma after the last field. |
| **"Unable to open file picker" / "Error reading file"** | Make sure a file manager app is installed, then try picking a local `.json` file from **Downloads** (cloud-only files may need to be downloaded first). |
| **HTTP `401` / `403` / `404` when saving** | Double-check `token` (without `Bearer `), `apiUrl`, `databaseId`, `collectionId`, and the column UUIDs. |

---

## Security Notes

* Do not commit a filled-in JSON file containing your real `token`, workspace domain, or table UUIDs to a public repository.
* When installing builds from other sources, review the source code first and keep Play Protect enabled; if your own APK is flagged incorrectly, file a [Play Protect appeal](https://support.google.com/googleplay/android-developer/contact/protectappeals) instead of disabling scanning.