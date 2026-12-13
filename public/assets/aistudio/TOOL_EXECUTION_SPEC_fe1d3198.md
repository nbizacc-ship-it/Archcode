# ArchCode Tool Execution Specification

This document defines the host-runtime work required to make the tool schemas in this directory real. It is intentionally framework-neutral; implement the dispatcher in the Android service / local runtime that ArchCode controls.

## 1. Current behavior observed in the supplied APK

The bundled `assets/web_console.html` sends a JSON body containing:

- `model`
- `max_tokens`
- `stream`
- `messages`

It does not send a `tools` array. Its SSE reader appends `content_block_delta.delta.text` and ignores tool-use content blocks. Therefore the visible console currently behaves as a streaming chat client, not a tool-execution agent.

## 2. Required architecture

```text
User prompt
   |
   v
ArchCode session / agent loop
   |  load AGENTS.md + relevant SKILL.md
   |  select tools supported by active model and runtime
   v
Provider adapter (/v1/messages compatibility)
   |  model response: text OR tool-use request
   v
Tool-call validator + permission gate
   |  validate schema, workspace, policy, timeout, approval
   v
Tool dispatcher
   |-- workspace adapter
   |-- terminal sandbox adapter
   |-- Git adapter
   |-- web research adapter
   |-- preview manager
   |-- browser adapter (optional)
   v
Structured tool result
   |
   v
Provider adapter sends tool result back to model
   |
   +---- repeat until final assistant response / stop condition
```

Keep provider translation separate from tool execution. The model asks for a named tool; only ArchCode's host runtime executes it.

## 3. Anthropic-style tool loop

For a tool-capable model, send the canonical tool definitions in the `tools` field of the `/v1/messages` request. When the model replies with `stop_reason: "tool_use"`, inspect the response content for complete `tool_use` blocks containing `id`, `name`, and `input`.

Execution sequence:

1. Preserve the assistant response content blocks exactly, including `tool_use` blocks.
2. Validate the tool name against the active allowlist.
3. Validate `input` against the tool's JSON schema on the host.
4. Apply workspace path checks and permission policy.
5. Ask for user confirmation when required. A model cannot self-approve.
6. Execute the tool with a unique call ID, timeout, cancellation, and output cap.
7. Return a `user` message containing a `tool_result` block with the original `tool_use_id` and the structured result text. Use `is_error: true` for failures.
8. Continue the provider request with the full conversation until `stop_reason` indicates a normal final response.
9. Stop at configured limits (recommended max 8 sequential rounds, max 20 total calls per user turn) and explain why.

Do not dispatch partially streamed JSON. Buffer `input_json_delta` fragments until the corresponding content block is complete, parse JSON, validate, then execute.

## 4. Streaming requirements

The browser client must handle at least:

- `content_block_start` — detect whether the block is text or `tool_use` and capture ID/name.
- `content_block_delta` — append text deltas or tool input JSON deltas to the correct block.
- `content_block_stop` — mark a block complete; a tool-use block may now be validated and dispatched.
- `message_delta` — inspect `stop_reason` and usage metadata.
- `message_stop` — close the assistant turn.
- error events — display provider or tool failures accurately.

Tool progress should be rendered as explicit events, for example: `Reading src/App.tsx`, `Running npm test`, `Preview started`. Do not present an unexecuted tool request as completed work.

## 5. Tool implementation requirements

| Tool family | Required host implementation |
|---|---|
| `workspace_*` | Confined file API rooted at a selected project directory; UTF-8 handling; line ranges; glob/search; atomic writes; diffs |
| `terminal_exec` | Separate sandbox/VM/container or intentional Termux/PRoot bridge; no implicit root; explicit cwd; command policy; timeout/output/resource limits |
| `git_*` | Git executable/library scoped to the active repository; preserve pre-existing changes; stage explicit paths; confirm commits |
| `web_*` | Search/fetch adapter with source URLs, publication dates where available, safe URL validation, response-size caps |
| `preview_*` | Process manager for approved dev servers; capture PID/session; port assignment; log capture; health check; stop/cancel |
| `browser_*` | Controlled browser engine or remote browser connector; isolated sessions; local preview access; screenshots and console errors |

### Android-specific reality check

An Android app does not automatically have a normal Linux development environment. `ProcessBuilder` may expose Android's limited system shell, not Bash, Node, Git, Python, npm, or a full package manager. Scoped storage also limits access to user files. To support real coding workflows, ArchCode needs one of:

- an explicitly integrated Linux userspace (for example, a supported PRoot/Termux-style environment),
- an isolated remote/container execution backend, or
- a dedicated project runtime with the required binaries and filesystem permissions.

Declare the actual environment and capabilities. Do not advertise terminal execution just because a local HTTP server is running.

## 6. Provider adapter requirements

- Store one canonical internal tool registry; transform it to each provider's schema.
- Maintain per-model capabilities: tool calls supported, streaming tool calls supported, parallel calls supported, max schema size, and known argument quirks.
- If a provider cannot call tools, disable them for that model and explain why. Do not silently fall back to plain chat while claiming agent mode.
- Normalize provider tool calls to `{call_id, name, arguments}` and normalize results to `{call_id, is_error, content}`.
- Never execute model-generated shell text outside the sandbox policy.
- Handle provider refusal, malformed arguments, duplicate tool IDs, timeouts, tool errors, cancellation, and provider rate limits.

## 7. Suggested internal API

The exact transport is implementation-specific. A clean dispatcher interface could look like:

```text
ToolDispatcher.execute(
  sessionId,
  workspaceId,
  toolName,
  arguments,
  permissionContext,
  cancellationToken
) -> ToolResult
```

Where `ToolResult` includes:

```json
{
  "call_id": "provider-tool-use-id",
  "tool_name": "workspace_read",
  "ok": true,
  "content": "...",
  "metadata": {"path":"src/App.tsx","truncated":false},
  "duration_ms": 12
}
```

Errors should use a stable shape such as `{ok:false, error:{code,message,retryable}}` and be returned as tool errors to the model.

## 8. Minimum viable implementation order

1. Workspace selection and safe `workspace_list` / `workspace_read`.
2. `workspace_glob` / `workspace_search`.
3. `workspace_write` / `workspace_edit` with diff preview.
4. Tool-use parsing and model/tool loop in `/v1/messages`.
5. Sandboxed terminal execution and test running.
6. Git status/diff/log, then confirmation-gated commit.
7. `preview_start/status/stop` for static and Vite projects.
8. Web search/fetch.
9. Browser screenshot and interaction.
10. Subagent orchestration, only after the base tool loop is reliable.

## 9. Acceptance tests

- Model requests `workspace_read`; correct file content returns; no file outside workspace can be read.
- Model requests `workspace_write`; file is created; overwrite attempt is refused or routed to `workspace_edit`.
- `workspace_edit` fails safely if the exact old text does not match.
- Terminal command runs in the selected workspace, respects timeout, is cancelled correctly, and cannot escape the sandbox.
- Git tools report pre-existing changes without staging them accidentally.
- A commit is impossible without explicit user confirmation.
- Provider tool-use response survives streaming and non-streaming paths.
- A tool error returns to the model as an error, not a fake success.
- A static/Vite preview returns an actual health-checked URL and stops cleanly.
- When a model does not support tools, the UI reports chat-only mode honestly.
