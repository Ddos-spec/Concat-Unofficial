# Using CipCit from an AI command line

The MCP server is inside the `cipcit` binary. Point your client at it with the argument `--mcp`; there is nothing else to install. What the server can do, and how it works with the window open, is in [MCP.md](MCP.md).

## Where the binary is

| Platform | Path |
| --- | --- |
| macOS | `/Applications/CipCit.app/Contents/MacOS/cipcit` |
| Windows (installed for you) | `%LOCALAPPDATA%\Programs\CipCit\cipcit.exe` |
| Windows (installed for everyone) | `C:\Program Files\CipCit\cipcit.exe` |
| Linux packages | `/usr/bin/cipcit` |

Android and iOS builds have no MCP server.

## Claude Code

```sh
# macOS
claude mcp add --transport stdio --scope user cipcit -- /Applications/CipCit.app/Contents/MacOS/cipcit --mcp

# Linux
claude mcp add --transport stdio --scope user cipcit -- /usr/bin/cipcit --mcp
```

```powershell
# Windows (PowerShell)
claude mcp add --transport stdio --scope user cipcit -- "$env:LOCALAPPDATA\Programs\CipCit\cipcit.exe" --mcp
```

Or, for one project, in `.mcp.json` at its root:

```json
{
  "mcpServers": {
    "cipcit": {
      "command": "/usr/bin/cipcit",
      "args": ["--mcp"]
    }
  }
}
```

Check it with `claude mcp list`, or `/mcp` inside a session.

## Codex CLI

```sh
codex mcp add cipcit -- /usr/bin/cipcit --mcp
```

Then raise the tool timeout in `~/.codex/config.toml`: Codex stops a tool call after 60 seconds by default, and `export_wait` may wait up to 600.

```toml
[mcp_servers.cipcit]
command = "/usr/bin/cipcit"
args = ["--mcp"]
tool_timeout_sec = 660
```

On Windows, write the path in single quotes so the backslashes stay as they are:

```toml
[mcp_servers.cipcit]
command = 'C:\Program Files\CipCit\cipcit.exe'
args = ["--mcp"]
tool_timeout_sec = 660
```

## Gemini CLI

```sh
gemini mcp add -s user cipcit /usr/bin/cipcit -- --mcp
```

The same in `~/.gemini/settings.json`, with the timeout (milliseconds) long enough for an export:

```json
{
  "mcpServers": {
    "cipcit": {
      "command": "/usr/bin/cipcit",
      "args": ["--mcp"],
      "timeout": 660000
    }
  }
}
```

On Windows, write the path with doubled backslashes: `"C:\\Program Files\\CipCit\\cipcit.exe"`.

## Which mode

| Argument | What happens |
| --- | --- |
| `--mcp` | Goes through the open window if **Settings > Automation > Scripts and apps** is on; otherwise runs on its own. |
| `--mcp window` | Only through the open window; fails if there is none. |
| `--mcp headless` | Never touches a window. Use it on servers and in CI. It still needs a GPU or a software renderer to draw frames (on Linux, Mesa's Vulkan driver, `mesa-vulkan-drivers`). |

The server writes projects, frames and exports only under your home folder. To allow other folders in headless mode, set `CONCAT_MCP_ROOTS` (a list of paths, separated by `:`, or `;` on Windows) in the client's `env` for the server.

## Try it

Ask the agent:

> Make a CipCit project called demo in ~/Videos from ~/Videos/clip.mp4. Split it at 3 seconds, add the title "Hello" for the first 3 seconds, make the second half black and white, and export it to ~/Videos/demo.mp4.

The tools it uses, in order: `project_create`, `media_import`, `clips_add_sequence`, `clips_split`, `title_add`, `effects_list`, `clip_update`, `project_save`, `export_start`, `export_wait`. `timeline_read` shows the timeline and `preview_frame` renders one frame to look at.

CI runs this sequence on every push to the `cipcit` branch: [`scripts/ci/cipcit_ai_e2e.py`](../scripts/ci/cipcit_ai_e2e.py).
