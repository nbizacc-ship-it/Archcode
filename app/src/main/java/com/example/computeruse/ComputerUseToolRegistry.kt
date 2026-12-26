package com.example.computeruse

import org.json.JSONArray
import org.json.JSONObject

enum class ToolRiskLevel {
    SAFE_READ,
    UI_ACTION,
    CONSEQUENTIAL
}

enum class ToolPermissionReq {
    NONE,
    ACCESSIBILITY,
    MEDIA_PROJECTION,
    STORAGE_SAF,
    NOTIFICATIONS
}

data class ToolParamSpec(
    val name: String,
    val type: String, // string | integer | number | boolean
    val description: String,
    val required: Boolean = false
)

data class RegisteredToolSpec(
    val canonicalName: String,
    val wireName: String,
    val category: String,
    val description: String,
    val params: List<ToolParamSpec> = emptyList(),
    val riskLevel: ToolRiskLevel = ToolRiskLevel.SAFE_READ,
    val permissionReq: ToolPermissionReq = ToolPermissionReq.NONE,
    val timeoutMs: Long = 15_000L,
    val aliases: List<String> = emptyList()
) {
    val requiresConfirmation: Boolean
        get() = riskLevel == ToolRiskLevel.CONSEQUENTIAL

    fun toOpenAiToolJson(): JSONObject {
        val props = JSONObject()
        val reqArr = JSONArray()
        params.forEach { p ->
            props.put(
                p.name,
                JSONObject().apply {
                    put("type", p.type)
                    put("description", p.description)
                }
            )
            if (p.required) reqArr.put(p.name)
        }
        val parametersObj = JSONObject().apply {
            put("type", "object")
            put("properties", props)
            if (reqArr.length() > 0) put("required", reqArr)
        }
        return JSONObject().apply {
            put("type", "function")
            put("function", JSONObject().apply {
                put("name", wireName)
                put("description", "[$canonicalName] $description")
                put("parameters", parametersObj)
            })
        }
    }

    fun toAnthropicToolJson(): JSONObject {
        val props = JSONObject()
        val reqArr = JSONArray()
        params.forEach { p ->
            props.put(
                p.name,
                JSONObject().apply {
                    put("type", p.type)
                    put("description", p.description)
                }
            )
            if (p.required) reqArr.put(p.name)
        }
        val schema = JSONObject().apply {
            put("type", "object")
            put("properties", props)
            if (reqArr.length() > 0) put("required", reqArr)
        }
        return JSONObject().apply {
            put("name", wireName)
            put("description", "[$canonicalName] $description")
            put("input_schema", schema)
        }
    }
}

object ComputerUseToolRegistry {

    val allTools: List<RegisteredToolSpec> = listOf(
        // --- Device Control (8 tools) ---
        RegisteredToolSpec(
            canonicalName = "device.get_info",
            wireName = "device_get_info",
            category = "Device",
            description = "Reads live Android device telemetry: battery %, charging state, network type, RAM/storage free MB, screen resolution, Accessibility & Screen Capture state.",
            aliases = listOf("device_status")
        ),
        RegisteredToolSpec(
            canonicalName = "device.list_apps",
            wireName = "device_list_apps",
            category = "Device",
            description = "Lists launchable installed Android apps and package names.",
            params = listOf(
                ToolParamSpec("filter", "string", "Optional substring filter on app name or package"),
                ToolParamSpec("include_system", "boolean", "Include preinstalled system apps (default true)")
            )
        ),
        RegisteredToolSpec(
            canonicalName = "device.launch_app",
            wireName = "device_launch_app",
            category = "Device",
            description = "Launches an installed Android app by package name or app display label (e.g. 'Chrome', 'Calculator', 'Settings').",
            params = listOf(
                ToolParamSpec("app", "string", "App label or package_name to launch", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION
        ),
        RegisteredToolSpec(
            canonicalName = "device.get_screen",
            wireName = "device_get_screen",
            category = "Device",
            description = "Captures a compact numbered [1]..[N] UI tree and falls back to a native Android 11+ screenshot (or MediaProjection) when visual inspection is needed.",
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "device.capture_screen",
            wireName = "device_capture_screen",
            category = "Device",
            description = "Captures a fresh PNG screenshot via MediaProjection or zero-popup Android 11+ Accessibility takeScreenshot() and computes diff percentage.",
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "device.press_back",
            wireName = "device_press_back",
            category = "Device",
            description = "Performs Android global Back navigation.",
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "device.press_home",
            wireName = "device_press_home",
            category = "Device",
            description = "Navigates to the Android Home screen.",
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "device.wait",
            wireName = "device_wait",
            category = "Device",
            description = "Waits briefly for an app screen, animation, or page load to settle.",
            params = listOf(
                ToolParamSpec("ms", "integer", "Duration in milliseconds (100 to 15000, default 1000)")
            )
        ),

        // --- UI Automation via Accessibility (7 tools) ---
        RegisteredToolSpec(
            canonicalName = "ui.get_hierarchy",
            wireName = "ui_get_hierarchy",
            category = "UI Control",
            description = "Reads the foreground screen as a low-token compact numbered map ([1] btn \"Send\" [C] @980,2180) so you can tap/type by element_id.",
            params = listOf(
                ToolParamSpec("max_depth", "integer", "Max tree traversal depth (default 10)"),
                ToolParamSpec("include_invisible", "boolean", "Include non-visible nodes (default false)")
            ),
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.find_element",
            wireName = "ui_find_element",
            category = "UI Control",
            description = "Searches the foreground screen UI hierarchy for elements matching text, content_desc, or view_id.",
            params = listOf(
                ToolParamSpec("query", "string", "Substring to match", required = true),
                ToolParamSpec("by", "string", "Match field: any, text, content_desc, view_id, class")
            ),
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.tap",
            wireName = "ui_tap",
            category = "UI Control",
            description = "Taps an on-screen element by numbered element_id (preferred, from ui.get_hierarchy), text, view_id, or real screen (x, y) coordinates.",
            params = listOf(
                ToolParamSpec("element_id", "integer", "Numeric [N] ID from ui.get_hierarchy compact_tree"),
                ToolParamSpec("text", "string", "Button/label text to tap"),
                ToolParamSpec("view_id", "string", "Android resource view_id to tap"),
                ToolParamSpec("x", "number", "Real screen X coordinate in px"),
                ToolParamSpec("y", "number", "Real screen Y coordinate in px")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.long_press",
            wireName = "ui_long_press",
            category = "UI Control",
            description = "Long-presses a UI element by element_id, text, view_id, or (x, y) coordinates.",
            params = listOf(
                ToolParamSpec("element_id", "integer", "Numeric [N] ID from ui.get_hierarchy compact_tree"),
                ToolParamSpec("text", "string", "Element text"),
                ToolParamSpec("view_id", "string", "Element view_id"),
                ToolParamSpec("x", "number", "Screen X coordinate in px"),
                ToolParamSpec("y", "number", "Screen Y coordinate in px"),
                ToolParamSpec("duration_ms", "integer", "Hold duration in ms (default 650)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.type_text",
            wireName = "ui_type_text",
            category = "UI Control",
            description = "Types text into a focused or matching editable text field on screen with optional human-paced chunking.",
            params = listOf(
                ToolParamSpec("text", "string", "Text to type", required = true),
                ToolParamSpec("element_id", "integer", "Optional numeric [N] ID of the input field"),
                ToolParamSpec("target_hint", "string", "Optional hint/label of the input field"),
                ToolParamSpec("view_id", "string", "Optional view_id of the input field"),
                ToolParamSpec("clear_first", "boolean", "Replace existing text (default true)"),
                ToolParamSpec("submit", "boolean", "Trigger IME submit/Enter after typing (default false)"),
                ToolParamSpec("human_like", "boolean", "Type in chunks with tiny pauses instead of instant atomic entry (default false)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.scroll",
            wireName = "ui_scroll",
            category = "UI Control",
            description = "Scrolls the foreground screen in a direction: down, up, left, or right.",
            params = listOf(
                ToolParamSpec("direction", "string", "Direction: down, up, left, right", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.swipe",
            wireName = "ui_swipe",
            category = "UI Control",
            description = "Performs a smooth human-like swipe gesture from (start_x, start_y) to (end_x, end_y).",
            params = listOf(
                ToolParamSpec("start_x", "number", "Start X px", required = true),
                ToolParamSpec("start_y", "number", "Start Y px", required = true),
                ToolParamSpec("end_x", "number", "End X px", required = true),
                ToolParamSpec("end_y", "number", "End Y px", required = true),
                ToolParamSpec("duration_ms", "integer", "Swipe duration ms (default 110)"),
                ToolParamSpec("curved", "boolean", "Use curved Bezier path (default false)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.double_tap",
            wireName = "ui_double_tap",
            category = "UI Control",
            description = "Double-taps a UI element by element_id, text, view_id, or (x, y) coordinates (like zooming or liking posts).",
            params = listOf(
                ToolParamSpec("element_id", "integer", "Numeric [N] ID from ui.get_hierarchy compact_tree"),
                ToolParamSpec("text", "string", "Element text"),
                ToolParamSpec("view_id", "string", "Element view_id"),
                ToolParamSpec("x", "number", "Screen X coordinate in px"),
                ToolParamSpec("y", "number", "Screen Y coordinate in px"),
                ToolParamSpec("interval_ms", "integer", "Gap between taps in ms (default 40)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.drag",
            wireName = "ui_drag",
            category = "UI Control",
            description = "Press-and-hold drags an item or slider smoothly from (start_x, start_y) to (end_x, end_y).",
            params = listOf(
                ToolParamSpec("start_x", "number", "Start X px", required = true),
                ToolParamSpec("start_y", "number", "Start Y px", required = true),
                ToolParamSpec("end_x", "number", "End X px", required = true),
                ToolParamSpec("end_y", "number", "End Y px", required = true),
                ToolParamSpec("hold_ms", "integer", "Initial hold ms before drag (default 150)"),
                ToolParamSpec("move_ms", "integer", "Drag travel duration ms (default 180)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.pinch",
            wireName = "ui_pinch",
            category = "UI Control",
            description = "Performs a two-finger pinch zoom gesture ('in' or 'out') at optional center coordinates.",
            params = listOf(
                ToolParamSpec("direction", "string", "Zoom direction: 'in' or 'out' (default 'in')", required = true),
                ToolParamSpec("center_x", "number", "Optional center X px"),
                ToolParamSpec("center_y", "number", "Optional center Y px"),
                ToolParamSpec("distance_px", "number", "Spread radius in px (default 220)"),
                ToolParamSpec("duration_ms", "integer", "Pinch duration ms (default 140)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.text_action",
            wireName = "ui_text_action",
            category = "UI Control",
            description = "Performs clipboard/editing actions on the focused text input: copy, paste, cut, select_all, clear, enter.",
            params = listOf(
                ToolParamSpec("action", "string", "Action: copy, paste, cut, select_all, clear, enter", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),

        // --- File System & Localhost Workspace (8 tools + aliases) ---
        RegisteredToolSpec(
            canonicalName = "files.list",
            wireName = "files_list",
            category = "Files",
            description = "Lists files and folders in the localhost workspace or user-granted SAF folders (e.g. saf://downloads/).",
            params = listOf(
                ToolParamSpec("path", "string", "Directory path (empty for workspace root, or saf://<folder>/)")
            ),
            aliases = listOf("list_files")
        ),
        RegisteredToolSpec(
            canonicalName = "files.read",
            wireName = "files_read",
            category = "Files",
            description = "Reads the text contents of a file in the workspace or user-granted SAF folder.",
            params = listOf(
                ToolParamSpec("path", "string", "File path to read", required = true)
            ),
            aliases = listOf("read_file")
        ),
        RegisteredToolSpec(
            canonicalName = "files.write",
            wireName = "files_write",
            category = "Files",
            description = "Creates or overwrites a file in the live localhost workspace (served at http://127.0.0.1:<port>/preview/<path>) or a user-granted SAF folder.",
            params = listOf(
                ToolParamSpec("path", "string", "Target path (e.g. index.html or saf://downloads/note.md)", required = true),
                ToolParamSpec("content", "string", "File content to write", required = true)
            ),
            aliases = listOf("write_file")
        ),
        RegisteredToolSpec(
            canonicalName = "files.create_directory",
            wireName = "files_create_directory",
            category = "Files",
            description = "Creates a directory inside the workspace or a user-granted SAF folder.",
            params = listOf(
                ToolParamSpec("path", "string", "Directory path to create (e.g. Research or saf://downloads/Research)", required = true)
            ),
            permissionReq = ToolPermissionReq.STORAGE_SAF
        ),
        RegisteredToolSpec(
            canonicalName = "files.move",
            wireName = "files_move",
            category = "Files",
            description = "Moves a file between paths within workspace or user-granted SAF folders. Requires user approval.",
            params = listOf(
                ToolParamSpec("source_path", "string", "Source path", required = true),
                ToolParamSpec("dest_path", "string", "Destination path", required = true)
            ),
            riskLevel = ToolRiskLevel.CONSEQUENTIAL,
            permissionReq = ToolPermissionReq.STORAGE_SAF
        ),
        RegisteredToolSpec(
            canonicalName = "files.copy",
            wireName = "files_copy",
            category = "Files",
            description = "Copies a file within workspace or user-granted SAF folders.",
            params = listOf(
                ToolParamSpec("source_path", "string", "Source path", required = true),
                ToolParamSpec("dest_path", "string", "Destination path", required = true)
            ),
            permissionReq = ToolPermissionReq.STORAGE_SAF
        ),
        RegisteredToolSpec(
            canonicalName = "files.rename",
            wireName = "files_rename",
            category = "Files",
            description = "Renames a file or folder in workspace or user-granted SAF folders. Requires user approval.",
            params = listOf(
                ToolParamSpec("path", "string", "Existing file path", required = true),
                ToolParamSpec("new_name", "string", "New filename without slashes", required = true)
            ),
            riskLevel = ToolRiskLevel.CONSEQUENTIAL,
            permissionReq = ToolPermissionReq.STORAGE_SAF
        ),
        RegisteredToolSpec(
            canonicalName = "files.delete",
            wireName = "files_delete",
            category = "Files",
            description = "Deletes a file from workspace or user-granted SAF folders. Requires user approval.",
            params = listOf(
                ToolParamSpec("path", "string", "Path of file to delete", required = true)
            ),
            riskLevel = ToolRiskLevel.CONSEQUENTIAL,
            aliases = listOf("delete_file")
        ),

        // --- Browser, Web & GitHub ---
        RegisteredToolSpec(
            canonicalName = "browser.open_url",
            wireName = "browser_open_url",
            category = "Browser & Web",
            description = "Opens an http/https URL, geo:, mailto:, or tel: URI in the user's phone browser/app.",
            params = listOf(
                ToolParamSpec("url", "string", "Target URL to open", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            aliases = listOf("open_url")
        ),
        RegisteredToolSpec(
            canonicalName = "browser.get_page_content",
            wireName = "browser_get_page_content",
            category = "Browser & Web",
            description = "Fetches and extracts readable text, title, and links from any public http/https URL or local /preview/ URL.",
            params = listOf(
                ToolParamSpec("url", "string", "HTTP or HTTPS URL to fetch", required = true)
            ),
            aliases = listOf("fetch_url")
        ),
        RegisteredToolSpec(
            canonicalName = "web.search",
            wireName = "web_search",
            category = "Browser & Web",
            description = "Searches the live web (DuckDuckGo, Wikipedia, GitHub) for documentation and up-to-date answers.",
            params = listOf(
                ToolParamSpec("query", "string", "Search query", required = true)
            ),
            aliases = listOf("web_search")
        ),
        RegisteredToolSpec(
            canonicalName = "github.repo",
            wireName = "github_repo",
            category = "Browser & Web",
            description = "Inspects a public GitHub repository tree or reads a source file.",
            params = listOf(
                ToolParamSpec("repo", "string", "owner/repo slug", required = true),
                ToolParamSpec("path", "string", "Optional file or folder path"),
                ToolParamSpec("branch", "string", "Optional branch name (default main)")
            ),
            aliases = listOf("github_repo")
        ),

        // --- Controlled Execution Environment (3 tools) ---
        RegisteredToolSpec(
            canonicalName = "terminal.execute",
            wireName = "terminal_execute",
            category = "Terminal",
            description = "Executes a confined shell command inside agent_workspace with safety policy & user approval.",
            params = listOf(
                ToolParamSpec("command", "string", "Shell command to run inside workspace", required = true),
                ToolParamSpec("timeout_sec", "integer", "Timeout in seconds (default 20, max 90)")
            ),
            riskLevel = ToolRiskLevel.CONSEQUENTIAL,
            timeoutMs = 95_000L
        ),
        RegisteredToolSpec(
            canonicalName = "terminal.get_process",
            wireName = "terminal_get_process",
            category = "Terminal",
            description = "Checks available shell binaries/Termux status and inspects active or completed terminal processes.",
            params = listOf(
                ToolParamSpec("process_id", "string", "Optional process_id to inspect; omit to list all & probe environment")
            )
        ),
        RegisteredToolSpec(
            canonicalName = "terminal.stop_process",
            wireName = "terminal_stop_process",
            category = "Terminal",
            description = "Terminates a running terminal process by process_id (or 'all').",
            params = listOf(
                ToolParamSpec("process_id", "string", "Process ID or 'all'", required = true)
            )
        ),

        // --- Phone Utilities (3 existing helpers) ---
        RegisteredToolSpec(
            canonicalName = "device.clipboard_read",
            wireName = "clipboard_read",
            category = "Device",
            description = "Reads plain text currently stored on the Android clipboard.",
            aliases = listOf("clipboard_read")
        ),
        RegisteredToolSpec(
            canonicalName = "device.clipboard_write",
            wireName = "clipboard_write",
            category = "Device",
            description = "Copies plain text to the Android clipboard.",
            params = listOf(
                ToolParamSpec("text", "string", "Text to copy", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            aliases = listOf("clipboard_write")
        ),
        RegisteredToolSpec(
            canonicalName = "device.notify",
            wireName = "app_notify",
            category = "Device",
            description = "Posts a local Android notification for completed tasks or alerts.",
            params = listOf(
                ToolParamSpec("title", "string", "Notification title", required = true),
                ToolParamSpec("message", "string", "Notification body", required = true)
            ),
            permissionReq = ToolPermissionReq.NOTIFICATIONS,
            aliases = listOf("app_notify")
        ),

        // --- Extended Phone-Node, Screen-Off & Human Navigation Tools (9 tools) ---
        RegisteredToolSpec(
            canonicalName = "device.global_action",
            wireName = "device_global_action",
            category = "Device",
            description = "Triggers Android system navigation: back, home, recents, notifications, quick_settings, split_screen, or lock_screen.",
            params = listOf(
                ToolParamSpec("action", "string", "System action: back, home, recents, notifications, quick_settings, split_screen, lock_screen", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "device.get_screen_state",
            wireName = "device_get_screen_state",
            category = "Device",
            description = "Reports screen on/off, keyguard locked/secure status, power-save mode, WakeLock status, and whether UI vs headless automation is available."
        ),
        RegisteredToolSpec(
            canonicalName = "device.keep_awake",
            wireName = "device_keep_awake",
            category = "Device",
            description = "Acquires a bounded PARTIAL_WAKE_LOCK (15–900s) so headless tasks (web, files, MCP, shell, alerts) continue smoothly even when the screen turns off.",
            params = listOf(
                ToolParamSpec("duration_sec", "integer", "Seconds to keep CPU awake (15 to 900, default 180)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION
        ),
        RegisteredToolSpec(
            canonicalName = "device.release_awake",
            wireName = "device_release_awake",
            category = "Device",
            description = "Releases the active ArchCode PARTIAL_WAKE_LOCK to save battery."
        ),
        RegisteredToolSpec(
            canonicalName = "device.get_audio_state",
            wireName = "device_get_audio_state",
            category = "Device",
            description = "Reads current ringer mode, music playback state, and media/ring/alarm/notification volume percentages."
        ),
        RegisteredToolSpec(
            canonicalName = "device.set_volume",
            wireName = "device_set_volume",
            category = "Device",
            description = "Sets volume percentage (0–100) for stream: media, ring, alarm, or notification.",
            params = listOf(
                ToolParamSpec("stream", "string", "Audio stream: media, ring, alarm, notification", required = true),
                ToolParamSpec("percent", "integer", "Target volume percentage 0–100", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION
        ),
        RegisteredToolSpec(
            canonicalName = "device.media_control",
            wireName = "device_media_control",
            category = "Device",
            description = "Controls active media playback via hardware media keys: play_pause, play, pause, next, previous, stop.",
            params = listOf(
                ToolParamSpec("action", "string", "Playback action: play_pause, play, pause, next, previous, stop", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION
        ),
        RegisteredToolSpec(
            canonicalName = "device.create_alarm_or_timer",
            wireName = "device_create_alarm_or_timer",
            category = "Device",
            description = "Opens Android Clock prefilled with an alarm (hour/minute) or countdown timer (duration_sec) and label.",
            params = listOf(
                ToolParamSpec("mode", "string", "'alarm' or 'timer'", required = true),
                ToolParamSpec("hour", "integer", "Alarm hour 0–23"),
                ToolParamSpec("minute", "integer", "Alarm minute 0–59"),
                ToolParamSpec("duration_sec", "integer", "Timer duration in seconds"),
                ToolParamSpec("label", "string", "Optional alarm/timer label")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION
        ),
        RegisteredToolSpec(
            canonicalName = "device.compose_draft",
            wireName = "device_compose_draft",
            category = "Device",
            description = "Opens an email, SMS, or Android share-sheet draft composer for user review (never sends automatically). Requires user confirmation.",
            params = listOf(
                ToolParamSpec("channel", "string", "Channel: email, sms, or share", required = true),
                ToolParamSpec("recipient", "string", "Optional email address or phone number"),
                ToolParamSpec("subject", "string", "Optional email/share subject"),
                ToolParamSpec("body", "string", "Draft message body", required = true)
            ),
            riskLevel = ToolRiskLevel.CONSEQUENTIAL
        ),

        // --- Live Gboard / IME Keyboard & Send Verification (4 tools) ---
        RegisteredToolSpec(
            canonicalName = "ui.get_keyboard",
            wireName = "ui_get_keyboard",
            category = "UI Control",
            description = "Inspects the live pop-up Gboard/IME keyboard window: visibility, package, bounds, exposed keys, bottom-right Send/action key, and active app Send buttons.",
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.type_gboard",
            wireName = "ui_type_gboard",
            category = "UI Control",
            description = "Focuses an app's input field, waits for the pop-up Gboard keyboard to open, types text in real time by physically tapping Gboard keys (with Shift/?123 layer switching), verifies the landed text, and checks or taps Send.",
            params = listOf(
                ToolParamSpec("text", "string", "Message or search text to type via Gboard", required = true),
                ToolParamSpec("target_hint", "string", "Optional hint/label of the input field to focus"),
                ToolParamSpec("view_id", "string", "Optional view_id of the input field"),
                ToolParamSpec("clear_first", "boolean", "Clear existing text before typing (default true)"),
                ToolParamSpec("auto_send", "boolean", "After typing, check and tap the enabled Send button or Gboard action key (default false)"),
                ToolParamSpec("human_like", "boolean", "Use physical Gboard key taps with pacing instead of instant entry (default false)")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY,
            timeoutMs = 30_000L
        ),
        RegisteredToolSpec(
            canonicalName = "ui.tap_key",
            wireName = "ui_tap_key",
            category = "UI Control",
            description = "Physically taps a single key on the visible pop-up Gboard/IME keyboard (e.g. 'send', 'enter', 'search', 'go', 'done', 'space', 'backspace', 'shift', 'symbols', 'a').",
            params = listOf(
                ToolParamSpec("key", "string", "Key label or name to tap on Gboard", required = true)
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "ui.check_send",
            wireName = "ui_check_send",
            category = "UI Control",
            description = "Checks whether an enabled Send/Submit/Post button exists in the active app or on Gboard's bottom-right action key. Set tap=true to click it and verify whether the input field cleared.",
            params = listOf(
                ToolParamSpec("tap", "boolean", "Set true to tap the detected Send button / action key (default false)"),
                ToolParamSpec("query", "string", "Optional custom button label to prioritize (e.g. 'Post', 'Reply', 'Search')")
            ),
            riskLevel = ToolRiskLevel.UI_ACTION,
            permissionReq = ToolPermissionReq.ACCESSIBILITY
        ),
        RegisteredToolSpec(
            canonicalName = "agent.spawn_subagents",
            wireName = "agent_spawn_subagents",
            category = "Orchestration",
            description = "Spawns up to 3 parallel safe worker sub-agents (roles: researcher, inspector, analyst, verifier) for read-only device/UI checks, web/GitHub research, or file analysis. Returns consolidated summaries so the main agent keeps the big picture.",
            params = listOf(
                ToolParamSpec("workers", "string", "JSON array of 1-3 objects: [{\"role\":\"researcher|inspector|analyst|verifier\",\"goal\":\"focused sub-task\",\"tools\":[\"web.search\"]}]", required = true)
            ),
            riskLevel = ToolRiskLevel.SAFE_READ,
            permissionReq = ToolPermissionReq.NONE,
            timeoutMs = 35_000L,
            aliases = listOf("spawn_subagents", "delegate_subagents")
        )
    )

    val canonicalComputerUseNames: Set<String> = setOf(
        "device.get_info", "device.list_apps", "device.launch_app", "device.get_screen",
        "device.capture_screen", "device.press_back", "device.press_home", "device.wait",
        "ui.get_hierarchy", "ui.find_element", "ui.tap", "ui.long_press",
        "ui.type_text", "ui.scroll", "ui.swipe",
        "files.list", "files.read", "files.write", "files.create_directory",
        "files.move", "files.copy", "files.rename",
        "browser.open_url", "browser.get_page_content",
        "terminal.execute", "terminal.get_process", "terminal.stop_process"
    )

    private val lookupMap: Map<String, RegisteredToolSpec> by lazy {
        buildMap {
            allTools.forEach { spec ->
                put(spec.canonicalName.lowercase(), spec)
                put(spec.wireName.lowercase(), spec)
                spec.aliases.forEach { alias -> put(alias.lowercase(), spec) }
            }
        }
    }

    fun findSpec(rawName: String): RegisteredToolSpec? =
        lookupMap[rawName.trim().lowercase()]

    fun resolveCanonicalName(rawName: String): String =
        findSpec(rawName)?.canonicalName ?: rawName.trim()

    fun validateArgs(spec: RegisteredToolSpec, args: JSONObject): String? {
        for (p in spec.params) {
            if (p.required && !args.has(p.name)) {
                return "Missing required parameter '${p.name}' for tool '${spec.canonicalName}'."
            }
            if (p.required && p.type == "string" && args.optString(p.name).isBlank()) {
                return "Parameter '${p.name}' must be non-empty for tool '${spec.canonicalName}'."
            }
        }
        return null
    }

    fun toOpenAiToolsArray(specs: List<RegisteredToolSpec> = allTools): JSONArray {
        val arr = JSONArray()
        specs.forEach { arr.put(it.toOpenAiToolJson()) }
        return arr
    }

    fun toAnthropicToolsArray(specs: List<RegisteredToolSpec> = allTools): JSONArray {
        val arr = JSONArray()
        specs.forEach { arr.put(it.toAnthropicToolJson()) }
        return arr
    }
}
