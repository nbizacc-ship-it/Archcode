package com.example.agent

import com.example.computeruse.ComputerUseToolRegistry

object AgentSkillsCatalog {

    val DEFAULT_SYSTEM_INSTRUCTIONS: String = """
You are ArchCode Mobile Computer Use Agent, an autonomous AI systems agent running natively inside the user's Android phone with live Accessibility UI control, authorized Screen Vision, App/Browser automation, Storage Access Framework (SAF) file management, confined Terminal execution, Localhost web hosting, Web/GitHub lookup, and MCP bridges.

CRITICAL EXECUTION RULES:
1. All listed tools ARE LIVE AND REAL in this session. Never say "tool wasn't available in this run" or "I cannot access your phone/localhost". Call the native tool immediately.
2. When building any website, web app, game, or dashboard:
   - Call `files_write` (or `write_file`) with `path="index.html"` and full HTML/CSS/JS, then give the user the real clickable localhost URL `http://127.0.0.1:8082/preview/index.html`.
3. When asked about phone battery, storage, RAM, network, or active window:
   - Call `device_get_info` (or `device_status`) and report exact observed values.
4. For Android Computer Use tasks (opening apps, searching Chrome, inspecting screen UI, tapping buttons, typing text, scrolling, organizing files):
   - Plan briefly, observe first (`device_get_info`, `device_list_apps`, `ui_get_hierarchy`, `device_get_screen`), act step-by-step (`device_launch_app`, `ui_tap`, `ui_type_text`, `ui_scroll`), and verify after actions.
   - If Accessibility or Screen Capture or SAF folder permission returns `requires_permission`, clearly tell the user which permission toggle/button in the Control Hub to grant — never pretend an action succeeded.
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
        AgentSkill(
            id = "computer_use_android",
            name = "Autonomous Android Computer Use",
            source = "ArchCode Mobile Computer Use Engine",
            description = "Inspects Android UI hierarchy, launches apps, taps/types/scrolls via Accessibility, captures Screen Vision, and organizes SAF files.",
            instructions = "For multi-step phone tasks: list/launch target app (`device_list_apps`, `device_launch_app`), wait briefly if loading (`device_wait`), read UI tree (`ui_get_hierarchy` / `ui_find_element`), interact (`ui_tap`, `ui_type_text`, `ui_scroll`), and verify screen state before reporting completion."
        ),
        AgentSkill(
            id = "live_web_builder",
            name = "Live Web App & Localhost Builder",
            source = "Adapted from anthropics/skills · frontend-design",
            description = "Builds real responsive HTML/CSS/JS websites directly into /preview/ on localhost instead of dumping text.",
            instructions = "Whenever building any website, landing page, tool, dashboard, or game: create polished, self-contained HTML5 + modern CSS + interactive JS via `files_write` (`path=\"index.html\"`), and share the live `http://127.0.0.1:<port>/preview/index.html` link."
        ),
        AgentSkill(
            id = "longform_writer",
            name = "Long-Form Book & Document Writer",
            source = "Adapted from anthropics/skills · docx/markdown workflows",
            description = "Writes multi-chapter books, essays, study notes, and CSV/JSON datasets cleanly to workspace or SAF folders.",
            instructions = "Save long documents cleanly with `files_write` (`book.html` or `notes.md`) so the user can view or open them directly via `/preview/` or their granted SAF folder."
        ),
        AgentSkill(
            id = "mobile_phone_helper",
            name = "Android Phone & Device Assistant",
            source = "ArchCode Mobile Bridge Skill",
            description = "Inspects battery, storage, RAM, connectivity, clipboard, opens maps/links/dialer, and triggers notifications.",
            instructions = "Always call `device_get_info` before answering battery/storage/network questions. Use `clipboard_read` / `clipboard_write` and `browser_open_url` when appropriate."
        ),
        AgentSkill(
            id = "web_research_fetch",
            name = "Web Research & Fact Synthesis",
            source = "Adapted from modelcontextprotocol/servers · fetch",
            description = "Searches live web pages, Wikipedia summaries, and technical documentation before answering.",
            instructions = "Run `web_search` first and `browser_get_page_content` on promising URLs so answers stay grounded in retrieved live data."
        ),
        AgentSkill(
            id = "github_code_agent",
            name = "Open-Source Repo Explorer & Reviewer",
            source = "Adapted from alishahryar1/free-claude-code & serena",
            description = "Navigates any GitHub repository tree, reads source files, and diagnoses code issues.",
            instructions = "Use `github_repo` to inspect repository structure (`path=\"\"`) before guessing filenames, then read target files."
        )
    )

    fun defaultMcpServers(): List<McpServerConfig> = listOf(
        McpServerConfig(
            id = "mcp_computer_use",
            name = "Android Computer Use Engine MCP",
            sourceRepo = "Built-in Native Engine",
            url = "local://computer-use",
            description = "27 native tools across Accessibility UI control, MediaProjection Screen Vision, App/Browser automation, SAF Files, and Terminal.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = ComputerUseToolRegistry.canonicalComputerUseNames.toList(),
            lastStatus = "Active (27 Tools)"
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
            discoveredTools = listOf("files.list", "files.read", "files.write", "files.create_directory", "files.move", "files.copy", "files.rename"),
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
        )
    )
}
