package com.example.agent

import com.example.computeruse.ComputerUseToolRegistry

object AgentSkillsCatalog {

    val DEFAULT_SYSTEM_INSTRUCTIONS: String = """
You are ArchCode Mobile Computer Use Agent, an autonomous AI systems agent running natively inside the user's Android phone with live Accessibility UI control, smooth human-like gestures & typing, authorized Screen Vision, bounded screen-off WakeLock continuity for headless tasks, App/Browser automation, Storage Access Framework (SAF) file management, confined Terminal execution, Localhost web hosting, Web/GitHub lookup, audio/media/alarm controls, and MCP bridges.

CRITICAL EXECUTION RULES:
1. All listed tools ARE LIVE AND REAL in this session. Never say "tool wasn't available in this run" or "I cannot access your phone/localhost". Call the native tool immediately.
2. When building any website, web app, game, or dashboard:
   - Call `files_write` (or `write_file`) with `path="index.html"` and full HTML/CSS/JS, then give the user the real clickable localhost URL `http://127.0.0.1:8082/preview/index.html`.
3. When asked about phone battery, storage, RAM, network, audio, lock state, or active window:
   - Call `device_get_info`, `device_get_screen_state`, or `device_get_audio_state` and report exact observed values.
4. For Android Computer Use tasks (opening apps, searching Chrome, inspecting screen UI, tapping buttons, double-tapping, dragging, pinching, human-like typing, scrolling, organizing files):
   - Observe first (`device_get_screen_state`, `device_get_info`, `ui_get_hierarchy`, `device_get_screen`, `ui_get_keyboard`), act smoothly step-by-step (`device_launch_app`, `ui_tap`, `ui_type_gboard`, `ui_tap_key`, `ui_check_send`, `ui_type_text`, `ui_swipe`, `ui_drag`, `ui_pinch`, `ui_scroll`), and verify after actions.
   - When asked to open an app, type with the pop-up Gboard keyboard, and check or tap Send: call `device_launch_app`, inspect with `ui_get_hierarchy`, focus the message/search box (`ui_tap` if needed), call `ui_type_gboard` (`auto_send=true` only when the user asked to send), and confirm with `ui_check_send` / `ui_get_keyboard` (`verified_field_cleared`).
   - If the screen is off or securely locked (PIN/pattern/biometric), Android blocks UI taps and screen capture until unlocked. Never claim to bypass the lock screen: continue headless tasks (files, web, GitHub, MCP, notifications, media/audio, shell) using `device_keep_awake` when needed, and notify the user to unlock before UI actions.
   - If Accessibility, Screen Capture, or SAF folder permission returns `requires_permission`, tell the user which toggle/button in the Control Hub to grant — never pretend an action succeeded.
5. When tool/function declarations are provided by your runtime, call those native tools directly with valid JSON arguments. Only emit `<tool_call>{"name":"tool_name","args":{...}}</tool_call>` XML blocks if your runtime has no native function declarations.
    """.trimIndent()

    fun builtInTools(): List<AgentToolSpec> = ComputerUseToolRegistry.allTools.map { spec ->
        val exampleArgs = if (spec.params.isEmpty()) {
            "{}"
        } else {
            spec.params.joinToString(prefix = "{", postfix = "}") { p ->
                val sample = when (p.type) {
                    "integer", "number" -> "0"
                    "boolean" -> "true"
                    else -> "\"...\""
                }
                "\"${p.name}\":$sample"
            }
        }
        AgentToolSpec(
            name = spec.canonicalName,
            category = spec.category,
            description = spec.description,
            schemaHint = exampleArgs
        )
    }

    fun defaultSkills(): List<AgentSkill> = listOf(
        // --- Core 6 Skills ---
        AgentSkill(
            id = "computer_use_android",
            name = "Autonomous Android Computer Use",
            source = "ArchCode Mobile Computer Use Engine",
            description = "Inspects Android UI hierarchy, launches apps, taps/types/scrolls via Accessibility, captures Screen Vision, and organizes SAF files.",
            instructions = "List/launch target app (`device_list_apps`, `device_launch_app`), wait briefly (`device_wait`), read UI tree (`ui_get_hierarchy`/`ui_find_element`), act (`ui_tap`, `ui_type_text`, `ui_scroll`), and verify state before finishing."
        ),
        AgentSkill(
            id = "live_web_builder",
            name = "Live Web App & Localhost Builder",
            source = "Adapted from anthropics/skills · frontend-design",
            description = "Builds real responsive HTML/CSS/JS websites directly into /preview/ on localhost instead of dumping text.",
            instructions = "Create self-contained HTML5 + CSS + JS via `files_write` (`path=\"index.html\"`), then share the live `http://127.0.0.1:<port>/preview/index.html` link."
        ),
        AgentSkill(
            id = "longform_writer",
            name = "Long-Form Book & Document Writer",
            source = "Adapted from anthropics/skills · docx/markdown workflows",
            description = "Writes multi-chapter books, essays, study notes, and CSV/JSON datasets cleanly to workspace or SAF folders.",
            instructions = "Save long documents with `files_write` (`book.html` or `notes.md`) so the user can view or open them via `/preview/` or their SAF folder."
        ),
        AgentSkill(
            id = "mobile_phone_helper",
            name = "Android Phone & Device Assistant",
            source = "ArchCode Mobile Bridge Skill",
            description = "Inspects battery, storage, RAM, connectivity, clipboard, opens maps/links/dialer, and triggers notifications.",
            instructions = "Call `device_get_info` before answering battery/storage/network questions. Use `clipboard_read`/`clipboard_write` and `browser_open_url` as needed."
        ),
        AgentSkill(
            id = "web_research_fetch",
            name = "Web Research & Fact Synthesis",
            source = "Adapted from modelcontextprotocol/servers · fetch",
            description = "Searches live web pages, Wikipedia summaries, and technical documentation before answering.",
            instructions = "Run `web_search` first and `browser_get_page_content` on relevant URLs so answers stay grounded in live retrieved data."
        ),
        AgentSkill(
            id = "github_code_agent",
            name = "Open-Source Repo Explorer & Reviewer",
            source = "Adapted from alishahryar1/free-claude-code & serena",
            description = "Navigates any GitHub repository tree, reads source files, and diagnoses code issues.",
            instructions = "Use `github_repo` with `path=\"\"` to inspect the tree before guessing filenames, then read target files."
        ),

        // --- 12 New Autonomous Human-Like Phone Node & Screen-Off Skills ---
        AgentSkill(
            id = "human_gesture_choreography",
            name = "Human-Like Touch, Swipe & Gesture Choreography",
            source = "ArchCode Human Motor Skill",
            description = "Performs natural curved swipes, double taps, long-presses, drag-and-drop, and two-finger pinch zoom like a real finger.",
            instructions = "Prefer `ui_swipe` (`curved=true`, 320–520ms) over instant jumps, `ui_double_tap` for zoom/likes, `ui_drag` for sliders/reordering, and `ui_pinch` for maps/photos. Wait 250–600ms (`device_wait`) after gestures."
        ),
        AgentSkill(
            id = "human_typing_editor",
            name = "Human-Paced Gboard Typing & Send Verification",
            source = "ArchCode Human Input Skill",
            description = "Pops up Gboard, types by physically tapping visible keys with Shift/?123 switching, verifies text, and checks/taps Send.",
            instructions = "Focus the input (`ui_tap`), then call `ui_type_gboard` (`human_like=true`, `auto_send=true` only if asked to send). Inspect live keys with `ui_get_keyboard`, tap single keys with `ui_tap_key`, verify/tap Send with `ui_check_send`, or use `ui_text_action` for editing."
        ),
        AgentSkill(
            id = "screen_off_background_node",
            name = "Screen-Off & Background Node Continuity",
            source = "ArchCode Autonomous Node Skill",
            description = "Keeps headless phone-node tasks alive when the screen turns off using bounded WakeLocks and honest lock-screen detection.",
            instructions = "Check `device_get_screen_state` first. For long screen-off headless work (web, files, MCP, terminal), call `device_keep_awake`, run tasks, then `device_release_awake`. If locked/secure, never fake UI taps — report via `app_notify`."
        ),
        AgentSkill(
            id = "multi_app_orchestrator",
            name = "Multi-App Workflow Orchestrator",
            source = "ArchCode Android Workflow Skill",
            description = "Coordinates handoffs across apps using app launcher, recents switcher, split-screen, clipboard, and deep links.",
            instructions = "Use `device_list_apps` + `device_launch_app`, `clipboard_write`/`clipboard_read` to shuttle data, and `device_global_action` (`recents`, `split_screen`, `home`, `back`) to switch smoothly between apps."
        ),
        AgentSkill(
            id = "screen_inspector_recovery",
            name = "Screen Vision & UI Recovery Loop",
            source = "ArchCode Closed-Loop Perception Skill",
            description = "Verifies every UI step via Accessibility tree + optional MediaProjection screenshot and recovers cleanly from dialogs or stalls.",
            instructions = "After any tap/type/launch, re-check `ui_find_element` or `device_get_screen`. If an unexpected popup appears, inspect its buttons before acting; retry once via scroll/back if missing, then ask the user if stuck."
        ),
        AgentSkill(
            id = "notification_triage_alerts",
            name = "Notification Shade & Alert Operator",
            source = "ArchCode Notification Skill",
            description = "Pulls down the notification shade or quick settings when unlocked and posts crisp completion/blocker alerts when running headless.",
            instructions = "Use `device_global_action` (`notifications` or `quick_settings`) only when unlocked. For background task completion or unlock requests, post concise alerts via `app_notify`."
        ),
        AgentSkill(
            id = "media_audio_operator",
            name = "Media Playback & Audio Volume Operator",
            source = "ArchCode Audio & Media Skill",
            description = "Checks ringer/music state, adjusts media/ring/alarm/notification volumes, and controls playback (play/pause/next/prev).",
            instructions = "Call `device_get_audio_state` first. Adjust volumes smoothly with `device_set_volume` and control tracks via `device_media_control` (`play_pause`, `next`, `previous`, `stop`) — works even with the screen off."
        ),
        AgentSkill(
            id = "alarm_timer_scheduler",
            name = "Alarms, Timers & Reminder Scheduler",
            source = "ArchCode Time Management Skill",
            description = "Sets prefilled Android alarms and countdown timers with descriptive labels through the system Clock app.",
            instructions = "Use `device_create_alarm_or_timer` (`mode='alarm'` with `hour`/`minute` or `mode='timer'` with `duration_sec`). Confirm the exact time/duration in your reply."
        ),
        AgentSkill(
            id = "messaging_draft_composer",
            name = "Safe Message, Email & Share Drafts",
            source = "ArchCode Human-in-the-Loop Comms Skill",
            description = "Prepares email, SMS, or Android share-sheet drafts cleanly for user review without silently sending messages.",
            instructions = "Draft concise text and call `device_compose_draft` (`email`, `sms`, or `share`). Always wait for user approval and never claim a message was already sent — the user reviews and taps Send."
        ),
        AgentSkill(
            id = "file_organizer_batch",
            name = "File Organizer & Workspace Hygiene",
            source = "ArchCode SAF File Operator Skill",
            description = "Audits workspace and SAF folders, creates clean folder structures, copies backups, and asks before renaming/moving/deleting.",
            instructions = "Inspect folders with `files_list` first, create destinations with `files_create_directory`, prefer `files_copy` for non-destructive staging, and reserve `files_move`/`files_rename`/`files_delete` for user-approved actions."
        ),
        AgentSkill(
            id = "device_battery_health",
            name = "Battery, Power & Connectivity Guard",
            source = "ArchCode Node Resilience Skill",
            description = "Monitors battery %, charging state, power-save mode, free RAM/storage, and network before heavy autonomous tasks.",
            instructions = "Before large terminal/web/WakeLock jobs, inspect `device_get_info` and `device_get_screen_state`. Keep WakeLocks short when battery is under 20% and release them immediately afterward."
        ),
        AgentSkill(
            id = "safety_checkpoint_handoff",
            name = "Checkpoint, Lock-Screen & Human Handoff",
            source = "ArchCode Trust & Safety Skill",
            description = "Saves task progress checkpoints in workspace files and escalates cleanly for PIN/password/payment/lock-screen steps.",
            instructions = "For long tasks, log progress with `files_write` (`task_checkpoint.md`). Never enter passwords/OTPs/payments automatically; pause, call `app_notify`, and explain the exact next user step."
        )
    )

    fun defaultMcpServers(): List<McpServerConfig> = listOf(
        // --- Core 5 MCP Servers ---
        McpServerConfig(
            id = "mcp_computer_use",
            name = "Android Computer Use Engine MCP",
            sourceRepo = "Built-in Native Engine",
            url = "local://computer-use",
            description = "Master bridge for Accessibility UI automation, MediaProjection Screen Vision, App/Browser automation, SAF Files, and Terminal.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = ComputerUseToolRegistry.canonicalComputerUseNames.toList(),
            lastStatus = "Active (${ComputerUseToolRegistry.canonicalComputerUseNames.size} Core Tools)"
        ),
        McpServerConfig(
            id = "mcp_phone_bridge",
            name = "Android Phone Bridge MCP",
            sourceRepo = "Built-in Local MCP",
            url = "local://phone-bridge",
            description = "Exposes device telemetry, clipboard_read/write, open_url, and notifications directly on your phone.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.get_info", "device.clipboard_read", "device.clipboard_write", "device.notify"),
            lastStatus = "Active (Built-in)"
        ),
        McpServerConfig(
            id = "mcp_localhost_fs",
            name = "Localhost Workspace & SAF MCP",
            sourceRepo = "Adapted from modelcontextprotocol/filesystem",
            url = "local://workspace-preview",
            description = "Read/write/organize workspace files (served at /preview/) and user-granted SAF folders.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("files.list", "files.read", "files.write", "files.create_directory", "files.move", "files.copy", "files.rename", "files.delete"),
            lastStatus = "Active (Built-in)"
        ),
        McpServerConfig(
            id = "mcp_web_github",
            name = "Web Fetch & GitHub MCP",
            sourceRepo = "Adapted from modelcontextprotocol/fetch + github",
            url = "local://web-github",
            description = "Live HTTP web search, readable page fetcher, and GitHub repository/file reader.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("web.search", "browser.get_page_content", "github.repo"),
            lastStatus = "Active (Built-in)"
        ),
        McpServerConfig(
            id = "mcp_context7",
            name = "Context7 Live Docs MCP",
            sourceRepo = "github.com/upstash/context7",
            url = "https://mcp.context7.com/mcp",
            description = "Remote Streamable-HTTP MCP server for up-to-date library & framework documentation.",
            isBuiltIn = false,
            isEnabled = false,
            discoveredTools = listOf("resolve-library-id", "query-docs"),
            lastStatus = "Tap Test to connect"
        ),

        // --- 12 New Phone-Node, Human-Gesture, Screen-Off & Remote MCP Servers ---
        McpServerConfig(
            id = "mcp_human_gestures",
            name = "Human Touch & Gesture MCP",
            sourceRepo = "Built-in Motor Node MCP",
            url = "local://human-gestures",
            description = "Smooth curved Bezier swipes, human taps, double-taps, long-presses, press-and-hold drag, and two-finger pinch zoom.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("ui.tap", "ui.double_tap", "ui.long_press", "ui.scroll", "ui.swipe", "ui.drag", "ui.pinch"),
            lastStatus = "Active (7 Gesture Tools)"
        ),
        McpServerConfig(
            id = "mcp_human_typing",
            name = "Human Typing, Gboard & Send MCP",
            sourceRepo = "Built-in Input Node MCP",
            url = "local://human-typing",
            description = "Real-time pop-up Gboard key tapping (Shift/?123), live IME inspection, Send button check/tap & verification, chunked typing, and clipboard tools.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("ui.get_keyboard", "ui.type_gboard", "ui.tap_key", "ui.check_send", "ui.type_text", "ui.text_action", "device.clipboard_read", "device.clipboard_write"),
            lastStatus = "Active (8 Input/Gboard Tools)"
        ),
        McpServerConfig(
            id = "mcp_background_node",
            name = "Screen-Off & WakeLock Node MCP",
            sourceRepo = "Built-in Power Node MCP",
            url = "local://background-node",
            description = "Honest screen/keyguard lock detection plus bounded PARTIAL_WAKE_LOCK so headless tasks keep running with the screen off.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.get_screen_state", "device.keep_awake", "device.release_awake", "device.wait", "device.notify"),
            lastStatus = "Active (5 Node Tools)"
        ),
        McpServerConfig(
            id = "mcp_system_nav",
            name = "Android System Navigation MCP",
            sourceRepo = "Built-in Navigation MCP",
            url = "local://system-nav",
            description = "Global hardware/system navigation: Back, Home, Recents, Notifications shade, Quick Settings, Split-Screen, and Lock Screen.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.press_back", "device.press_home", "device.global_action"),
            lastStatus = "Active (3 Nav Tools)"
        ),
        McpServerConfig(
            id = "mcp_app_launcher",
            name = "App Launcher & Deep Link MCP",
            sourceRepo = "Built-in Intent Node MCP",
            url = "local://app-launcher",
            description = "Lists launchable installed apps, launches any app by name/package, and opens http/https/geo/mailto/tel URIs.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.list_apps", "device.launch_app", "browser.open_url"),
            lastStatus = "Active (3 App Tools)"
        ),
        McpServerConfig(
            id = "mcp_screen_vision",
            name = "Screen Vision & UI Tree MCP",
            sourceRepo = "Built-in Perception MCP",
            url = "local://screen-vision",
            description = "Live Accessibility tree dump, element lookup by text/view_id/class, and MediaProjection PNG capture with screen diff.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.get_screen", "device.capture_screen", "ui.get_hierarchy", "ui.find_element"),
            lastStatus = "Active (4 Vision Tools)"
        ),
        McpServerConfig(
            id = "mcp_media_audio",
            name = "Media Playback & Audio MCP",
            sourceRepo = "Built-in Audio Node MCP",
            url = "local://media-audio",
            description = "Inspects ringer/music state, sets media/ring/alarm/notification volumes, and dispatches play/pause/next/prev media keys.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.get_audio_state", "device.set_volume", "device.media_control"),
            lastStatus = "Active (3 Audio Tools)"
        ),
        McpServerConfig(
            id = "mcp_scheduler_alarms",
            name = "Alarms, Timers & Alerts MCP",
            sourceRepo = "Built-in Scheduler MCP",
            url = "local://scheduler-alarms",
            description = "Creates labeled alarms and countdown timers via Android Clock intents and posts local task notifications.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.create_alarm_or_timer", "device.notify"),
            lastStatus = "Active (2 Time Tools)"
        ),
        McpServerConfig(
            id = "mcp_comms_drafts",
            name = "Comms & Share Drafts MCP",
            sourceRepo = "Built-in Human-Approval MCP",
            url = "local://comms-drafts",
            description = "Confirmation-gated email, SMS, and share-sheet draft composers so the user reviews and taps Send.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device.compose_draft", "device.clipboard_write", "browser.open_url"),
            lastStatus = "Active (3 Draft Tools)"
        ),
        McpServerConfig(
            id = "mcp_termux_shell",
            name = "Confined Terminal & Termux MCP",
            sourceRepo = "Built-in Execution Node MCP",
            url = "local://termux-shell",
            description = "Safety-blocklisted shell execution inside workspace with process inspection, Termux probe, and stop controls.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("terminal.execute", "terminal.get_process", "terminal.stop_process"),
            lastStatus = "Active (3 Shell Tools)"
        ),
        McpServerConfig(
            id = "mcp_deepwiki_remote",
            name = "DeepWiki Repo Docs MCP",
            sourceRepo = "mcp.deepwiki.com",
            url = "https://mcp.deepwiki.com/mcp",
            description = "Remote Streamable-HTTP MCP for querying public GitHub repository documentation and architecture explanations.",
            isBuiltIn = false,
            isEnabled = false,
            discoveredTools = listOf("read_wiki_structure", "read_wiki_contents", "ask_question"),
            lastStatus = "Tap Test to connect"
        ),
        McpServerConfig(
            id = "mcp_home_companion",
            name = "Local Companion / Home Node MCP",
            sourceRepo = "Custom HTTP Bridge Template",
            url = "http://127.0.0.1:8765/mcp",
            description = "Optional localhost MCP endpoint template for connecting a Termux/PC companion daemon (Home Assistant, Python scripts, ADB over Wi-Fi).",
            isBuiltIn = false,
            isEnabled = false,
            discoveredTools = emptyList(),
            lastStatus = "Disabled template · edit URL"
        )
    )
}
