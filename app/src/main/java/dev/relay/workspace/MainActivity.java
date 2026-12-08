package dev.relay.workspace;

import android.app.*;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.util.Base64;
import android.view.*;
import android.webkit.*;
import com.jcraft.jsch.*;
import org.json.*;
import java.io.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private WebView web;
    private PhoneWorkspace phone;
    private SharedPreferences prefs;
    private final ExecutorService workers = Executors.newCachedThreadPool();
    private final ExecutorService keyboard = Executors.newSingleThreadExecutor();
    private volatile Session connection;
    private volatile boolean closed;
    private final Terminal[] terminals = new Terminal[4];
    private boolean openChatOnConnect;
    private String workspaceKey, workspace = "", launcher;
    private String scannedRepos;
    private TeamTurn scan;
    private String directory;
    private boolean phoneConnection;
    private int generation;

    private static class Terminal {
        volatile boolean retired;
        volatile ChannelExec channel;
        volatile OutputStream input;
        volatile int cols, rows;
        Terminal(int cols, int rows) { this.cols = cols; this.rows = rows; }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        phone = new PhoneWorkspace(this);
        prefs = getSharedPreferences("workspace", MODE_PRIVATE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        web = new WebView(this);
        openChatOnConnect = "dev.relay.OPEN_CHAT".equals(getIntent().getAction());
        android.widget.FrameLayout frame = new android.widget.FrameLayout(this);
        frame.addView(web);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            frame.setOnApplyWindowInsetsListener((v,insets) -> {
                android.graphics.Insets edges=insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                v.setPadding(edges.left,edges.top,edges.right,edges.bottom);
                return WindowInsets.CONSUMED;
            });
        }
        web.setWebChromeClient(new WebChromeClient());
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView w, WebResourceRequest request) { return true; }
        });
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setAllowContentAccess(false);
        web.getSettings().setAllowFileAccessFromFileURLs(false);
        web.getSettings().setAllowUniversalAccessFromFileURLs(false);
        web.getSettings().setBlockNetworkLoads(true);
        web.addJavascriptInterface(new Bridge(), "Relay");
        setContentView(frame);
        web.loadUrl("file:///android_asset/index.html");
    }
    private void event(String name, Object... args) {
        JSONArray array = new JSONArray();
        array.put(name);
        for (Object arg : args) array.put(arg);
        runOnUiThread(() -> { if (!closed) web.evaluateJavascript("window.receive.apply(null," + array + ")", null); });
    }
    private boolean trust(String host, String fingerprint) {
        String pref = "pin:" + host;
        String old = prefs.getString(pref, "");
        if (!old.isEmpty()) return old.equals(fingerprint);
        CompletableFuture<Boolean> answer = new CompletableFuture<>();
        runOnUiThread(() -> {
            if (closed) { answer.complete(false); return; }
            new AlertDialog.Builder(this).setTitle("Trust this SSH host?")
                .setMessage(host + "\n\n" + fingerprint + "\n\nVerify this fingerprint on the device running the project before connecting.")
                .setNegativeButton("Cancel", (d,w) -> answer.complete(false))
                .setPositiveButton("Trust host", (d,w) -> answer.complete(true))
                .setOnCancelListener(d -> answer.complete(false)).show();
        });
        try {
            if (answer.get(90, TimeUnit.SECONDS) && !closed) {
                return prefs.edit().putString(pref, fingerprint).commit();
            }
        } catch (Exception ignored) {}
        return false;
    }
    private final class Bridge {
        @JavascriptInterface public String settings() { return prefs.getString("profile", "{}"); }
        @JavascriptInterface public void copyPhoneSetup() {
            workers.execute(() -> {
                try {
                    String script = phone.installer();
                    runOnUiThread(() -> {
                        android.content.ClipboardManager clipboard = (android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("Relay phone setup", script));
                        event("phoneNotice", "Setup copied. Paste it into Termux and press Enter.");
                    });
                } catch (Exception ex) { event("phoneNotice", ex.toString()); }
            });
        }
        @JavascriptInterface public void urlAction(String value, boolean copy) {
            if (value == null || value.length() > 16384) return;
            try {
                java.net.URI uri = new java.net.URI(value);
                if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null || uri.getRawUserInfo() != null) return;
            } catch (java.net.URISyntaxException ex) { return; }
            runOnUiThread(() -> {
                if (copy) {
                    copySensitive("Terminal link", value);
                } else {
                    android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(value));
                    intent.addCategory(android.content.Intent.CATEGORY_BROWSABLE);
                    try { startActivity(intent); }
                    catch (android.content.ActivityNotFoundException ex) { toast("No browser available. Use Copy link."); }
                }
            });
        }
        @JavascriptInterface public void copyDeviceCode(String code) {
            if (code != null && code.matches("[A-Z0-9]{3,8}-[A-Z0-9]{3,8}"))
                runOnUiThread(() -> copySensitive("Device code", code));
        }
        private void copySensitive(String label, String value) {
            android.content.ClipData clip = android.content.ClipData.newPlainText(label, value);
            android.os.PersistableBundle extras = new android.os.PersistableBundle();
            extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
            clip.getDescription().setExtras(extras);
            ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(clip);
            toast(label + " copied");
        }
        private void toast(String message) {
            android.widget.Toast.makeText(MainActivity.this, message, android.widget.Toast.LENGTH_SHORT).show();
        }
        @JavascriptInterface public void termux() {
            runOnUiThread(() -> {
                android.content.Intent intent = getPackageManager().getLaunchIntentForPackage("com.termux");
                if (intent == null) intent = new android.content.Intent(android.content.Intent.ACTION_VIEW,
                    android.net.Uri.parse("https://f-droid.org/packages/com.termux/"));
                try { startActivity(intent); }
                catch (android.content.ActivityNotFoundException ex) { event("phoneNotice", "Install Termux from F-Droid."); }
            });
        }
        @JavascriptInterface public void connectPhone(String user) {
            open(PhoneWorkspace.HOST, PhoneWorkspace.PORT, user, PhoneWorkspace.PROJECT, "", "", true);
        }
        @JavascriptInterface public void connect(String host, int port, String user, String path, String secret, String key) {
            open(host, port, user, path, secret, key, false);
        }
        private void open(String host, int port, String user, String path, String secret, String key, boolean local) {
            runOnUiThread(() -> {
                disconnect();
                final int attempt = generation;
                workers.execute(() -> {
                    try {
                        if (host.trim().isEmpty() || user.trim().isEmpty() || port < 1 || port > 65535)
                            throw new IllegalArgumentException("Check the SSH host, port and username");
                        HostConnection.command(path, 0);
                        Session next = HostConnection.connect(host, port, user, secret, local ? phone.key() : key, MainActivity.this::trust);
                        JSONObject profile = new JSONObject().put("host",host).put("port",port).put("user",user).put("path",path).put("local",local);
                        runOnUiThread(() -> {
                            if (closed || generation != attempt) { next.disconnect(); return; }
                            connection = next; directory = path; phoneConnection = local;
                            workspaceKey = "repos:" + new JSONArray().put(host).put(port).put(user).put(path).toString();
                            workspace = prefs.getString(workspaceKey, "");
                            prefs.edit().putString("profile", profile.toString()).apply();
                            event("connected");
                        });
                    } catch (Exception e) {
                        runOnUiThread(() -> { if (attempt == generation) event("failure", e.toString()); });
                    }
                });
            });
        }
        @JavascriptInterface public void stop() { runOnUiThread(() -> { disconnect(); event("offline"); }); }
        @JavascriptInterface public boolean notificationLaunch() {
            boolean open=openChatOnConnect; openChatOnConnect=false; return open;
        }
        @JavascriptInterface public String standardModel(int provider) { return AgentDefaults.model(provider); }
        @JavascriptInterface public String standardEffort() { return AgentDefaults.EFFORT; }
        @JavascriptInterface public String roster() { return prefs.getString("roster:"+chatKey(),"{}"); }
        @JavascriptInterface public void saveRoster(String value) {
            prefs.edit().putString("roster:"+chatKey(),value).apply();
        }
        @JavascriptInterface public String chat() {
            try { return ChatService.read(MainActivity.this,chatKey()).toString(); }
            catch(Exception ex) { return "{}"; }
        }
        @JavascriptInterface public boolean hasAlerts() {
            return getSystemService(NotificationManager.class).areNotificationsEnabled();
        }
        @JavascriptInterface public void chatAlerts() {
            runOnUiThread(() -> {
                if (android.os.Build.VERSION.SDK_INT>=33 && (!prefs.getBoolean("askedAlerts",false)
                    || shouldShowRequestPermissionRationale("android.permission.POST_NOTIFICATIONS"))) {
                    prefs.edit().putBoolean("askedAlerts",true).apply();
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},80);
                } else {
                    startActivity(new android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,getPackageName()));
                }
            });
        }
        @JavascriptInterface public void clearChat() {
            runOnUiThread(() -> {
                if (!ChatService.busy()) ChatService.store(MainActivity.this).edit().remove(chatKey()).apply();
                else event("chatError","Pause the active run before clearing a chat.");
            });
        }
        @JavascriptInterface public void pauseChat() { ChatService.pause(); }
        @JavascriptInterface public void sendChat(String text,String mode,String roster) {
            runOnUiThread(() -> {
                try {
                    if (connection==null || !connection.isConnected()) throw new IOException("Reconnect the project first.");
                    if (ChatService.busy()) throw new IOException("A project run is active.");
                    if (!mode.equals("code") && !mode.equals("discuss")) throw new IOException("Unknown chat mode.");
                    JSONObject settings=new JSONObject(roster);
                    JSONArray people=settings.getJSONArray("members");
                    if (people.length()<2 || people.length()>10) throw new IOException("Choose two leads and up to eight specialists.");
                    java.util.List<String> commands=new java.util.ArrayList<>();
                    for (int i=0;i<people.length();i++) {
                        JSONObject member=people.getJSONObject(i);
                        int provider=member.getInt("provider");
                        if (provider<0 || provider>1) throw new IOException("Unknown provider.");
                        String action=mode.equals("code") && !member.optBoolean("specialist") ? "implement" : "team";
                        commands.add(agentCommand(provider,member,action,""));
                    }
                    String key=chatKey();
                    JSONObject log=ChatService.read(MainActivity.this,key);
                    if (text.trim().isEmpty() && log.optJSONArray("messages")==null) throw new IOException("Enter a project task.");
                    if (!text.trim().isEmpty()) ChatLoop.message(log,"You",text.trim());
                    if (log.optString("phase").equals("done") || !roster.equals(log.optString("roster")) || !mode.equals(log.optString("mode"))) log.put("cursor",0);
                    log.put("roster",roster);
                    int max=settings.getInt("limit");
                    if (max<people.length() || max>100) throw new IOException("Turn limit must allow one turn per agent and be at most 100.");
                    ChatService.start(MainActivity.this,new ChatService.Run(key,mode,connection,people,commands,log,max));
                    event("chatStarted");
                    if (android.os.Build.VERSION.SDK_INT>=33 && !hasAlerts() && !prefs.getBoolean("askedAlerts",false)) chatAlerts();
                } catch(Exception ex) { event("chatError",ex.getMessage()); }
            });
        }
        @JavascriptInterface public String projects() {
            return workspace == null || workspace.isEmpty() ? "{}" : workspace;
        }
        @JavascriptInterface public String savedProjects() {
            return prefs.getString("saved:"+workspaceKey,"{}");
        }
        @JavascriptInterface public void inspectProjects(String paths) {
            runOnUiThread(() -> {
                if (connection == null || scan != null) return;
                final Session session = connection;
                final TeamTurn request = scan = new TeamTurn();
                final boolean local = phoneConnection;
                scannedRepos = null;
                workers.execute(() -> {
                    try {
                        String config = new JSONObject().put("repos",new JSONArray(paths)).toString();
                        String command = projectCommand("inspect",config,local);
                        String output = request.runCommand(session,command,"");
                        String validated = new JSONObject(output).getJSONArray("repos").toString();
                        runOnUiThread(() -> {
                            if (request != scan) return;
                            scan = null; scannedRepos = validated; event("repoList",output);
                        });
                    } catch (Exception ex) {
                        runOnUiThread(() -> { if (request == scan) { scan = null; event("repoError",ex.toString()); } });
                    }
                });
            });
        }
        @JavascriptInterface public void applyProjects(String config) {
            runOnUiThread(() -> {
                try {
                    if (connection == null || scannedRepos == null ||
                        !new JSONObject(config).getJSONArray("repos").toString().equals(scannedRepos))
                        throw new IOException("Scan the repositories before applying.");
                    if (ChatService.busy()) throw new IOException("Pause the active project run before switching repositories.");
                    JSONObject library = new JSONObject(savedProjects());
                    library.put(scannedRepos,new JSONObject(config));
                    if (!prefs.edit().putString(workspaceKey,config).putString("saved:"+workspaceKey,library.toString()).commit())
                        throw new IOException("Could not save this workspace.");
                    workspace = config;
                    for (int i=0; i<2; i++) {
                        Terminal old = terminals[i];
                        terminals[i] = null;
                        if (old != null) {
                            old.retired = true;
                            ChannelExec channel = old.channel;
                            if (channel != null) workers.execute(channel::disconnect);
                        }
                    }
                    event("repoApplied");
                } catch (Exception ex) { event("repoError",ex.toString()); }
            });
        }
        @JavascriptInterface public void launch(int id, int cols, int rows) { launchWithTask(id,cols,rows,""); }
        @JavascriptInterface public void launchWithTask(int id, int cols, int rows, String task) {
            if (id < 0 || id >= terminals.length) return;
            runOnUiThread(() -> {
                Session s = connection;
                if (s == null || !s.isConnected()) { disconnect(); event("offline"); return; }
                if (terminals[id] != null) return;
                Terminal t = new Terminal(cols, rows);
                terminals[id] = t;
                String command;
                try {
                    if (id >= 2) command = HostConnection.signIn(directory, id - 2, phoneConnection);
                    else {
                        JSONObject profile=new JSONObject();
                        JSONArray people=new JSONObject(roster()).optJSONArray("members");
                        if (people!=null) for (int i=0;i<people.length();i++) {
                            JSONObject m=people.getJSONObject(i);
                            if (!m.optBoolean("specialist") && m.getInt("provider")==id) profile=m;
                        }
                        if (workspace.isEmpty()) {
                            AgentDefaults.apply(profile,id);
                            String effort=profile.getString("effort");
                            command=HostConnection.command(directory,id)+" --model "+quote(profile.getString("model"))
                                +(id==0 ? " -c "+quote("model_reasoning_effort="+JSONObject.quote(effort)) : " --effort "+quote(effort))
                                +(task.isEmpty()?"":" -- "+quote(task));
                        } else command=agentCommand(id,profile,"work",task);
                    }
                } catch (Exception ex) {
                    terminals[id] = null; event("ended", id, ex.toString()); return;
                }
                workers.execute(() -> runTerminal(s, id, t, command));
            });
        }
        @JavascriptInterface public void write(int id, String data) {
            if (id < 0 || id >= terminals.length) return;
            runOnUiThread(() -> {
                Terminal t = terminals[id];
                if (t == null || t.input == null) return;
                keyboard.execute(() -> {
                    try { t.input.write(data.getBytes("UTF-8")); t.input.flush(); }
                    catch (IOException e) { if (t.channel != null) t.channel.disconnect(); }
                });
            });
        }
        @JavascriptInterface public void resize(int id, int cols, int rows) {
            if (id < 0 || id >= terminals.length) return;
            runOnUiThread(() -> {
                Terminal t = terminals[id];
                if (t == null) return;
                t.cols = Math.max(2,cols); t.rows = Math.max(1,rows);
                keyboard.execute(() -> { if (t.channel != null) t.channel.setPtySize(t.cols,t.rows,0,0); });
            });
        }
    }
    private static String quote(String text) { return "'" + text.replace("'", "'\\''") + "'"; }
    private synchronized String projectCommand(String action,String config,boolean local) throws IOException {
        if (launcher == null) {
            try (BufferedReader input = new BufferedReader(new InputStreamReader(getAssets().open("projects.py"),"UTF-8"))) {
                StringBuilder code = new StringBuilder();
                String line;
                while ((line=input.readLine()) != null) code.append(line).append('\n');
                launcher = "exec python3 -c "+quote(code.toString());
            }
        }
        String encoded = Base64.encodeToString(config.getBytes("UTF-8"),Base64.NO_WRAP);
        return launcher+" "+action+" "+quote(encoded)+(local ? " 1" : " 0");
    }
    private void runTerminal(Session s, int id, Terminal t, String command) {
        String result;
        try {
            ChannelExec channel = (ChannelExec)s.openChannel("exec");
            t.channel = channel;
            channel.setPty(true);
            channel.setPtyType("xterm-256color",t.cols,t.rows,0,0);
            channel.setCommand(command);
            InputStream output = channel.getInputStream();
            t.input = channel.getOutputStream();
            if (t.retired) return;
            channel.connect(15000);
            if (t.retired) return;
            runOnUiThread(() -> { if (terminals[id] == t) event("started",id); });
            byte[] buffer = new byte[8192];
            int count;
            while ((count = output.read(buffer)) != -1) {
                String chunk = Base64.encodeToString(buffer,0,count,Base64.NO_WRAP);
                runOnUiThread(() -> { if (terminals[id] == t) event("output",id,chunk); });
            }
            result = "Session ended (exit " + channel.getExitStatus() + ").";
        } catch (Exception ex) { result = ex.toString(); }
        finally { if (t.channel != null) t.channel.disconnect(); }
        final String message = result;
        runOnUiThread(() -> {
            if (terminals[id] == t) { terminals[id] = null; event("ended", id, message); }
        });
    }
    private String chatKey() {
        try {
            return workspaceKey+"|"+(workspace.isEmpty() ? directory : new JSONObject(workspace).getJSONArray("repos").toString());
        } catch(Exception ex) { return workspaceKey+"|"+directory; }
    }
    private String agentCommand(int id,JSONObject member,String action,String task) throws Exception {
        JSONObject config=workspace.isEmpty()?new JSONObject().put("base",directory):new JSONObject(workspace);
        config.put("_agent",AgentDefaults.apply(member,id));
        return projectCommand("run",config.toString(),phoneConnection)+" "+id+" "+action+" "+quote(task);
    }
    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        if ("dev.relay.OPEN_CHAT".equals(intent.getAction())) event("openChat");
    }
    private void disconnect() {
        generation++;
        if (scan != null) scan.cancel();
        scan = null; scannedRepos = null; workspace = "";
        java.util.Arrays.fill(terminals, null);
        Session old = connection;
        connection = null;
        if (old != null && !ChatService.detach(old,!closed)) workers.execute(old::disconnect);
    }
    @Override public void onBackPressed() {
        web.evaluateJavascript("window.goBack()", result -> { if (!"true".equals(result)) super.onBackPressed(); });
    }
    @Override protected void onDestroy() {
        closed = true; disconnect(); workers.shutdown(); keyboard.shutdownNow();
        web.removeJavascriptInterface("Relay"); web.destroy(); super.onDestroy();
    }
}
