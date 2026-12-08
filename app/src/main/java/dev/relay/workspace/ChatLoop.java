package dev.relay.workspace;

import org.json.*;

final class ChatLoop {
    interface Driver {
        boolean paused();
        String call(int member,String prompt) throws Exception;
        void state(String phase,String detail) throws Exception;
    }
    private static String prompt(JSONObject log,String modeName,JSONObject member,boolean specialist) throws JSONException {
        String mode=modeName.equals("code") && !specialist
            ? "Perform the requested coding work on disk, inspect existing edits, test what you change, and review your peer's work."
            : "Discuss and inspect the project read-only. Offer concrete recommendations to your peers.";
        return "You are "+member.getString("name")+". Your role: "+member.optString("role")+". "+mode+
            " Work independently within the user's task. Preserve unrelated work. If permissions or an essential decision block progress, ask one specific question. "+
            "Give a concise progress report. End with exactly one status line: RELAY_DONE if your assessment is complete, RELAY_CONTINUE if work remains, or RELAY_INPUT if you need the user. "+
            "Conversation (JSON):\n"+log.getJSONArray("messages").toString();
    }
    static void run(JSONObject log,JSONArray members,String mode,int limit,Driver driver) throws Exception {
        int cursor=log.optInt("cursor");
        boolean[] done=new boolean[2];
        for (int step=0;step<limit;step++) {
            if (driver.paused()) break;
            int index=cursor%members.length();
            JSONObject member=members.getJSONObject(index);
            String name=member.getString("name");
            boolean specialist=member.optBoolean("specialist");
            driver.state("running",name+" is working · turn "+(step+1)+" of "+limit);
            String output=driver.call(index,prompt(log,mode,member,specialist));
            if (driver.paused()) break;
            String[] lines=output.trim().split("\\r?\\n");
            String status=lines[lines.length-1].trim();
            boolean tagged=status.matches("RELAY_(DONE|CONTINUE|INPUT)");
            String body=tagged ? output.substring(0,output.lastIndexOf(status)).trim() : output;
            message(log,name,body.isEmpty()?status:body);
            if (status.equals("RELAY_INPUT")) {
                driver.state("input",name+" needs your input. Reply to continue.");
                break;
            }
            log.put("cursor",++cursor);
            if (!status.equals("RELAY_DONE")) { done[0]=false; done[1]=false; }
            else if (!specialist) done[member.getInt("provider")]=true;
            if (done[0] && done[1] && cursor%members.length()==0 && cursor>=2*members.length()) {
                driver.state("done","Both leads finished."); break;
            }
        }
        if (driver.paused()) driver.state("paused","Paused. Review any partial changes before resuming.");
        else if (log.optString("phase").equals("running")) {
            driver.state("input","Turn limit reached. Continue if more work is needed.");
        }
    }
    static void message(JSONObject log,String name,String text) throws JSONException {
        JSONArray messages=log.optJSONArray("messages");
        if (messages==null) { messages=new JSONArray(); log.put("messages",messages); }
        messages.put(new JSONObject().put("from",name).put("text",text));
    }
}
