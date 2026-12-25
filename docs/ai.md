# AI, if you want it

There are two separate things here, and both are off until you set them up:

- **An AI assistant can ask Crypto Atlas questions**, such as "which of our services still use RSA for passwords?". It can only
  read.
- **Crypto Atlas can ask a language model** to explain a finding, or to draft a change where no recipe fits.

Neither decides that something is safe. Scores, plans, the gate and the six steps of the fix lab work without AI and
never use its answers as proof.

## Let an assistant ask questions

The server speaks the Model Context Protocol (MCP) at `/mcp`. Assistants that take a web address use it directly:

```
claude mcp add --transport http crypto-atlas http://localhost:8787/mcp
```

Others start a program and talk to that. For them, add this to their settings, with the full path to your folder:

```json
{"mcpServers": {"crypto-atlas": {"command": "C:\\path\\to\\CryptoAtlas\\atlas.cmd", "args": ["mcp"]}}}
```

When your team signs in, make an access token under Team. A token can only read, whatever your role is. Send it as
`Authorization: Bearer atlas_...`, or put it in the environment variable `ATLAS_TOKEN` for `atlas mcp`. Add
`--server ADDRESS` to reach a server that is not on this computer.

| Tool | What it answers |
|---|---|
| `list_applications` | What was scanned, and when? |
| `search_findings` | Where is this algorithm used? |
| `get_finding` | Why does it say so? With the evidence and the lines of code around it |
| `get_coverage` | What did the scan not see? |
| `get_exposure` | What is at risk, and how much, also with another Q-Day |
| `get_plan` | What should be replaced first? |
| `get_changes` | What came and went since the scan before? |

What the assistant reads goes to whoever runs it. That includes lines of your source code, so use an assistant that may see
your code. The answers contain text from the scanned projects. The assistant is told to treat it as data, but no such
instruction is a guarantee. Be careful with an assistant that can also change things elsewhere.

## Let a model explain and draft

Choose one when you start the server.

**A model on your own computer.** Your code does not leave it. Install [Ollama](https://ollama.com), fetch a model that is good with
code, and use the name that `ollama list` shows:

```
atlas-server.cmd --atlas.ai.provider=local --atlas.ai.model=NAME
```

Any other program with the same chat interface as OpenAI works too. Give its address with `--atlas.ai.url`, up to and
including `/v1`.

**Claude, over the internet.** It needs a key from [platform.claude.com](https://platform.claude.com), and each answer
costs money. Set the key in the window in which you start the server:

```
set ANTHROPIC_API_KEY=your key
atlas-server.cmd --atlas.ai.provider=claude
```

The key is read from there and never stored. The model is `claude-opus-5-6` unless `--atlas.ai.model` names another one.
Anthropic offers this model only to organizations that let it keep requests for 30 days. When one of its safety
checks stops a question about weak cryptography, another Claude model answers in its place.

| Setting | Meaning | Default |
|---|---|---|
| `atlas.ai.provider` | `off`, `local` or `claude` | `off` |
| `atlas.ai.model` | Name of the model | the newest Opus for `claude`; needed for `local` |
| `atlas.ai.url` | Where the model is | the Claude API, or Ollama on this computer |

## What is sent

You see the exact text first, and nothing is sent before you press the button. It changes nothing when the code has
changed in between: then you are asked to look again.

- An explanation sends the finding, its evidence and the lines of code around it.
- A draft sends whole source files: the one with the finding and up to three on the way of the value.
- Settings, keys and files whose name says that they may hold secrets are never sent.
- Texts that look like passwords, tokens or keys are taken out and put back into the answer. This goes by names and looks,
  so it can miss one. That is why you see the text first.
- The activity list keeps who asked, about what, which model answered and which files were sent.

## What happens to a draft

A draft goes through the same six steps as a recipe: a copy, a patch, the build and all tests in a container, the check of the
cryptography, a second scan, the report. There is one difference. **A draft never ends as "passed".** A recipe
comes with a check that was written for it, and a draft has none, so step 4 is always "not shown". You get the change, the
result of the other steps and the risks that the model names. To use it, copy the change yourself after reading it.

A model can only edit files that it was given. If its change does not fit them exactly, nothing is kept.

## What was tested

The tests use stand-ins that answer like Ollama and like the Claude API. **No real model has been tried**, because that
needs a key or a large download. How good the explanations and drafts are is therefore not known.
