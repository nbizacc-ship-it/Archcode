# ArchCode Agent Kit

A portable starter pack for turning ArchCode from a provider-routed chat interface into a tool-using coding agent.

This kit separates three layers:

1. **Operating instructions** — `AGENTS.md` tells the agent how to work.
2. **Skills** — `skills/*/SKILL.md` provide on-demand workflows using the open Agent Skills folder convention.
3. **Tools** — `tools/anthropic-tools.json` and `tools/openai-tools.json` describe callable capabilities. ArchCode's host runtime must implement and securely execute them.

## Important: what this kit does and does not do

These files give the model workflows and machine-readable tool contracts. They do **not** magically add file access, a shell, Git, a browser, or a website preview to the APK. Those capabilities only exist after ArchCode implements the matching runtime adapters described in `tools/TOOL_EXECUTION_SPEC.md`.

The supplied APK's bundled `web_console.html` currently posts only `model`, `max_tokens`, `stream`, and `messages` to `/v1/messages`. Its stream parser renders text deltas and does not dispatch `tool_use` blocks. Therefore, installing these files alone will not make the current chat edit files or execute commands.

## Suggested installation

Copy `AGENTS.md`, `skills/`, `agents/`, and `policies/` into the root of the workspace that ArchCode gives to the model. Keep `tools/` alongside them for the host runtime and provider adapter.

Suggested layout:

```text
workspace/
├── AGENTS.md
├── agents/
│   ├── planner.md
│   ├── implementer.md
│   └── reviewer.md
├── skills/
│   ├── codebase-exploration/SKILL.md
│   ├── software-implementation/SKILL.md
│   ├── debugging/SKILL.md
│   ├── testing-and-verification/SKILL.md
│   ├── frontend-development/SKILL.md
│   ├── git-workflow/SKILL.md
│   ├── web-research/SKILL.md
│   ├── code-review/SKILL.md
│   ├── documentation/SKILL.md
│   └── task-planning/SKILL.md
├── policies/
│   └── permissions.md
└── tools/
    ├── anthropic-tools.json
    ├── openai-tools.json
    └── TOOL_EXECUTION_SPEC.md
```

## Recommended agent loop

1. Load `AGENTS.md` at the start of every session.
2. Load skill descriptions at startup, but read a skill's full `SKILL.md` only when its trigger matches the task.
3. Give the model only tools that the current runtime actually supports.
4. When the model requests a tool, validate its name, arguments, workspace scope, and permission level before execution.
5. Return the tool result to the model and continue the model/tool loop until the model returns a final answer.
6. Show the user what changed and which checks passed. Never claim a tool ran unless the host returned a result.

## Provider strategy

Use the Anthropic tool schema as the canonical internal definition because ArchCode's visible console uses the `/v1/messages` interface. Convert that canonical registry to each provider's native tool format in the provider adapter. The OpenAI-compatible definitions are included as a convenience for providers that accept function tools. Provider capability must be detected or configured; do not assume every model in the selector supports tools, parallel calls, or streaming tool events.

## Release checklist

- [ ] Implement the runtime contract in `tools/TOOL_EXECUTION_SPEC.md`.
- [ ] Add `tools` to `/v1/messages` requests for tool-capable models.
- [ ] Parse complete tool-use blocks in streaming and non-streaming responses.
- [ ] Execute tools only through the host dispatcher, never by asking the model to pretend.
- [ ] Enforce workspace boundaries and permission policy.
- [ ] Add cancel/timeout handling and tool-call loop limits.
- [ ] Test read, write, edit, terminal, Git, web, and localhost preview independently.
- [ ] Disable unavailable tools per provider and show honest capability indicators.
- [ ] Add persistent task/session state before advertising long-running autonomous work.

## Version

`0.1.0` — starter specification, not a production runtime. Treat the schemas as a contract to implement and test, not proof that a tool already exists.
