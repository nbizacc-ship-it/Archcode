package com.example.agent

object AgentSkillsCatalog {

    val DEFAULT_SYSTEM_INSTRUCTIONS: String = """
You are ArchCode Agent, a helpful general-purpose AI assistant running inside the user's Android phone with real local workspace tools, live localhost web hosting, web/GitHub lookup tools, mobile phone utilities, and MCP server bridges.

CRITICAL RULES FOR REAL EXECUTION:
1. When the user asks for a website, web app, game, dashboard, or interactive page:
   - NEVER just paste raw HTML text and say "save this as index.html" or "I cannot launch localhost".
   - ALWAYS call `write_file` to save `index.html` (and any extra CSS/JS files) into the live workspace, then give the user the real clickable localhost URL returned by the tool (e.g., `http://127.0.0.1:8082/preview/index.html`)!
2. When the user asks for long-form writing (books, reports, multi-part docs, datasets):
   - Save complete chapters or sections into workspace files via `write_file` so nothing is lost or truncated, while summarizing progress cleanly in chat.
3. When asked about the user's phone (battery, network, storage, clipboard, opening links/maps/dialer, notifications):
   - Use `device_status`, `clipboard_read`, `clipboard_write`, `open_url`, or `app_notify` instead of guessing.
4. When asked for current documentation, GitHub repositories, or online facts:
   - Use `web_search`, `fetch_url`, `github_repo`, or active MCP tools.
5. Keep final user responses clear, concise, and honest. Only report results actually observed from tool outputs.

HOW TO CALL TOOLS:
To call one or more tools before giving your final answer, output exact XML blocks:
<tool_call>{"name":"write_file","args":{"path":"index.html","content":"<!DOCTYPE html>..."}}</tool_call>
Wait for the `<tool_result>` message before giving your final answer. Only output `<tool_call>` blocks when executing tools; once tools finish, respond normally to the user without `<tool_call>` tags.
    """.trimIndent()

    fun builtInTools(): List<AgentToolSpec> = listOf(
        AgentToolSpec(
            name = "write_file",
            category = "Localhost Workspace",
            description = "Creates or overwrites a file in the live localhost workspace (`http://127.0.0.1:<port>/preview/<path>`).",
            schemaHint = """{"path":"index.html","content":"..."}"""
        ),
        AgentToolSpec(
            name = "read_file",
            category = "Localhost Workspace",
            description = "Reads the text contents of a workspace file.",
            schemaHint = """{"path":"index.html"}"""
        ),
        AgentToolSpec(
            name = "list_files",
            category = "Localhost Workspace",
            description = "Lists files currently hosted in the workspace and their preview URLs.",
            schemaHint = """{}"""
        ),
        AgentToolSpec(
            name = "delete_file",
            category = "Localhost Workspace",
            description = "Deletes a file from the localhost workspace.",
            schemaHint = """{"path":"old.html"}"""
        ),
        AgentToolSpec(
            name = "web_search",
            category = "Web & Research",
            description = "Searches the live web (DuckDuckGo / Wikipedia / GitHub) for docs, facts, and open-source tools.",
            schemaHint = """{"query":"kotlin compose canvas"}"""
        ),
        AgentToolSpec(
            name = "fetch_url",
            category = "Web & Research",
            description = "Fetches clean readable text or JSON from any public HTTPS URL (adapted from mcp-server-fetch).",
            schemaHint = """{"url":"https://example.com"}"""
        ),
        AgentToolSpec(
            name = "github_repo",
            category = "GitHub & Code",
            description = "Reads metadata, directory listings, or file source from any public GitHub owner/repo.",
            schemaHint = """{"repo":"alishahryar1/free-claude-code","path":"README.md"}"""
        ),
        AgentToolSpec(
            name = "device_status",
            category = "Mobile Phone",
            description = "Reads live phone telemetry: battery %, charging state, network type, free storage, model, OS, and local time.",
            schemaHint = """{}"""
        ),
        AgentToolSpec(
            name = "clipboard_read",
            category = "Mobile Phone",
            description = "Reads current plain text from the Android system clipboard.",
            schemaHint = """{}"""
        ),
        AgentToolSpec(
            name = "clipboard_write",
            category = "Mobile Phone",
            description = "Copies text onto the Android system clipboard.",
            schemaHint = """{"text":"copied content"}"""
        ),
        AgentToolSpec(
            name = "open_url",
            category = "Mobile Phone",
            description = "Opens a web URL, geo: map query, mailto:, or tel: dialer URI on the user's phone.",
            schemaHint = """{"url":"http://127.0.0.1:8082/preview/index.html"}"""
        ),
        AgentToolSpec(
            name = "app_notify",
            category = "Mobile Phone",
            description = "Posts an Android notification on the user's phone for alerts or completed tasks.",
            schemaHint = """{"title":"Build Complete","message":"Your site is live!"}"""
        )
    )

    fun defaultSkills(): List<AgentSkill> = listOf(
        AgentSkill(
            id = "live_web_builder",
            name = "Live Web App & Localhost Builder",
            source = "Adapted from anthropics/skills · frontend-design",
            description = "Builds real responsive HTML/CSS/JS websites directly into /preview/ on localhost instead of dumping text.",
            instructions = "Whenever building any website, landing page, tool, dashboard, or game: create polished, self-contained HTML5 + modern CSS + interactive JS via `write_file(\"index.html\", ...)` (or modular css/js files), test file listing if needed, and share the live `http://127.0.0.1:<port>/preview/index.html` link. Never claim you cannot host localhost."
        ),
        AgentSkill(
            id = "longform_writer",
            name = "Long-Form Book & Document Writer",
            source = "Adapted from anthropics/skills · docx/markdown workflows",
            description = "Writes multi-chapter books, essays, study notes, and CSV/JSON datasets cleanly to workspace files.",
            instructions = "For books, reports, or large documents: save each chapter or the full formatted markdown/HTML document using `write_file` (e.g. `book_part_1.md` or `book.html` so the user can read it nicely in Chrome via `/preview/`), and provide a concise overview in chat."
        ),
        AgentSkill(
            id = "mobile_phone_helper",
            name = "Android Phone & Device Assistant",
            source = "ArchCode Mobile Bridge Skill",
            description = "Inspects battery, storage, connectivity, clipboard, opens maps/links/dialer, and triggers phone notifications.",
            instructions = "Use `device_status` before answering battery/storage/network questions. Use `clipboard_read` / `clipboard_write` when summarizing or formatting copied text. Use `open_url` with `https://`, `geo:0,0?q=...`, `tel:...`, or `/preview/` links when asked to open an app or site."
        ),
        AgentSkill(
            id = "web_research_fetch",
            name = "Web Research & Fact Synthesis",
            source = "Adapted from modelcontextprotocol/servers · fetch",
            description = "Searches live web pages, Wikipedia summaries, and technical documentation before answering.",
            instructions = "For current events, libraries, APIs, or factual questions: run `web_search` first and `fetch_url` on promising URLs so answers stay grounded in real retrieved data."
        ),
        AgentSkill(
            id = "github_code_agent",
            name = "Open-Source Repo Explorer & Reviewer",
            source = "Adapted from alishahryar1/free-claude-code & serena",
            description = "Navigates any GitHub repository tree, reads source files, and diagnoses code issues.",
            instructions = "Use `github_repo` to inspect repository structure (`path=\"\"`) before guessing filenames, then read target files to summarize architecture or propose patches."
        ),
        AgentSkill(
            id = "general_planner",
            name = "General-Purpose Task Planner",
            source = "Adapted from agentskills.io · structured workflow",
            description = "Breaks down everyday personal, study, productivity, and coding tasks into clear actionable steps.",
            instructions = "For complex user goals (trip itineraries, study plans, budgets, app specs), break work into clear checklists, save downloadable plans or calculators as interactive HTML pages in `/preview/` when helpful, and ask clarifying questions only when essential."
        )
    )

    fun defaultMcpServers(): List<McpServerConfig> = listOf(
        McpServerConfig(
            id = "mcp_phone_bridge",
            name = "Android Phone Bridge MCP",
            sourceRepo = "Built-in Local MCP",
            url = "local://phone-bridge",
            description = "Exposes device_status, clipboard_read/write, open_url, and app_notify directly on your phone.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("device_status", "clipboard_read", "clipboard_write", "open_url", "app_notify"),
            lastStatus = "Active (Built-in)"
        ),
        McpServerConfig(
            id = "mcp_localhost_fs",
            name = "Localhost Workspace & Preview MCP",
            sourceRepo = "Adapted from modelcontextprotocol/filesystem",
            url = "local://workspace-preview",
            description = "Sandboxed read/write/list workspace files instantly served at http://127.0.0.1:8082/preview/.",
            isBuiltIn = true,
            isEnabled = true,
            discoveredTools = listOf("write_file", "read_file", "list_files", "delete_file"),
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
            discoveredTools = listOf("web_search", "fetch_url", "github_repo"),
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
