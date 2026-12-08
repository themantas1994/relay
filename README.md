# Relay for Android

Relay opens interactive Codex and Claude Code terminals in one project. The project can live on your Android phone or on a remote development computer. Both terminals and project chat use the CLI accounts signed in on the selected device.

## Use only an Android phone

1. Install the APK on a 64-bit ARM or x86 Android 9+ device. Tap **Use this phone**, then **Open or install Termux**. Use the F-Droid version of Termux. Allow several GB of storage and internet access.
2. In Relay tap **Copy setup**. Paste into Termux, press Enter, and keep it open until it prints the username and fingerprint. The script installs Codex from Termux packages and Claude Code in a local Node 22 Linux container. It initializes a Git project in `~/relay-project`.
3. Return to Relay, enter the printed Termux username, and tap **Connect this phone**. Verify the fingerprint against Termux. Relay pairs with a dedicated public key and connects to `127.0.0.1:18022` on this device. The private key stays in Relay's app-private storage.
4. On Workbench, tap **Sign in** beside each agent. When a CLI prints its URL, tap **Open** to launch the phone browser or **Copy link** to use a different browser. Codex uses device sign-in and offers a copy button for the displayed device code. If the provider gives you a code to return, switch back to that agent's sign-in terminal, tap **Enter browser code**, paste it, and tap **Send code**. Use the CLI's confirmation to verify sign-in. Sign-in terminals stay open when you switch apps. The same link controls appear for provider URLs in ordinary coding terminals.

5. Ask a coding question in **Project chat** or open an individual coding terminal. Files saved under `~/relay-project` are visible to Claude at `/workspace`. You can add files or use Git directly from Termux. Keep Termux running while using Relay. After Android restarts or stops Termux, run `~/.relay-phone/start` there and reconnect.

The setup can be rerun after an interrupted install or to pair a reinstalled Relay app. The project and account data remain in Termux. Uninstalling Termux removes its local data. The provider services require internet access and an eligible account.

## Optional remote computer setup

1. Choose a macOS or Linux computer with an SSH server and an existing project checkout. The phone must be able to reach it, for example on the same Wi-Fi or through a private VPN.
2. Install each official CLI on that computer. Start each one as the SSH user and complete its account sign-in there, including any browser prompts. Choose **Sign in with ChatGPT** for Codex, and your eligible Claude subscription for Claude Code. Access and limits depend on your account and plan. If the host has provider API keys configured, check each CLI's active authentication method before working.
3. Check that the executables are available to noninteractive SSH commands. From an SSH client, run the following, substituting your username and hostname.

   ```sh
   ssh dev@your-host 'command -v codex && command -v claude'
   ```

Provider instructions are available from [OpenAI Codex](https://developers.openai.com/codex/auth/) and [Claude Code](https://code.claude.com/docs/en/authentication).

## Use the app

Install Relay-debug.apk on Android 9 or later. Open **Connect host**, enter the SSH username, host, port and absolute project directory, then enter an SSH password or paste a supported private key and its passphrase. An ECDSA P-256 PEM key is compatible with older devices. The app saves the connection profile and trusted host fingerprint. It does not save the SSH password, private key or passphrase to its profile.

On first connection, compare the SHA-256 fingerprint with the corresponding host key on your computer. For example, run `ssh-keygen -lf /etc/ssh/ssh_host_ecdsa_key.pub` for the ECDSA host key. A changed fingerprint blocks reconnection. After verifying an intentional key rotation, clearing Relay's app storage resets its saved pins and profile.

### Project chat

Connect and type a task in **Project chat**. **Code** lets the two leads edit and test the selected checkouts with Codex workspace-write and Claude acceptEdits permissions. **Discuss** and specialist turns use read-only CLI options. Agents take turns, read each other's replies and stop after agreement, a blocker, a manual pause or the configured turn limit. A denied tool request may require your input or an interactive terminal.

Open **Agents** to set each lead's model ID or alias and reasoning effort. Relay defaults to `gpt-6.2-sol` and `claude-sonnet-5-5`, both with low reasoning effort to favor speed and lower reasoning usage. Saved model and effort overrides take precedence. Add a named subagent, select its provider and enter a role such as reviewing tests. Each subagent gets its own CLI invocation and reads the project chat. Configuration changes apply on the next run. Model availability and supported efforts depend on your account and CLI version. The default budget is twelve turns per run.

In project chat, **Agent activity** shows the latest CLI event as it arrives. Expand it for the most recent 80 timestamped entries, including tool calls, file changes, command completion and handoffs between named agents. The turn timer and time since the last update keep counting during quiet periods. Activity is separate from the conversation sent to the agents.

You can switch apps or lock the phone during a run. Keep Termux (or your remote SSH host) and the network available. Android displays a quiet ongoing foreground-service notification. Enable attention notifications to get an alert for a required decision, CLI failure or exhausted turn budget. Routine replies and successful completion are silent. Android power controls, force-stop, connectivity loss and foreground-service time limits can interrupt work. Chat history and the last completed turn are saved on the phone for each connection and repository set. Reconnect and use **Resume** after checking any partial changes.

Use **Workbench** to open an individual terminal or sign in. Use **Repos & skills** in chat to change repositories or choose resources.

## Build from source

Open this directory in Android Studio with JDK 17 and Android SDK 35, or run `./gradlew :app:assembleDebug` with the SDK configured. The Gradle build places the APK under `app/build/outputs/apk/debug/`.

The app bundles xterm.js 5.5.0, its fit addon 0.10.0 and web-links addon 0.11.0, and JSch 0.2.21. Terminal assets and licenses are in `app/src/main/assets/vendor`. JSch license notices are included in its JAR.

## Work on one or more repositories

Connect the phone or SSH host, open **Projects & resources**, then enter one existing checkout path or Git HTTPS/SSH URL per line. Tap **Load repositories**. Relay reuses existing checkouts and clones URLs into a private directory on the connected device. Private clones use the Git credentials or SSH agent configured there. On a remote host, project selection requires Git and Python 3. Codex MCP discovery uses Python 3.11 or later.

The first repository is the working directory. Codex and Claude receive additional checkouts via `--add-dir`. On the phone Relay binds each selected checkout into its Linux runtime at a stable path. Applying a selection saves it for this connection. The app asks before closing current coding sessions during a switch.

**Skills and memory.** Select discovered Codex or Claude skill files, repository instructions or Markdown memory files, and optionally enter shared project notes. Each new session and team turn reads the selected files again. The selected text is sent to the agent you run. Skill locations are included so the agent can consult associated files. Relay checks project and user skill directories, repository instruction files, Codex memory summaries and Claude's per-project Markdown memory. Provider-managed cloud memories and conversation histories stay with the provider. The project-note field is saved on the phone for the current connection.

**Tools.** Native CLI configurations and permissions still apply. Selecting an MCP server imports a session-scoped equivalent into the other clients. Relay supports plain stdio command/argument definitions and HTTPS streamable HTTP endpoints. Definitions with provider-specific authentication, environment mappings or tool restrictions stay with their native client. The executable for an imported stdio tool must be available in the receiving CLI's runtime. Only select tools from sources you trust. Relay lists names on the phone and translates definitions on the connected device.

Tap **Use workspace** to return to project chat and enter a coding task. Individual terminals also receive their lead’s configured model and effort when launched.

Saved workspaces appear in **Projects & resources**. Each repository combination keeps its own shared note and resource selection.
