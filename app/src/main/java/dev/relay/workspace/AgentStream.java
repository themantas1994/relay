package dev.relay.workspace;

import org.json.*;
import java.io.*;
import java.nio.charset.StandardCharsets;

/** Decodes newline-delimited CLI events. Tool results stay out of activity and peer prompts. */
final class AgentStream extends OutputStream {
    interface Listener { void activity(String detail); }
    private final Listener listener;
    private final boolean codex;
    private final ByteArrayOutputStream line = new ByteArrayOutputStream();
    private boolean oversized;
    private String reply = "", failure = "";

    AgentStream(int provider, Listener listener) {
        this.codex = provider == 0;
        this.listener = listener;
    }
    @Override public synchronized void write(int value) {
        if (value == '\n') { consume(); return; }
        if (line.size() < 2 * 1024 * 1024) line.write(value);
        else oversized = true;
    }
    @Override public synchronized void write(byte[] bytes,int off,int len) {
        int start = off;
        for (int i=off;i<off+len;i++) {
            if (bytes[i]=='\n') { append(bytes,start,i-start); consume(); start=i+1; }
        }
        append(bytes,start,off+len-start);
    }
    private void append(byte[] bytes,int off,int len) {
        int take=Math.min(len,2*1024*1024-line.size());
        line.write(bytes,off,take);
        oversized |= take<len;
    }
    private void consume() {
        try {
            if (!oversized && line.size()>0) {
                JSONObject e=new JSONObject(new String(line.toByteArray(),StandardCharsets.UTF_8));
                if (codex) codexEvent(e); else claudeEvent(e);
            }
        } catch (JSONException ignored) { /* CLIs may also print a startup banner. */ }
        finally { oversized=false; line.reset(); }
    }
    private static String shortText(String s) {
        s=s.replaceAll("[\\p{Cntrl}]+"," ").trim();
        return s.length()>140 ? s.substring(0,137)+"…" : s;
    }
    private static String commandLabel(String command) {
        // Surface familiar operations without echoing shell arguments, credentials or command output.
        String executable=command.trim().replaceFirst("^.*?\\s-(?:lc|c)\\s+['\"]?", "");
        java.util.regex.Matcher m=java.util.regex.Pattern.compile(
            "^(?:[^ ]*/)?(git|rg|grep|find|cat|sed|ls|pytest|gradlew|gradle|npm|pnpm|yarn|cargo|go|make|python3?)(?:\\s|$)").matcher(executable);
        if (!m.find()) return "shell command";
        String tool=m.group(1);
        String rest=executable.substring(m.end()).trim();
        if (tool.equals("git") && rest.matches("^(status|diff|log|show|add|commit|checkout|switch|branch|fetch)(?:[ '\"].*)?$"))
            return "git "+rest.split("[ '\"]",2)[0];
        return tool;
    }
    private void codexEvent(JSONObject e) {
        String type=e.optString("type");
        if (type.equals("turn.started")) { listener.activity("Codex accepted the turn"); return; }
        if (type.equals("turn.failed")) {
            JSONObject err=e.optJSONObject("error");
            failure=err==null?"Codex turn failed":shortText(err.optString("message","Codex turn failed")); return;
        }
        JSONObject item=e.optJSONObject("item");
        boolean ended=type.equals("item.completed");
        if (item==null || !(ended || type.equals("item.started"))) return;
        switch(item.optString("type")) {
            case "agent_message":
                if (ended) { reply=item.optString("text"); listener.activity("Posted a message"); }
                break;
            case "command_execution":
                String command=commandLabel(item.optString("command"));
                listener.activity(ended?"Finished "+command+" · exit "+item.optInt("exit_code",-1):"Running "+command);
                break;
            case "file_change":
                JSONArray changes=item.optJSONArray("changes");
                if(changes!=null) for(int i=0;i<Math.min(changes.length(),6);i++) {
                    JSONObject f=changes.optJSONObject(i);
                    if(f!=null) listener.activity((ended?"File change reported · ":"Editing · ")+shortText(f.optString("path")));
                }
                break;
            case "mcp_tool_call":
                listener.activity((ended?"Tool finished · ":"Calling tool · ")+shortText(item.optString("server")+"/"+item.optString("tool"))); break;
            case "web_search": listener.activity(ended?"Web search finished":"Searching the web"); break;
            case "todo_list": listener.activity("Updated task list"); break;
        }
    }
    private void claudeEvent(JSONObject e) {
        String type=e.optString("type");
        if(type.equals("system") && e.optString("subtype").equals("init")) listener.activity("Claude Code initialized");
        if(type.equals("result")) {
            if(e.optBoolean("is_error") || !e.optString("subtype","success").equals("success"))
                failure=shortText(e.optString("result","Claude Code could not complete the turn"));
            else reply=e.optString("result");
            return;
        }
        JSONObject message=e.optJSONObject("message");
        JSONArray blocks=message==null?null:message.optJSONArray("content");
        if(blocks==null) return;
        for(int i=0;i<blocks.length();i++) {
            JSONObject block=blocks.optJSONObject(i);
            if(block==null) continue;
            if(type.equals("assistant") && block.optString("type").equals("tool_use")) {
                String name=shortText(block.optString("name","Tool"));
                JSONObject input=block.optJSONObject("input");
                String target=input==null?"":shortText(input.optString("file_path",input.optString("path","")));
                if (name.equals("Bash") && input!=null) target=commandLabel(input.optString("command"));
                listener.activity("Calling "+name+(target.isEmpty()?"":" · "+target));
            } else if(type.equals("user") && block.optString("type").equals("tool_result"))
                listener.activity(block.optBoolean("is_error")?"Tool returned an error":"Tool returned a result");
        }
    }
    synchronized String result() throws IOException {
        consume();
        if (!failure.isEmpty()) throw new IOException(failure);
        if (reply.trim().isEmpty()) throw new IOException("The CLI finished without a final reply. Check the activity and retry.");
        if (reply.getBytes(StandardCharsets.UTF_8).length>128*1024) throw new IOException("The final reply exceeded 128 KiB.");
        return reply.trim();
    }
}
